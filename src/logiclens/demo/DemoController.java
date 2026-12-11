package logiclens.demo;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Starts, stops and steers all demo processes. Contains no Swing code, so it can be
 * tested on its own; the {@link DemoControlPanel} only calls these methods.
 *
 * <p>Every action runs on one background worker thread, one after another, so a
 * slow action (e.g. waiting for the server to start) never freezes the window and
 * two button clicks can never interleave.</p>
 */
final class DemoController {

    /** One simulated application: an agent watching a file written by a generator. */
    record App(String agent, String profile, String file, String description) {
    }

    /** The three demo applications. */
    static final List<App> APPS = List.of(
            new App("web-server-1", "web", "sample/web.log", "Website"),
            new App("db-server", "db", "sample/db.log", "Database"),
            new App("payment-app", "payment", "sample/payment.log", "Payment service"));

    /** Normal error rate of a healthy application, in %. */
    static final int NORMAL_ERROR_RATE = 2;
    /** Error rate used by the "database failure" scenario, in %. */
    static final int FAILURE_ERROR_RATE = 60;
    /** Lines per second written by each generator. */
    static final int LINES_PER_SECOND = 2;
    /** Pause between stopping and restarting the server in the restart scenario. */
    static final int SERVER_DOWN_SECONDS = 8;

    /** Receives output and events; called on background threads. */
    interface Listener {
        /**
         * @param key  process key ({@code server}, {@code agent:<name>}, {@code gen:<name>}, {@code dashboard})
         * @param line one output line
         */
        void output(String key, String line);

        /** @param text short message for the status bar / event log */
        void event(String text);

        /** Some process started or stopped. */
        void statusChanged();
    }

