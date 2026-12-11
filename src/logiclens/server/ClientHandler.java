package logiclens.server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * Serves ONE TCP connection on its own thread (taken from the server's cached
 * thread pool). The first line decides what the peer is:
 * {@code REGISTER} = agent, {@code VIEWER} = viewer, anything else is rejected.
 *
 * <p><b>Threading:</b> {@code readLine()} blocks this thread until the peer sends
 * a line, which is exactly why every client needs its own thread - a single
 * thread could only wait on one socket at a time.</p>
 */
public final class ClientHandler implements Runnable {

    /**
     * If an agent sends nothing (not even a heartbeat, every 5 s) for this long the
     * connection is considered dead and closed. This also cleans up "half-open"
     * TCP connections where the other side vanished without a FIN.
     */
    static final int AGENT_READ_TIMEOUT_MS = 20_000;

    /** Besides every heartbeat, the server also ACKs after this many lines. */
    static final int ACK_EVERY_N_LINES = 100;

    private final Socket socket;
    private final LogServer server;
    private final int id;

    /**
     * Guards writes to the agent socket and the {@code closing}/{@code linesReceived}
     * pair. The shutdown hook and this handler's own thread both write to the agent,
     * so they must not interleave.
     */
    private final Object agentLock = new Object();
    private PrintWriter out;
    private volatile String agentName;
    private boolean closing;
    private long linesReceived;

    /**
     * @param socket connected client socket
     * @param server owning server (gives access to shared components)
     * @param id     connection number used in console messages
     */
    public ClientHandler(Socket socket, LogServer server, int id) {
        this.socket = socket;
        this.server = server;
        this.id = id;
    }

    /** @return short description like {@code #3 /127.0.0.1:50211} */
    public String describe() {
        return "#" + id + " " + socket.getRemoteSocketAddress();
    }

    /** @return true if this connection belongs to a registered agent */
    public boolean isAgent() {
        return agentName != null;
    }

