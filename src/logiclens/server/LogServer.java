package logiclens.server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import logiclens.common.Colors;
import logiclens.common.LogEntry;
import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * LogicLens central server.
 *
 * <p>Usage: {@code java logiclens.server.LogServer [port] [--verbose] [--no-color]}</p>
 *
 * <p><b>How it works:</b> the main thread sits in {@link ServerSocket#accept()},
 * which blocks until a client connects. Each accepted {@link Socket} is handed to a
 * new {@link ClientHandler} running on a cached thread pool, so the main thread can
 * immediately go back to accepting. A cached pool creates threads on demand and
 * re-uses idle ones, giving "one thread per connection" without paying the thread
 * creation cost again for every short connection.</p>
 *
 * <p>Shared components (all thread-safe): {@link LogStore}, {@link StatsEngine},
 * {@link AgentRegistry}, {@link AlertEngine}, {@link Broadcaster} and the
 * {@link HeartbeatMonitor} background task.</p>
 *
 * <p>Server console commands: {@code status}, {@code quit}.</p>
 */
public final class LogServer {

    /** How often a one-line summary is printed on the server console. */
    static final long SUMMARY_INTERVAL_SECONDS = 30;

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final int port;
    private final boolean verbose;
    private final ExecutorService clientPool = Executors.newCachedThreadPool();
    private final AgentRegistry registry = new AgentRegistry();
    private final Broadcaster broadcaster = new Broadcaster();
    private final StatsEngine stats = new StatsEngine();
    private final AlertEngine alerts = new AlertEngine(broadcaster);
    private final HeartbeatMonitor heartbeatMonitor = new HeartbeatMonitor(registry, alerts);
    private final ScheduledExecutorService summaryTimer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "summary");
        t.setDaemon(true);
        return t;
    });
    private final Set<ClientHandler> activeHandlers = ConcurrentHashMap.newKeySet();
    private final AtomicInteger connectionCounter = new AtomicInteger();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private volatile LogStore store;
    private volatile ServerSocket serverSocket;
    private long lastSummaryTotal = -1;

    /**
     * @param port    TCP port to listen on
     * @param verbose print every received log line on the console
     */
    public LogServer(int port, boolean verbose) {
        this.port = port;
        this.verbose = verbose;
    }

    /**
     * Program entry point.
     *
     * @param args {@code [port] [--verbose] [--no-color]}
     */
    public static void main(String[] args) {
        List<String> rest = Colors.applyFlag(args);
        boolean verbose = rest.remove("--verbose");
        int port = Protocol.DEFAULT_PORT;
        if (rest.size() > 1) {
            usage();
        }
        if (!rest.isEmpty()) {
            try {
                port = Integer.parseInt(rest.get(0));
                if (port < 1 || port > 65535) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                System.err.println("Invalid port: " + rest.get(0));
                usage();
            }
        }
        new LogServer(port, verbose).start();
    }

    private static void usage() {
        System.err.println("Usage: java logiclens.server.LogServer [port] [--verbose] [--no-color]");
        System.exit(2);
    }

    /** Binds the port and runs the accept loop until shutdown. */
    public void start() {
        try {
            store = new LogStore(Paths.get("logs"), LogStore.DEFAULT_CAPACITY);
            serverSocket = new ServerSocket(port);
        } catch (IOException e) {
            System.err.println("Cannot start server on port " + port + ": " + e.getMessage());
            System.exit(1);
            return;
        }
        // The shutdown hook runs on Ctrl+C / SIGTERM / System.exit and lets us close cleanly.
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "shutdown-hook"));
        heartbeatMonitor.start();
        summaryTimer.scheduleAtFixedRate(this::printSummaryIfChanged, SUMMARY_INTERVAL_SECONDS,
                SUMMARY_INTERVAL_SECONDS, TimeUnit.SECONDS);
        startConsoleThread();

        ServerConsole.raw(Colors.bold("LogicLens server listening on port " + port)
                + Colors.gray("  (logs -> " + store.getLogDir().toAbsolutePath() + ")"));
        ServerConsole.raw(Colors.gray("Type 'status' for a summary, 'quit' or Ctrl+C to stop."));

        while (!shuttingDown.get()) {
            try {
                Socket client = serverSocket.accept(); // blocks until a client connects
                ClientHandler handler = new ClientHandler(client, this, connectionCounter.incrementAndGet());
                try {
                    clientPool.execute(handler);       // one pool thread per connection
                } catch (RejectedExecutionException e) {
                    handler.forceClose();              // pool already shut down
                }
            } catch (IOException e) {
                if (!shuttingDown.get()) {
                    ServerConsole.error("accept() failed: " + e.getMessage());
                }
            }
        }
    }

    // --------------------------------------------------------------- dispatch

    /**
     * Central dispatch for every received log line (called by agent handler threads,
     * concurrently). Every component used here is thread-safe.
     *
     * @param entry the received entry
     */
    void onLogReceived(LogEntry entry) {
        store.add(entry);
        stats.record(entry);
        broadcaster.broadcastLog(entry);
        alerts.onLog(entry);
        if (verbose) {
            ServerConsole.raw(Colors.gray("[" + entry.getAgent() + "] ") + entry.timeOfDay() + " "
                    + Colors.forLevel(entry.getLevel(), String.format("%-5s %s", entry.getLevel(), entry.getMessage())));
        }
    }

    /**
     * Called after an agent registered successfully.
     *
     * @param name   agent name
     * @param result registration outcome
     */
    void agentRegistered(String name, AgentRegistry.RegisterResult result) {
        if (result == AgentRegistry.RegisterResult.BACK_ONLINE) {
            alerts.agentBackOnline(name);
        }
    }

    // ------------------------------------------------------- command results

    /** @return rows for STATS: {@code section \t key \t value} */
    List<String> statsRows() {
        List<String> rows = new ArrayList<>();
        long total = stats.total();
        long uptimeSec = Math.max(1, stats.uptimeMillis() / 1000);
        rows.add(row("summary", "Total lines", String.valueOf(total)));
        rows.add(row("summary", "Errors (last 60s)", String.valueOf(stats.errorsLastMinute())));
        Map.Entry<String, Long> busiest = stats.busiestAgent();
        rows.add(row("summary", "Busiest agent", busiest == null ? "-" : busiest.getKey() + " (" + busiest.getValue() + " lines)"));
        rows.add(row("summary", "Agents online", registry.onlineCount() + " / " + registry.snapshot().size()));
        rows.add(row("summary", "Viewers connected", String.valueOf(broadcaster.viewerCount())));
        rows.add(row("summary", "Avg lines/sec", String.format(Locale.ROOT, "%.2f", (double) total / uptimeSec)));
        rows.add(row("summary", "Lines in memory", store.size() + " / " + LogStore.DEFAULT_CAPACITY));
        rows.add(row("summary", "Alerts raised", String.valueOf(alerts.history().size())));
        rows.add(row("summary", "Uptime", formatDuration(uptimeSec)));
        for (LogLevel l : LogLevel.values()) {
            rows.add(row("level", l.name(), String.valueOf(stats.count(l))));
        }
        for (Map.Entry<String, Long> e : stats.perAgent()) {
            rows.add(row("agent", e.getKey(), String.valueOf(e.getValue())));
        }
        for (Map.Entry<String, Long> e : stats.topErrors()) {
            rows.add(row("toperror", String.valueOf(e.getValue()), e.getKey()));
        }
        return rows;
    }

    /** @return rows for AGENTS: name, file, status, connected, last seen, lines */
    List<String> agentRows() {
        List<String> rows = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (AgentRegistry.AgentInfo a : registry.snapshot()) {
            String lastSeen = LocalDateTime.ofInstant(Instant.ofEpochMilli(a.getLastSeenMillis()), ZoneId.systemDefault())
                    .format(CLOCK) + " (" + (now - a.getLastSeenMillis()) / 1000 + "s ago)";
            rows.add(String.join(Protocol.COLUMN_SEPARATOR, a.getName(), a.getFileName(), a.getStatus().name(),
                    a.isConnected() ? "yes" : "no", lastSeen, String.valueOf(a.getLineCount())));
        }
        return rows;
    }

    /** @return rows for ALERTS, oldest first */
    List<String> alertRows() {
        List<String> rows = new ArrayList<>();
        for (Alert a : alerts.history()) {
            rows.add(a.toResultRow());
        }
        return rows;
    }

    private static String row(String... cols) {
        return String.join(Protocol.COLUMN_SEPARATOR, cols);
    }

    private static String formatDuration(long seconds) {
        return String.format("%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    }

    // ---------------------------------------------------------------- console

    private void startConsoleThread() {
        Thread t = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    String cmd = line.trim().toLowerCase(Locale.ROOT);
                    if (cmd.equals("quit") || cmd.equals("exit") || cmd.equals("shutdown")) {
                        System.exit(0); // runs the shutdown hook
                    } else if (cmd.equals("status")) {
                        printSummary();
                    } else if (!cmd.isEmpty()) {
                        ServerConsole.info("Server commands: status, quit");
                    }
                }
            } catch (IOException e) {
                // no console (running in background) - that's fine
            }
        }, "server-console");
        t.setDaemon(true);
        t.start();
    }

    private void printSummaryIfChanged() {
        try {
            long total = stats.total();
            if (total != lastSummaryTotal) {
                lastSummaryTotal = total;
                printSummary();
            }
        } catch (RuntimeException e) {
            ServerConsole.error("Summary error: " + e);
        }
    }

    private void printSummary() {
        ServerConsole.info(Colors.bold("[summary]") + " lines=" + stats.total()
                + " (INFO " + stats.count(LogLevel.INFO) + ", WARN " + stats.count(LogLevel.WARN)
                + ", ERROR " + stats.count(LogLevel.ERROR) + ")  agents online=" + registry.onlineCount()
                + "  viewers=" + broadcaster.viewerCount() + "  alerts=" + alerts.history().size());
    }

    // ------------------------------------------------------------ lifecycle

    void connectionOpened(ClientHandler h) {
        activeHandlers.add(h);
    }

    void connectionClosed(ClientHandler h) {
        activeHandlers.remove(h);
    }

    /** @return true once shutdown has begun */
    boolean isShuttingDown() {
        return shuttingDown.get();
    }

    /** @return the agent registry */
    AgentRegistry getRegistry() {
        return registry;
    }

    /** @return the log store */
    LogStore getStore() {
        return store;
    }

    /** @return the broadcaster */
    Broadcaster getBroadcaster() {
        return broadcaster;
    }

    /** @return the shared client thread pool */
    ExecutorService getPool() {
        return clientPool;
    }

    /**
     * Graceful shutdown (runs in the shutdown hook):
     * <ol>
     *   <li>close the ServerSocket so no new clients are accepted;</li>
     *   <li>send each agent a final ACK and half-close, so agents know exactly which
     *       lines were stored and will re-send the rest after we restart;</li>
     *   <li>close viewer connections;</li>
     *   <li>wait up to 3 s for handler threads, then force-close what remains;</li>
     *   <li>flush and close the log files.</li>
     * </ol>
     * Safe to call more than once.
     */
    void shutdown() {
        if (!shuttingDown.compareAndSet(false, true)) {
            return;
        }
        ServerConsole.event("Shutting down...");
        heartbeatMonitor.stop();
        summaryTimer.shutdownNow();
        try {
            if (serverSocket != null) {
                serverSocket.close(); // makes accept() throw, ending the main loop
            }
        } catch (IOException e) {
            // ignore
        }
        for (ClientHandler h : activeHandlers) {
            if (h.isAgent()) {
                h.beginGracefulClose();
            } else {
                h.forceClose();
            }
        }
        clientPool.shutdown();
        try {
            if (!clientPool.awaitTermination(3, TimeUnit.SECONDS)) {
                for (ClientHandler h : activeHandlers) {
                    h.forceClose();
                }
                clientPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (store != null) {
            store.close(); // flush every log file to disk
            ServerConsole.event("Server stopped. " + store.totalStored() + " lines stored this session.");
        }
    }
}
