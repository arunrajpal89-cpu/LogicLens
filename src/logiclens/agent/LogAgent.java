package logiclens.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import logiclens.common.Colors;
import logiclens.common.LogEntry;
import logiclens.common.Protocol;

/**
 * LogicLens agent: tails one log file and streams new lines to the server.
 *
 * <p>Usage: {@code java logiclens.agent.LogAgent <serverHost> <port> <agentName> <logFilePath> [--from-start] [--no-color]}</p>
 *
 * <h2>Threads</h2>
 * <ul>
 *   <li><b>tailer</b> - {@link FileTailer}, polls the file every 500 ms and puts new
 *       lines into the {@link LineBuffer}.</li>
 *   <li><b>main / sender</b> - connects (retrying every 3 s), takes lines from the
 *       buffer, sends {@code LOG}, and sends {@code HEARTBEAT} every 5 s.</li>
 *   <li><b>reader</b> - one per connection, reads server replies (ACKs) and notices
 *       when the server goes away.</li>
 * </ul>
 *
 * <h2>Why no log line is lost</h2>
 * <p>Writing to a TCP socket only means "handed to my OS", not "the server stored
 * it". So every line sent is also kept in an <i>in-flight</i> list. The server
 * answers each HEARTBEAT with {@code OK|ACK n} (n = lines it has stored on this
 * connection) and sends a final ACK when it shuts down gracefully. Acknowledged
 * lines are forgotten; on disconnect any un-acknowledged lines are put back at the
 * front of the buffer and re-sent after reconnecting.</p>
 */
public final class LogAgent {

    static final long HEARTBEAT_INTERVAL_MS = 5_000;
    static final long RECONNECT_DELAY_MS = 3_000;
    static final int BUFFER_CAPACITY = 5_000;
    static final int CONNECT_TIMEOUT_MS = 3_000;
    /** Server ACKs every heartbeat (5 s); 20 s of silence means the connection is dead. */
    static final int READ_TIMEOUT_MS = 20_000;
    static final long STATUS_INTERVAL_MS = 30_000;

    private final String host;
    private final int port;
    private final String agentName;
    private final Path file;
    private final LineBuffer buffer = new LineBuffer(BUFFER_CAPACITY);
    private final FileTailer tailer;
    private final AtomicLong linesRead = new AtomicLong();
    private final AtomicLong linesAcked = new AtomicLong();
    private volatile boolean running = true;
    private volatile Session current;

    /**
     * @param host      server host
     * @param port      server port
     * @param agentName unique agent name
     * @param file      file to tail
     * @param fromStart read the existing file content first
     */
    public LogAgent(String host, int port, String agentName, Path file, boolean fromStart) {
        this.host = host;
        this.port = port;
        this.agentName = agentName;
        this.file = file;
        this.tailer = new FileTailer(file, fromStart, line -> {
            linesRead.incrementAndGet();
            buffer.add(line);
        });
    }

    /**
     * Program entry point.
     *
     * @param args see class description
     */
    public static void main(String[] args) {
        List<String> rest = Colors.applyFlag(args);
        boolean fromStart = rest.remove("--from-start");
        if (rest.size() != 4) {
            System.err.println("Usage: java logiclens.agent.LogAgent <serverHost> <port> <agentName> <logFilePath> [--from-start] [--no-color]");
            System.exit(2);
        }
        int port;
        try {
            port = Integer.parseInt(rest.get(1));
        } catch (NumberFormatException e) {
            System.err.println("Invalid port: " + rest.get(1));
            System.exit(2);
            return;
        }
        String name = rest.get(2).trim();
        if (name.isEmpty()) {
            System.err.println("Agent name must not be empty");
            System.exit(2);
        }
        new LogAgent(rest.get(0), port, name, Paths.get(rest.get(3)), fromStart).run();
    }

