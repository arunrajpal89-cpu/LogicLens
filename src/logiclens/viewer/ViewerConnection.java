package logiclens.viewer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * The network side of a viewer, shared by the console {@link LogViewer} and the
 * graphical {@code LogDashboard}.
 *
 * <p>A background thread connects to the server, sends {@code VIEWER|name}, then reads
 * everything the server pushes and hands it to a {@link Listener}. If the connection
 * drops it reconnects every 3 s and restores the subscription and level filter.</p>
 *
 * <p><b>Threading:</b> listener methods are called on the network thread. A GUI must
 * hand the data over to its own UI thread (Swing: {@code SwingUtilities.invokeLater}).</p>
 */
public final class ViewerConnection {

    /** Delay between reconnect attempts. */
    public static final long RECONNECT_DELAY_MS = 3_000;
    /** TCP connect timeout. */
    public static final int CONNECT_TIMEOUT_MS = 3_000;

    /** Receives everything coming from the server. All methods have empty defaults. */
    public interface Listener {
        /**
         * @param welcome   server's welcome text
         * @param reconnect true if this is not the first successful connection
         */
        default void connected(String welcome, boolean reconnect) {
        }

        /** An established connection was lost (a reconnect loop starts). */
        default void connectionLost() {
        }

        /**
         * A connection attempt failed.
         *
         * @param reason        error text
         * @param everConnected whether we were ever connected before
         */
        default void connectFailed(String reason, boolean everConnected) {
        }

        /** @param entry a live log line */
        default void log(LogEntry entry) {
        }

        /**
         * @param severity INFO / HIGH / CRITICAL
         * @param agent    agent name
         * @param message  alert text
         * @param time     time raised
         */
        default void alert(String severity, String agent, String message, String time) {
        }

        /** @param info text of an {@code OK} reply */
        default void ok(String info) {
        }

        /** @param reason text of an {@code ERR} reply */
        default void error(String reason) {
        }

        /**
         * @param tag  the tag given to {@link #sendResultCommand}, e.g. "STATS"
         * @param rows tab-separated RESULT rows
         */
        default void result(String tag, List<String> rows) {
        }
    }

    private final String host;
    private final int port;
    private final String viewerName;
    private final Listener listener;

    /** Guards {@link #out}: user threads and the network thread both send. */
    private final Object sendLock = new Object();
    private PrintWriter out;

    /** Result commands awaiting their RESULT_END, in send order (the server answers in order). */
    private final Queue<String> pendingResults = new ConcurrentLinkedQueue<>();
    /** Rows of the block currently being received (network thread only). */
    private final List<String> resultRows = new ArrayList<>();

    private volatile String subscription;           // remembered for reconnects; null = not live
    private volatile String filter = Protocol.ALL;  // remembered for reconnects
    private volatile boolean running = true;

    /**
     * @param host       server host
     * @param port       server port
     * @param viewerName name shown on the server (may be empty)
     * @param listener   receiver of server messages
     */
    public ViewerConnection(String host, int port, String viewerName, Listener listener) {
        this.host = host;
        this.port = port;
        this.viewerName = viewerName == null ? "" : viewerName;
        this.listener = listener;
    }

    /** Starts the background network thread. */
    public void start() {
        Thread t = new Thread(this::networkLoop, "viewer-network");
        t.setDaemon(true);
        t.start();
    }

    /** @return true while a session with the server is open */
    public boolean isConnected() {
        synchronized (sendLock) {
            return out != null;
        }
    }

    /** @return "host:port" */
    public String address() {
        return host + ":" + port;
    }

    /**
     * Sends one encoded protocol line.
     *
     * @param message encoded line
     * @return false if not connected or the write failed
     */
    public boolean send(String message) {
        synchronized (sendLock) {
            if (out == null) {
                return false;
            }
            out.println(message);
            out.flush();
            return !out.checkError();
        }
    }

    /**
     * Sends a command whose answer is a RESULT block; the block is delivered to
     * {@link Listener#result} with the given tag.
     *
     * @param tag     tag identifying the request (e.g. "STATS" or "SEARCH timeout")
     * @param message encoded command
     * @return false if not sent
     */
    public boolean sendResultCommand(String tag, String message) {
        pendingResults.add(tag); // register BEFORE sending so the reply can be matched
        if (!send(message)) {
            pendingResults.remove(tag);
            return false;
        }
        return true;
    }

