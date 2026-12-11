package logiclens.viewer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import logiclens.common.Colors;
import logiclens.common.LogEntry;
import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * LogicLens admin console (text mode). For the graphical version see
 * {@code logiclens.dashboard.LogDashboard}.
 *
 * <p>Usage: {@code java logiclens.viewer.LogViewer <serverHost> <port> [viewerName] [--no-color]}</p>
 *
 * <p><b>Two threads:</b> the <i>main</i> thread reads commands from the keyboard
 * and sends them; the network thread inside {@link ViewerConnection} reads everything
 * the server pushes (live logs, alerts, command results) and this class prints it.
 * Live logs therefore keep scrolling while the user is typing. If the server goes
 * away the connection reconnects every 3 s and restores the subscription and filter.</p>
 */
public final class LogViewer implements ViewerConnection.Listener {

    static final int SEARCH_MAX_RESULTS = 50;

    private final ViewerConnection connection;
    private volatile boolean running = true;

    /**
     * @param host       server host
     * @param port       server port
     * @param viewerName name shown on the server (may be empty)
     */
    public LogViewer(String host, int port, String viewerName) {
        this.connection = new ViewerConnection(host, port, viewerName, this);
    }

    /**
     * Program entry point.
     *
     * @param args see class description
     */
    public static void main(String[] args) {
        List<String> rest = Colors.applyFlag(args);
        if (rest.size() < 2 || rest.size() > 3) {
            System.err.println("Usage: java logiclens.viewer.LogViewer <serverHost> <port> [viewerName] [--no-color]");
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
        new LogViewer(rest.get(0), port, rest.size() == 3 ? rest.get(2) : "").run();
    }

    /** Starts the network thread and runs the command loop on the calling thread. */
    public void run() {
        print(Colors.bold("LogicLens Viewer") + " - connecting to " + connection.address()
                + Colors.gray("   (type 'help' for commands)"));
        connection.start();
        try (BufferedReader keyboard = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while (running && (line = keyboard.readLine()) != null) {
                handleCommand(line.trim());
            }
        } catch (IOException e) {
            print(Colors.red("Keyboard input error: " + e.getMessage()));
        }
        if (running) { // stdin closed (EOF) without 'quit'
            quit();
        }
    }

    // ---------------------------------------------------------------- commands

    private void handleCommand(String line) {
        if (line.isEmpty()) {
            return;
        }
        String[] parts = line.split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.ROOT);
        String arg = parts.length > 1 ? parts[1].trim() : "";
        boolean sent = true;
        switch (cmd) {
            case "live" -> sent = connection.subscribe(arg.isEmpty() ? Protocol.ALL : arg);
            case "stop" -> sent = connection.unsubscribe();
            case "filter" -> {
                String lvl = arg.toUpperCase(Locale.ROOT);
                if (!lvl.equals(Protocol.ALL) && LogLevel.parse(lvl) == null) {
                    print(Colors.yellow("Usage: filter <INFO|WARN|ERROR|ALL>"));
                    return;
                }
                sent = connection.setFilter(lvl.equals(Protocol.ALL) ? Protocol.ALL : LogLevel.parse(lvl).name());
            }
            case "search" -> {
                if (arg.isEmpty()) {
                    print(Colors.yellow("Usage: search <keyword>"));
                    return;
                }
                sent = connection.sendResultCommand("SEARCH " + arg,
                        Protocol.encode(Protocol.SEARCH, arg, String.valueOf(SEARCH_MAX_RESULTS)));
            }
            case "stats" -> sent = connection.sendResultCommand(Protocol.STATS, Protocol.encode(Protocol.STATS));
            case "agents" -> sent = connection.sendResultCommand(Protocol.AGENTS, Protocol.encode(Protocol.AGENTS));
            case "alerts" -> sent = connection.sendResultCommand(Protocol.ALERTS, Protocol.encode(Protocol.ALERTS));
            case "help", "?" -> printHelp();
            case "quit", "exit" -> quit();
            default -> print(Colors.yellow("Unknown command '" + cmd + "'. Type 'help' for the list of commands."));
        }
        if (!sent) {
            print(Colors.yellow("Not connected to the server - command not sent (reconnecting...)"));
        }
    }

    private void quit() {
        connection.quit();
        running = false;
        print(Colors.gray("Bye."));
    }

    private void printHelp() {
        TableFormatter t = new TableFormatter("COMMAND", "ACTION");
        t.addRow("live", "Stream logs from all agents");
        t.addRow("live <agent>", "Stream logs from one agent");
        t.addRow("stop", "Stop the live stream");
        t.addRow("filter <INFO|WARN|ERROR|ALL>", "Show only one level in the live stream (ALL = no filter)");
        t.addRow("search <keyword>", "Search stored logs (newest " + SEARCH_MAX_RESULTS + " matches)");
        t.addRow("stats", "Show statistics");
        t.addRow("agents", "List agents and their status");
        t.addRow("alerts", "Show alert history");
        t.addRow("help", "Show this help");
        t.addRow("quit", "Exit the viewer");
        print(t.render((col, cell) -> col == 0 ? Colors.cyan(cell) : cell));
    }

    // ------------------------------------------------------ server callbacks

    @Override
    public void connected(String welcome, boolean reconnect) {
        print(Colors.green((reconnect ? "Reconnected: " : "") + welcome));
    }

    @Override
    public void connectionLost() {
        print(Colors.yellow("Connection to server lost - reconnecting every "
                + ViewerConnection.RECONNECT_DELAY_MS / 1000 + "s..."));
    }

    @Override
    public void connectFailed(String reason, boolean everConnected) {
        if (!everConnected) {
            print(Colors.yellow("Cannot reach server " + connection.address() + " (" + reason
                    + ") - retrying every " + ViewerConnection.RECONNECT_DELAY_MS / 1000 + "s"));
        }
    }

    /** Live line: {@code [agentName] HH:mm:ss LEVEL message}, colored by level. */
    @Override
    public void log(LogEntry e) {
        print(Colors.cyan("[" + e.getAgent() + "]") + " " + Colors.gray(e.timeOfDay()) + " "
                + Colors.forLevel(e.getLevel(), String.format("%-5s %s", e.getLevel().name(), e.getMessage())));
    }

    /** Alert banner, e.g. {@code [!] ALERT [HIGH] db-server: 6 ERRORs in last 60s}. */
    @Override
    public void alert(String severity, String agent, String message, String time) {
        String text = Colors.alertIcon() + " ALERT [" + severity + "] " + agent + ": " + message;
        String colored = "INFO".equals(severity) ? Colors.boldGreen(text) : Colors.boldRed(text);
        print(colored + "  " + Colors.gray(time));
    }

    @Override
    public void ok(String info) {
        print(Colors.gray("[ok] " + info));
    }

    @Override
    public void error(String reason) {
        print(Colors.red("[error] " + reason));
    }

    @Override
    public void result(String tag, List<String> rows) {
        ResultRenderer.render(tag, rows, this::print);
    }

    /** All console output goes through here; synchronized so threads never interleave. */
    private synchronized void print(String text) {
        System.out.println(text);
    }
}