    /** Starts the tailer and runs the connect/send loop until the program is stopped. */
    public void run() {
        Thread tailThread = new Thread(tailer, "tailer");
        tailThread.setDaemon(true); // must not keep the JVM alive on its own
        tailThread.start();
        Runtime.getRuntime().addShutdownHook(new Thread(this::onShutdown, "agent-shutdown"));
        Thread console = new Thread(LogAgent::readConsole, "agent-console");
        console.setDaemon(true);
        console.start();
        AgentConsole.info(Colors.bold("LogicLens agent '" + agentName + "'") + " tailing " + file.toAbsolutePath()
                + " -> " + host + ":" + port);

        while (running) {
            Session s = connect();
            if (s == null) {
                sleep(RECONNECT_DELAY_MS); // connect() already printed why
                continue;
            }
            current = s;
            s.run();
            current = null;
            if (running) {
                AgentConsole.warn("Disconnected from server - reconnecting in " + RECONNECT_DELAY_MS / 1000
                        + "s (" + buffer.size() + " lines buffered)");
                sleep(RECONNECT_DELAY_MS);
            }
        }
    }

    /**
     * Opens a TCP connection and performs the REGISTER handshake.
     *
     * @return a ready session, or null if the server is unreachable or refused us
     */
    private Session connect() {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(CONNECT_TIMEOUT_MS); // for the handshake reply only
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            out.println(Protocol.encode(Protocol.REGISTER, agentName, file.getFileName().toString()));
            out.flush();
            String[] reply = Protocol.decode(in.readLine());
            if (!Protocol.OK.equals(Protocol.command(reply))) {
                AgentConsole.error("Server refused registration: " + Protocol.field(reply, 1, "no reply")
                        + " - retrying in " + RECONNECT_DELAY_MS / 1000 + "s");
                closeQuietly(socket);
                return null;
            }
            socket.setSoTimeout(READ_TIMEOUT_MS);
            AgentConsole.ok("Connected to " + host + ":" + port + " as '" + agentName + "'"
                    + (buffer.size() > 0 ? " - flushing " + buffer.size() + " buffered lines" : ""));
            return new Session(socket, in, out);
        } catch (IOException e) {
            AgentConsole.warn("Server " + host + ":" + port + " unreachable (" + e.getMessage() + ") - retrying in "
                    + RECONNECT_DELAY_MS / 1000 + "s, " + buffer.size() + " lines buffered");
            closeQuietly(socket);
            return null;
        }
    }

    /**
     * Reads the console: {@code quit} stops the agent gracefully (same as Ctrl+C - the
     * shutdown hook sends BYE). Lets the Demo Control Panel stop agents cleanly on
     * Windows, where killing a process skips shutdown hooks. End of input is ignored.
     */
    private static void readConsole() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String cmd = line.trim().toLowerCase(java.util.Locale.ROOT);
                if (cmd.equals("quit") || cmd.equals("q")) {
                    System.exit(0);
                }
            }
        } catch (IOException e) {
            // no console - nothing to read
        }
    }

    /** Shutdown hook: say BYE so the server logs a clean sign-off. */
    private void onShutdown() {
        running = false;
        tailer.stop();
        Session s = current;
        if (s != null) {
            s.sendBye();
        }
        AgentConsole.info("Agent stopped. Lines read: " + linesRead.get() + ", acknowledged by server: "
                + linesAcked.get() + ", still buffered: " + buffer.size() + ", dropped: " + buffer.dropped());
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException e) {
            // ignore
        }
    }

    /** A line that has been written to the socket but not yet acknowledged. */
    private record InFlight(long seq, String line) {
    }

    /**
     * One TCP connection to the server. Lives until the connection breaks.
     */
    private final class Session {
        private final Socket socket;
        private final BufferedReader in;
        private final PrintWriter out;
        /** Sent-but-unacknowledged lines, oldest first. Guarded by itself. */
        private final Deque<InFlight> inFlight = new ArrayDeque<>();
        private volatile boolean alive = true;
        private long seq;

        Session(Socket socket, BufferedReader in, PrintWriter out) {
            this.socket = socket;
            this.in = in;
            this.out = out;
        }

        /** Sender loop: runs on the main thread until the connection dies or the agent stops. */
        void run() {
            Thread reader = new Thread(this::readLoop, "server-reader");
            reader.setDaemon(true);
            reader.start();
            long lastHeartbeat = 0;
            long lastStatus = System.currentTimeMillis();
            try {
                while (running && alive) {
                    long now = System.currentTimeMillis();
                    if (now - lastHeartbeat >= HEARTBEAT_INTERVAL_MS) {
                        send(Protocol.encode(Protocol.HEARTBEAT, agentName));
                        lastHeartbeat = now;
                    }
                    if (now - lastStatus >= STATUS_INTERVAL_MS) {
                        AgentConsole.info("Status: read=" + linesRead.get() + " acked=" + linesAcked.get()
                                + " in-flight=" + inFlightSize() + " buffered=" + buffer.size());
                        lastStatus = now;
                    }
                    // Sleep until a line arrives or the next heartbeat is due (no busy-waiting).
                    long waitMs = Math.max(1, HEARTBEAT_INTERVAL_MS - (now - lastHeartbeat));
                    String line = buffer.take(Math.min(waitMs, 1_000));
                    int batch = 0;
                    while (line != null) {
                        // sendLog always records the line as in-flight, so even if the
                        // connection just died it will be re-queued, never lost.
                        sendLog(line);
                        // drain quickly in batches, then flush once
                        line = (alive && ++batch < 500) ? buffer.poll() : null;
                    }
                    out.flush();
                    if (out.checkError()) { // PrintWriter swallows IOExceptions; this reveals them
                        alive = false;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                finish(reader);
            }
        }

        private void sendLog(String rawLine) {
            LogEntry e = LogEntry.parseLine(agentName, rawLine);
            String msg = e.toProtocol();
            synchronized (inFlight) {
                inFlight.addLast(new InFlight(++seq, rawLine));
            }
            synchronized (this) {
                out.println(msg); // flushed by the caller after the batch
            }
        }

        private synchronized void send(String msg) {
            out.println(msg);
            out.flush();
            if (out.checkError()) {
                alive = false;
            }
        }

        void sendBye() {
            if (alive) {
                send(Protocol.encode(Protocol.BYE, agentName));
            }
        }

        /** Reader thread: processes ACKs and detects disconnects. */
        private void readLoop() {
            try {
                String line;
                while ((line = in.readLine()) != null) {
                    String[] f = Protocol.decode(line);
                    String cmd = Protocol.command(f);
                    String info = Protocol.field(f, 1, "");
                    if (Protocol.OK.equals(cmd) && info.startsWith(Protocol.ACK_PREFIX)) {
                        acknowledge(info.substring(Protocol.ACK_PREFIX.length()).trim());
                    } else if (Protocol.ERR.equals(cmd)) {
                        AgentConsole.error("Server error: " + info);
                    }
                }
                if (running) {
                    AgentConsole.warn("Server closed the connection");
                }
            } catch (SocketTimeoutException e) {
                AgentConsole.warn("No reply from server for " + READ_TIMEOUT_MS / 1000 + "s - connection considered dead");
            } catch (IOException e) {
                if (running) {
                    AgentConsole.warn("Connection lost: " + e.getMessage());
                }
            } finally {
                alive = false;
                buffer.wakeUp(); // wake the sender so it notices immediately
            }
        }

        private void acknowledge(String countText) {
            long n;
            try {
                n = Long.parseLong(countText);
            } catch (NumberFormatException e) {
                return;
            }
            synchronized (inFlight) {
                while (!inFlight.isEmpty() && inFlight.peekFirst().seq() <= n) {
                    inFlight.pollFirst();
                    linesAcked.incrementAndGet();
                }
            }
        }

        private int inFlightSize() {
            synchronized (inFlight) {
                return inFlight.size();
            }
        }

        /**
         * Ends the session: wait for the reader to process any final ACK, close the
         * socket, then return un-acknowledged lines to the buffer for re-sending.
         */
        private void finish(Thread reader) {
            alive = false;
            try {
                reader.join(3_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            closeQuietly(socket);
            List<String> unacked = new ArrayList<>();
            synchronized (inFlight) {
                for (InFlight f : inFlight) {
                    unacked.add(f.line());
                }
                inFlight.clear();
            }
            if (!unacked.isEmpty() && running) {
                buffer.requeueFront(unacked);
                AgentConsole.warn("Re-queued " + unacked.size() + " unacknowledged lines for re-sending");
            }
        }
    }
}