    /**
     * Subscribes to the live stream (and remembers it for reconnects).
     *
     * @param agentOrAll {@code ALL} or an agent name
     * @return false if not sent
     */
    public boolean subscribe(String agentOrAll) {
        subscription = agentOrAll;
        return send(Protocol.encode(Protocol.SUBSCRIBE, agentOrAll));
    }

    /** @return false if not sent */
    public boolean unsubscribe() {
        subscription = null;
        return send(Protocol.encode(Protocol.UNSUBSCRIBE));
    }

    /**
     * Sets the server-side level filter (and remembers it for reconnects).
     *
     * @param levelOrAll {@code INFO}, {@code WARN}, {@code ERROR} or {@code ALL}
     * @return false if not sent
     */
    public boolean setFilter(String levelOrAll) {
        filter = levelOrAll;
        return send(Protocol.encode(Protocol.FILTER, levelOrAll));
    }

    /** Says goodbye and stops reconnecting. */
    public void quit() {
        send(Protocol.encode(Protocol.QUIT));
        running = false;
    }

    // ----------------------------------------------------------------- network

    /** Network thread: connect, read until disconnected, wait 3 s, repeat. */
    private void networkLoop() {
        boolean everConnected = false;
        boolean connected = false; // true while a session is up; used to report a loss only once
        while (running) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                PrintWriter w = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                w.println(Protocol.encode(Protocol.VIEWER, viewerName));
                w.flush();
                String[] hello = Protocol.decode(in.readLine());
                if (!Protocol.OK.equals(Protocol.command(hello))) {
                    listener.connectFailed("server refused: " + Protocol.field(hello, 1, "no reply"), everConnected);
                } else {
                    pendingResults.clear();
                    resultRows.clear();
                    synchronized (sendLock) {
                        out = w;
                    }
                    listener.connected(Protocol.field(hello, 1, ""), everConnected);
                    everConnected = true;
                    connected = true;
                    restoreState();
                    readLoop(in);
                }
            } catch (IOException e) {
                if (running && !connected) {
                    listener.connectFailed(e.getMessage(), everConnected);
                }
            } finally {
                synchronized (sendLock) {
                    out = null;
                }
            }
            if (running) {
                if (connected) {
                    listener.connectionLost();
                    connected = false;
                }
                try {
                    Thread.sleep(RECONNECT_DELAY_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /** After a reconnect, re-apply the subscription and filter the user had set. */
    private void restoreState() {
        if (!Protocol.ALL.equals(filter)) {
            send(Protocol.encode(Protocol.FILTER, filter));
        }
        if (subscription != null) {
            send(Protocol.encode(Protocol.SUBSCRIBE, subscription));
        }
    }

    private void readLoop(BufferedReader in) throws IOException {
        String line;
        while ((line = in.readLine()) != null) {
            String[] f = Protocol.decode(line);
            switch (Protocol.command(f)) {
                case Protocol.LOG -> {
                    if (f.length >= 5) {
                        listener.log(new LogEntry(f[1], f[2], LogLevel.parseOrDefault(f[3], LogLevel.INFO), f[4]));
                    }
                }
                case Protocol.ALERT -> listener.alert(Protocol.field(f, 1, "?"), Protocol.field(f, 2, "?"),
                        Protocol.field(f, 3, ""), Protocol.field(f, 4, ""));
                case Protocol.OK -> listener.ok(Protocol.field(f, 1, ""));
                case Protocol.ERR -> listener.error(Protocol.field(f, 1, ""));
                case Protocol.RESULT -> resultRows.add(Protocol.field(f, 1, ""));
                case Protocol.RESULT_END -> {
                    String tag = pendingResults.poll();
                    List<String> rows = new ArrayList<>(resultRows);
                    resultRows.clear();
                    listener.result(tag == null ? "" : tag, rows);
                }
                default -> { } // ignore anything unknown (forward compatibility)
            }
        }
    }
}