    /** Entry point of the connection thread. */
    @Override
    public void run() {
        server.connectionOpened(this);
        // try-with-resources guarantees the socket and streams are closed however we exit.
        try (Socket s = socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter writer = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))) {
            this.out = writer;
            String first = in.readLine();
            if (first == null) {
                return; // connected and left without saying anything
            }
            String[] fields = Protocol.decode(first);
            switch (Protocol.command(fields)) {
                case Protocol.REGISTER -> handleAgent(fields, in);
                case Protocol.VIEWER -> handleViewer(fields, in);
                default -> sendDirect(Protocol.encode(Protocol.ERR, "First message must be REGISTER or VIEWER"));
            }
        } catch (IOException e) {
            if (!server.isShuttingDown()) {
                String who = agentName != null ? "Agent '" + agentName + "'" : "Connection " + describe();
                ServerConsole.warn(who + " connection lost: " + e.getMessage());
            }
        } catch (RuntimeException e) {
            // Never let one bad client kill the thread pool worker silently.
            ServerConsole.error("Unexpected error on " + describe() + ": " + e);
        } finally {
            if (agentName != null) {
                server.getRegistry().disconnected(agentName, this);
            }
            server.connectionClosed(this);
        }
    }

    // ------------------------------------------------------------------ agents

    private void handleAgent(String[] fields, BufferedReader in) throws IOException {
        String name = Protocol.field(fields, 1, "").trim();
        String file = Protocol.field(fields, 2, "?").trim();
        if (name.isEmpty()) {
            sendDirect(Protocol.encode(Protocol.ERR, "Agent name must not be empty"));
            return;
        }
        AgentRegistry.RegisterResult result = server.getRegistry().register(name, file, this, String.valueOf(socket.getRemoteSocketAddress()));
        if (result == AgentRegistry.RegisterResult.DUPLICATE) {
            sendDirect(Protocol.encode(Protocol.ERR, "Agent name '" + name + "' is already connected"));
            ServerConsole.warn("Rejected duplicate agent name '" + name + "' from " + describe());
            return;
        }
        agentName = name;
        sendDirect(Protocol.encode(Protocol.OK, "Registered as " + name));
        ServerConsole.event("Agent '" + name + "' connected from " + socket.getRemoteSocketAddress()
                + " watching " + file + (result == AgentRegistry.RegisterResult.NEW ? "" : " (" + result + ")"));
        server.agentRegistered(name, result);

        // A silent agent (no heartbeat for 20 s) makes readLine() throw SocketTimeoutException.
        socket.setSoTimeout(AGENT_READ_TIMEOUT_MS);
        String line;
        try {
            while ((line = in.readLine()) != null) {
                String[] f = Protocol.decode(line);
                switch (Protocol.command(f)) {
                    case Protocol.LOG -> processLog(f);
                    case Protocol.HEARTBEAT -> {
                        server.getRegistry().touch(name);
                        sendAck();
                    }
                    case Protocol.BYE -> {
                        ServerConsole.event("Agent '" + name + "' signed off (BYE)");
                        return;
                    }
                    case "" -> { } // ignore blank lines
                    default -> sendDirect(Protocol.encode(Protocol.ERR, "Unknown agent command: " + f[0]));
                }
            }
            if (!server.isShuttingDown()) {
                ServerConsole.event("Agent '" + name + "' disconnected");
            }
        } catch (SocketTimeoutException e) {
            ServerConsole.warn("Agent '" + name + "' silent for " + AGENT_READ_TIMEOUT_MS / 1000 + "s - closing connection");
        }
    }

    /**
     * Handles one LOG message. Runs under {@code agentLock} so that the line counter
     * sent in ACKs is always exactly the number of lines fully processed.
     */
    private void processLog(String[] f) {
        synchronized (agentLock) {
            if (closing) {
                return; // server is shutting down: not stored, not ACKed -> agent will resend
            }
            LogEntry entry;
            try {
                entry = LogEntry.fromProtocol(f, agentName);
            } catch (IllegalArgumentException e) {
                sendDirect(Protocol.encode(Protocol.ERR, "Malformed LOG: " + e.getMessage()));
                linesReceived++; // still counts as received so the agent does not resend garbage forever
                return;
            }
            server.getRegistry().recordLine(agentName);
            server.onLogReceived(entry);
            linesReceived++;
            if (linesReceived % ACK_EVERY_N_LINES == 0) {
                // extra ACK under heavy load keeps the agent's un-acknowledged window small
                sendDirect(Protocol.encode(Protocol.OK, Protocol.ACK_PREFIX + linesReceived));
            }
        }
    }

    /** Replies {@code OK|ACK <n>}: "I have safely received n lines on this connection". */
    private void sendAck() {
        synchronized (agentLock) {
            if (!closing) {
                sendDirect(Protocol.encode(Protocol.OK, Protocol.ACK_PREFIX + linesReceived));
            }
        }
    }

    /**
     * Graceful close used by the shutdown hook: stop accepting lines, send a final ACK
     * so the agent knows exactly which lines were stored, then half-close (FIN).
     * The agent will close its side, which ends this handler's read loop normally.
     */
    public void beginGracefulClose() {
        synchronized (agentLock) {
            if (closing) {
                return;
            }
            if (agentName != null) {
                sendDirect(Protocol.encode(Protocol.OK, Protocol.ACK_PREFIX + linesReceived));
            }
            closing = true;
            try {
                socket.shutdownOutput();
            } catch (IOException e) {
                // socket already gone - nothing to do
            }
        }
    }

    /** Closes the socket immediately; the blocked {@code readLine()} then fails and the thread ends. */
    public void forceClose() {
        try {
            socket.close();
        } catch (IOException e) {
            // ignore - closing anyway
        }
    }

    // ----------------------------------------------------------------- viewers

    /** Default and maximum number of SEARCH results. */
    static final int DEFAULT_SEARCH_RESULTS = 50;
    static final int MAX_SEARCH_RESULTS = 1_000;

    private void handleViewer(String[] fields, BufferedReader in) throws IOException {
        String requested = Protocol.field(fields, 1, "").trim();
        String name = requested.isEmpty() ? "viewer-" + id : requested;
        ViewerSession session = new ViewerSession(name, out);
        // The viewer gets its own writer task so slow viewers never block agent threads.
        Future<?> writer = server.getPool().submit(session::runWriterLoop);
        server.getBroadcaster().addViewer(session);
        session.enqueue(Protocol.encode(Protocol.OK, "Welcome " + name + " - connected to LogicLens"));
        ServerConsole.event("Viewer '" + name + "' connected from " + socket.getRemoteSocketAddress());
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (!handleViewerCommand(session, Protocol.decode(line))) {
                    break; // QUIT
                }
            }
        } finally {
            server.getBroadcaster().removeViewer(session);
            session.close(); // lets the writer send what is queued (e.g. the QUIT reply) then stop
            try {
                writer.get(2, TimeUnit.SECONDS);
            } catch (Exception e) {
                writer.cancel(true);
            }
            if (!server.isShuttingDown()) {
                ServerConsole.event("Viewer '" + name + "' disconnected");
            }
        }
    }

    /**
     * Executes one viewer command.
     *
     * @return false if the viewer asked to quit
     */
    private boolean handleViewerCommand(ViewerSession session, String[] f) {
        String arg = Protocol.field(f, 1, "").trim();
        switch (Protocol.command(f)) {
            case Protocol.SUBSCRIBE -> {
                String target = arg.isEmpty() || arg.equalsIgnoreCase(Protocol.ALL) ? Protocol.ALL : arg;
                session.setSubscription(target);
                String note = Protocol.ALL.equals(target) || server.getRegistry().snapshot().stream()
                        .anyMatch(a -> a.getName().equals(target)) ? "" : " (agent not seen yet)";
                session.enqueue(ok("Subscribed to " + (Protocol.ALL.equals(target) ? "all agents" : target) + note
                        + filterNote(session)));
            }
            case Protocol.UNSUBSCRIBE -> {
                session.setSubscription(null);
                session.enqueue(ok("Live stream stopped"));
            }
            case Protocol.FILTER -> {
                if (arg.isEmpty() || arg.equalsIgnoreCase(Protocol.ALL)) {
                    session.setLevelFilter(null);
                    session.enqueue(ok("Filter cleared - showing all levels"));
                } else {
                    LogLevel level = LogLevel.parse(arg);
                    if (level == null) {
                        session.enqueue(err("Unknown level '" + arg + "'. Use INFO, WARN, ERROR or ALL"));
                    } else {
                        session.setLevelFilter(level);
                        session.enqueue(ok("Filter set - showing only " + level + " lines"));
                    }
                }
            }
            case Protocol.SEARCH -> {
                int max = parseMax(Protocol.field(f, 2, ""));
                List<String> rows = new ArrayList<>();
                for (LogEntry e : server.getStore().search(arg, max)) {
                    rows.add(String.join(Protocol.COLUMN_SEPARATOR, e.getAgent(), e.getTimestamp(),
                            e.getLevel().name(), e.getMessage()));
                }
                session.enqueue(resultBlock(rows));
            }
            case Protocol.STATS -> session.enqueue(resultBlock(server.statsRows()));
            case Protocol.AGENTS -> session.enqueue(resultBlock(server.agentRows()));
            case Protocol.ALERTS -> session.enqueue(resultBlock(server.alertRows()));
            case Protocol.QUIT -> {
                session.enqueue(ok("Bye"));
                return false;
            }
            case "" -> { } // ignore blank lines
            default -> session.enqueue(err("Unknown command: " + f[0]));
        }
        return true;
    }

    private static String filterNote(ViewerSession s) {
        LogLevel lvl = s.getLevelFilter();
        return lvl == null ? "" : " (filter: " + lvl + " only)";
    }

    private static int parseMax(String text) {
        try {
            int n = Integer.parseInt(text.trim());
            return Math.max(1, Math.min(MAX_SEARCH_RESULTS, n));
        } catch (NumberFormatException e) {
            return DEFAULT_SEARCH_RESULTS;
        }
    }

    /**
     * Builds RESULT rows + RESULT_END as ONE queued message, so live log lines
     * from other threads can never be interleaved in the middle of a table.
     */
    private static String resultBlock(List<String> rows) {
        StringBuilder sb = new StringBuilder();
        for (String r : rows) {
            sb.append(Protocol.encode(Protocol.RESULT, r)).append('\n');
        }
        return sb.append(Protocol.RESULT_END).toString();
    }

    private static String ok(String info) {
        return Protocol.encode(Protocol.OK, info);
    }

    private static String err(String reason) {
        return Protocol.encode(Protocol.ERR, reason);
    }

    // ----------------------------------------------------------------- helpers

    /** Writes one line straight to the socket (used only by this handler / under agentLock). */
    private void sendDirect(String line) {
        PrintWriter w = out;
        if (w != null) {
            w.println(line);
            w.flush();
        }
    }
}