    private final File root;
    private final int port;
    private final Listener listener;
    private final Map<String, DemoProcess> processes = new LinkedHashMap<>();
    private final Map<String, Integer> errorRates = new LinkedHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "demo-worker");
        t.setDaemon(true);
        return t;
    });
    private volatile CountDownLatch serverReady = new CountDownLatch(1);

    /**
     * @param root     project root (working directory of the children)
     * @param port     server port
     * @param listener receives output and events
     */
    DemoController(File root, int port, Listener listener) {
        this.root = root;
        this.port = port;
        this.listener = listener;
        String p = String.valueOf(port);
        add("server", "Server", "logiclens.server.LogServer", List.of(p, "--no-color"));
        for (App a : APPS) {
            add("agent:" + a.agent(), "Agent " + a.agent(), "logiclens.agent.LogAgent",
                    List.of("localhost", p, a.agent(), a.file(), "--no-color"));
            add("gen:" + a.agent(), "Generator " + a.profile(), "logiclens.tools.LogGenerator",
                    List.of(a.file(), a.profile(), String.valueOf(LINES_PER_SECOND), String.valueOf(NORMAL_ERROR_RATE)));
            errorRates.put(a.agent(), NORMAL_ERROR_RATE);
        }
        add("dashboard", "Dashboard", "logiclens.dashboard.LogDashboard", List.of("localhost", p, "dashboard"));
        Runtime.getRuntime().addShutdownHook(new Thread(this::killAll, "demo-cleanup"));
    }

    private void add(String key, String name, String mainClass, List<String> args) {
        processes.put(key, new DemoProcess(name, mainClass, args, root, line -> onOutput(key, line)));
    }

    private void onOutput(String key, String line) {
        if (key.equals("server") && line.contains("listening on port")) {
            serverReady.countDown();
        }
        if (line.startsWith("--- st")) {
            listener.statusChanged();
        }
        listener.output(key, line);
    }

    /** @return process keys in display order */
    List<String> keys() {
        return new ArrayList<>(processes.keySet());
    }

    /**
     * @param key process key
     * @return the process
     */
    DemoProcess process(String key) {
        return processes.get(key);
    }

    /**
     * @param key process key
     * @return true if running
     */
    boolean isRunning(String key) {
        DemoProcess p = processes.get(key);
        return p != null && p.isAlive();
    }

    /**
     * @param agent agent name
     * @return current error rate of its generator in %
     */
    synchronized int errorRate(String agent) {
        return errorRates.getOrDefault(agent, NORMAL_ERROR_RATE);
    }

    /** @return server port */
    int port() {
        return port;
    }

    // ------------------------------------------------------------------ actions

    /**
     * Starts everything in the right order: server, agents, generators, dashboard.
     *
     * @param withDashboard false to skip the dashboard window (used by tests)
     */
    void startAll(boolean withDashboard) {
        run(() -> {
            listener.event("Starting the demo...");
            deleteOldSampleFiles();
            if (!startServerAndWait()) {
                return;
            }
            for (App a : APPS) {
                startQuietly("agent:" + a.agent());
            }
            sleep(500);
            for (App a : APPS) {
                synchronized (this) {
                    errorRates.put(a.agent(), NORMAL_ERROR_RATE);
                }
                startQuietly("gen:" + a.agent());
            }
            if (withDashboard) {
                sleep(500);
                startQuietly("dashboard");
            }
            listener.event("Demo running: 1 server, 3 applications with agents" + (withDashboard ? ", dashboard" : ""));
        });
    }

    /** Opens the dashboard window again (e.g. after it was closed). */
    void startDashboard() {
        run(() -> startQuietly("dashboard"));
    }

    /** Stops everything: dashboard and generators first, then agents (gracefully), then the server. */
    void stopAll() {
        run(() -> {
            listener.event("Stopping everything...");
            stopProcess("dashboard", null);
            for (App a : APPS) {
                stopProcess("gen:" + a.agent(), "q");
            }
            for (App a : APPS) {
                stopProcess("agent:" + a.agent(), "quit");
            }
            stopProcess("server", "quit");
            listener.event("All demo processes stopped.");
        });
    }

    /**
     * Changes how many ERROR lines an application writes.
     *
     * @param agent   agent name
     * @param percent 0-100
     */
    void setErrorRate(String agent, int percent) {
        int p = Math.max(0, Math.min(100, percent));
        synchronized (this) {
            errorRates.put(agent, p);
        }
        run(() -> {
            if (processes.get("gen:" + agent).send(String.valueOf(p))) {
                listener.event(agent + ": error rate set to " + p + "%");
            } else {
                listener.event(agent + " is not running - start the demo first");
            }
        });
    }

    /** Scenario: the database starts failing (lots of ERROR lines). */
    void databaseFailure() {
        listener.event("Scenario: database failure - db-server now writes " + FAILURE_ERROR_RATE + "% errors");
        setErrorRate("db-server", FAILURE_ERROR_RATE);
    }

    /** Scenario: every application goes back to normal. */
    void fixEverything() {
        listener.event("All applications back to a normal " + NORMAL_ERROR_RATE + "% error rate");
        for (App a : APPS) {
            setErrorRate(a.agent(), NORMAL_ERROR_RATE);
        }
    }

    /** Scenario: the website runs out of memory (one CRITICAL keyword line). */
    void outOfMemory() {
        run(() -> {
            if (processes.get("gen:web-server-1").send("oom")) {
                listener.event("Scenario: web-server-1 wrote an OutOfMemoryError line");
            } else {
                listener.event("web-server-1 is not running - start the demo first");
            }
        });
    }

    /**
     * Scenario: an agent's machine crashes - the process is killed without saying goodbye.
     *
     * @param agent agent name
     */
    void crashAgent(String agent) {
        run(() -> {
            DemoProcess p = processes.get("agent:" + agent);
            if (!p.isAlive()) {
                listener.event(agent + " agent is not running");
                return;
            }
            p.kill();
            listener.event("Scenario: " + agent + " agent CRASHED (killed). The server notices after ~15 s of silence.");
        });
    }

    /**
     * Restarts a crashed agent; it reconnects and the server reports it back online.
     *
     * @param agent agent name
     */
    void restartAgent(String agent) {
        run(() -> {
            if (startQuietly("agent:" + agent)) {
                listener.event(agent + " agent restarted - it reconnects and sends what it missed");
            }
        });
    }

    /** Scenario: the central server is restarted; agents buffer meanwhile, nothing is lost. */
    void restartServer() {
        run(() -> {
            DemoProcess server = processes.get("server");
            if (!server.isAlive()) {
                listener.event("Server is not running - starting it");
                startServerAndWait();
                return;
            }
            listener.event("Scenario: stopping the central server. Agents keep collecting lines in memory...");
            server.stop("quit", 5_000);
            listener.statusChanged();
            for (int s = SERVER_DOWN_SECONDS; s > 0; s--) {
                listener.event("Server is DOWN - restarting in " + s + " s (agents are buffering)");
                sleep(1_000);
            }
            if (startServerAndWait()) {
                listener.event("Server is back. Agents reconnect within 3 s and send their buffered lines.");
            }
        });
    }

    /** Kills every child at once (window closed / JVM exit). */
    void killAll() {
        for (DemoProcess p : processes.values()) {
            p.kill();
        }
    }

    /**
     * Stops the worker after the queued actions have finished.
     *
     * @param millis maximum wait
     * @throws InterruptedException if interrupted
     */
    void awaitIdle(long millis) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        worker.execute(done::countDown);
        done.await(millis, TimeUnit.MILLISECONDS);
    }

    // ------------------------------------------------------------------ helpers

    private void run(Runnable action) {
        worker.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                listener.event("Error: " + e);
            }
            listener.statusChanged();
        });
    }

    private boolean startServerAndWait() {
        if (isRunning("server")) {
            return true;
        }
        serverReady = new CountDownLatch(1);
        if (!startQuietly("server")) {
            return false;
        }
        try {
            if (serverReady.await(15, TimeUnit.SECONDS)) {
                return true;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        listener.event("Server did not start - see the Server tab (is port " + port + " already in use?)");
        return false;
    }

    private boolean startQuietly(String key) {
        DemoProcess p = processes.get(key);
        try {
            p.start();
            listener.statusChanged();
            return true;
        } catch (IOException e) {
            listener.event("Could not start " + p.name() + ": " + e.getMessage());
            return false;
        }
    }

    private void stopProcess(String key, String quitCommand) {
        processes.get(key).stop(quitCommand, 4_000);
        listener.statusChanged();
    }

    /** Old sample files would make agents start with a huge backlog - start fresh. */
    private void deleteOldSampleFiles() {
        for (App a : APPS) {
            if (isRunning("gen:" + a.agent())) {
                continue;
            }
            try {
                Files.deleteIfExists(new File(root, a.file()).toPath());
            } catch (IOException e) {
                listener.event("Could not delete old " + a.file() + ": " + e.getMessage());
            }
        }
        new File(root, "sample").mkdirs();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
