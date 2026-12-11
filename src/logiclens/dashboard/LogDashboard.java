package logiclens.dashboard;

import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import logiclens.common.LogEntry;
import logiclens.common.Protocol;
import logiclens.viewer.ViewerConnection;

/**
 * LogicLens graphical dashboard: a window version of the console viewer, with agent
 * status cards, a colored live log table, charts, an alert banner, desktop
 * notifications and alert sounds.
 *
 * <p>Usage: {@code java logiclens.dashboard.LogDashboard [serverHost] [port] [viewerName]}
 * (defaults: localhost 5050 dashboard)</p>
 *
 * <h2>Threading - the important rule of Swing</h2>
 * <p>Swing components may only be touched by the <b>Event Dispatch Thread</b> (EDT).
 * Data arrives on the network thread of {@link ViewerConnection}. So:</p>
 * <ul>
 *   <li>log lines are put into a thread-safe {@link ConcurrentLinkedQueue}; a Swing
 *       {@link Timer} (which runs on the EDT) drains it every 250 ms and adds the whole
 *       batch to the table at once - efficient even when hundreds of buffered lines
 *       arrive after a server restart;</li>
 *   <li>everything else (alerts, agent list, results) is handed over with
 *       {@link SwingUtilities#invokeLater(Runnable)}.</li>
 * </ul>
 */
public final class LogDashboard implements ViewerConnection.Listener {

    /** How often new log lines are moved from the network queue into the table. */
    static final int DRAIN_INTERVAL_MS = 250;
    /** How often the agent cards are refreshed from the server. */
    static final int AGENTS_REFRESH_MS = 2_000;

    private final ViewerConnection connection;
    private final Queue<LogEntry> incoming = new ConcurrentLinkedQueue<>();
    private DashboardPanel panel;      // EDT only
    private DesktopNotifier notifier;  // EDT only
    private JFrame frame;

    /**
     * @param host server host
     * @param port server port
     * @param name viewer name shown on the server
     */
    public LogDashboard(String host, int port, String name) {
        this.connection = new ViewerConnection(host, port, name, this);
        // Remembered and (re)sent automatically on every (re)connect: we want every line,
        // all filtering is done locally so the charts always see everything.
        connection.subscribe(Protocol.ALL);
    }

    /**
     * Program entry point.
     *
     * @param args {@code [serverHost] [port] [viewerName]}
     */
    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = Protocol.DEFAULT_PORT;
        if (args.length > 1) {
            try {
                port = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                System.err.println("Usage: java logiclens.dashboard.LogDashboard [serverHost] [port] [viewerName]");
                System.exit(2);
            }
        }
        String name = args.length > 2 ? args[2] : "dashboard";
        new LogDashboard(host, port, name).start();
    }

    /** Builds the window on the EDT and starts the network connection. */
    public void start() {
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            notifier = new DesktopNotifier();
            panel = new DashboardPanel(new DashboardPanel.Actions() {
                @Override
                public void search(String keyword) {
                    if (!connection.sendResultCommand("SEARCH " + keyword, Protocol.encode(Protocol.SEARCH, keyword, "50"))) {
                        panel.showStatus("Not connected - search not sent");
                    }
                }

                @Override
                public void showStats() {
                    if (!connection.sendResultCommand(Protocol.STATS, Protocol.encode(Protocol.STATS))) {
                        panel.showStatus("Not connected - statistics not requested");
                    }
                }

                @Override
                public void setNotifications(boolean on) {
                    notifier.setEnabled(on);
                }
            });
            if (!notifier.isAvailable()) {
                panel.showStatus("Desktop notifications are not supported on this system - alerts are shown in the window only");
            }

            frame = new JFrame("LogicLens Dashboard - " + connection.address());
            frame.setContentPane(panel);
            frame.setSize(new Dimension(1320, 820));
            frame.setMinimumSize(new Dimension(1000, 640));
            frame.setLocationRelativeTo(null);
            frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    connection.quit();
                    notifier.dispose();
                    frame.dispose();
                    System.exit(0);
                }
            });
            frame.setVisible(true);

            new Timer(DRAIN_INTERVAL_MS, e -> drainIncoming()).start();
            new Timer(1_000, e -> panel.tick()).start();
            new Timer(AGENTS_REFRESH_MS, e -> requestAgents()).start();
            connection.start();
        });
    }

    /** EDT: move queued lines into the table as one batch. */
    private void drainIncoming() {
        List<LogEntry> batch = new ArrayList<>();
        LogEntry e;
        while ((e = incoming.poll()) != null) {
            batch.add(e);
        }
        panel.onLogs(batch);
    }

    private void requestAgents() {
        if (connection.isConnected()) {
            connection.sendResultCommand(Protocol.AGENTS, Protocol.encode(Protocol.AGENTS));
        }
    }

    // --------------------------------------- network thread -> EDT hand-over

    @Override
    public void connected(String welcome, boolean reconnect) {
        SwingUtilities.invokeLater(() -> {
            panel.setConnection(true, "Connected to " + connection.address());
            panel.showStatus(reconnect ? "Reconnected to the server" : welcome);
            requestAgents();
        });
    }

    @Override
    public void connectionLost() {
        SwingUtilities.invokeLater(() -> {
            panel.setConnection(false, "Server unreachable - reconnecting...");
            panel.showStatus("Connection to the server lost - retrying every 3 s");
        });
    }

    @Override
    public void connectFailed(String reason, boolean everConnected) {
        SwingUtilities.invokeLater(() -> panel.setConnection(false,
                (everConnected ? "Server unreachable" : "Waiting for server " + connection.address()) + " - retrying..."));
    }

    @Override
    public void log(LogEntry entry) {
        incoming.add(entry); // thread-safe queue; drained on the EDT every 250 ms
    }

    @Override
    public void alert(String severity, String agent, String message, String time) {
        SwingUtilities.invokeLater(() -> {
            panel.onAlert(severity, agent, message, time);
            notifier.notify(severity, agent, message);
            requestAgents(); // an alert often means an agent's status changed
        });
    }

    @Override
    public void error(String reason) {
        SwingUtilities.invokeLater(() -> panel.showStatus("Server error: " + reason));
    }

    @Override
    public void result(String tag, List<String> rows) {
        SwingUtilities.invokeLater(() -> {
            if (Protocol.AGENTS.equals(tag)) {
                panel.onAgents(rows);
            } else if (Protocol.STATS.equals(tag)) {
                ResultDialogs.show(panel, "LogicLens statistics", ResultDialogs.statsView(rows));
            } else if (tag.startsWith("SEARCH ")) {
                String keyword = tag.substring(7);
                ResultDialogs.show(panel, "Search: " + keyword, ResultDialogs.searchView(keyword, rows));
            }
        });
    }
}
