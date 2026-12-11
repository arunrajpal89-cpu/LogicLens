package logiclens.dashboard;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JToggleButton;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;

/**
 * The whole dashboard screen (everything inside the window). Kept free of networking
 * so it can be shown with test data. <b>All methods must be called on the Swing event
 * thread.</b>
 *
 * <pre>
 *  +------------------------------------------------------------------+
 *  | LogicLens  Live log monitoring               (o) Connected       |
 *  | [ alert banner: "All systems normal" / red flashing alert ]      |
 *  | [web-server-1 ONLINE] [db-server ONLINE] [payment-app OFFLINE]   |
 *  +-------------------------------------------+----------------------+
 *  | Level [ALL] Agent [ALL] Pause Clear       | Lines per second     |
 *  | Time   Agent   Level  Message             |   (line chart)       |
 *  | ...live colored log table...              | Errors per agent     |
 *  |                                           |   (bar chart)        |
 *  |                                           | Alerts (list)        |
 *  +-------------------------------------------+----------------------+
 * </pre>
 */
final class DashboardPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /** Window for the errors-per-agent chart. */
    static final long ERROR_WINDOW_MS = 60_000;

    /** Buttons that need the network are delegated to the owner. */
    interface Actions {
        /** @param keyword text to search in the server's stored logs */
        void search(String keyword);

        /** Asks the server for statistics. */
        void showStats();

        /** @param on desktop notifications on/off */
        void setNotifications(boolean on);
    }

    private static final String ALL_LEVELS = "All levels";
    private static final String ALL_AGENTS = "All agents";

    private final LogTableModel tableModel = new LogTableModel();
    private final JTable table = new JTable(tableModel);
    private final AgentCardsPanel cards = new AgentCardsPanel();
    private final AlertBanner banner = new AlertBanner();
    private final ThroughputChart throughput = new ThroughputChart();
    private final ErrorBarChart errorChart = new ErrorBarChart();
    private final AlertsPanel alerts = new AlertsPanel();
    private final JLabel connectionLabel = Theme.label("", Theme.BODY_BOLD, Theme.MUTED);
    private final JLabel statusBar = Theme.label(" ", Theme.SMALL, Theme.MUTED);
    private final JComboBox<String> levelBox = new JComboBox<>(new String[] {ALL_LEVELS, "INFO", "WARN", "ERROR"});
    private final JComboBox<String> agentBox = new JComboBox<>(new String[] {ALL_AGENTS});
    private final JToggleButton pauseButton = new JToggleButton("Pause");
    private final JTextField searchField = new JTextField(14);

    private final transient List<LogEntry> heldWhilePaused = new ArrayList<>();
    private final transient Map<String, Deque<Long>> errorTimes = new HashMap<>();
    private final TreeSet<String> knownAgents = new TreeSet<>();
    private boolean updatingAgentBox;
    private int linesThisSecond;
    private long totalLines;

    /** @param actions handlers for buttons that need the network */
    DashboardPanel(Actions actions) {
        super(new BorderLayout());
        setBackground(Theme.BG);
        add(buildTop(), BorderLayout.NORTH);
        add(buildCenter(actions), BorderLayout.CENTER);
        statusBar.setBorder(BorderFactory.createEmptyBorder(4, 12, 4, 12));
        add(statusBar, BorderLayout.SOUTH);
        setConnection(false, "Connecting...");
    }

    // ------------------------------------------------------------------ layout

    private JPanel buildTop() {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Theme.BG);
        header.setBorder(BorderFactory.createEmptyBorder(10, 14, 8, 14));
        JPanel titles = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        titles.setOpaque(false);
        titles.add(Theme.label("LogicLens", Theme.TITLE, Theme.ACCENT));
        titles.add(Theme.label("   Live log monitoring dashboard", Theme.BODY, Theme.MUTED));
        header.add(titles, BorderLayout.WEST);
        header.add(connectionLabel, BorderLayout.EAST);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setBackground(Theme.BG);
        top.add(header);
        top.add(banner);
        JPanel cardRow = new JPanel(new BorderLayout());
        cardRow.setBackground(Theme.BG);
        cardRow.setBorder(BorderFactory.createEmptyBorder(6, 4, 4, 4));
        cardRow.add(cards, BorderLayout.CENTER);
        top.add(cardRow);
        return top;
    }

    private JSplitPane buildCenter(Actions actions) {
        // ---- left: toolbar + log table
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        toolbar.setOpaque(false);
        toolbar.add(Theme.label("Show:", Theme.BODY, Theme.MUTED));
        toolbar.add(levelBox);
        toolbar.add(agentBox);
        toolbar.add(pauseButton);
        JButton clear = new JButton("Clear");
        toolbar.add(clear);
        toolbar.add(Box.createHorizontalStrut(14));
        toolbar.add(searchField);
        JButton searchButton = new JButton("Search stored logs");
        toolbar.add(searchButton);
        JButton statsButton = new JButton("Statistics");
        toolbar.add(statsButton);
        JCheckBox notify = new JCheckBox("Desktop notifications", true);
        notify.setOpaque(false);
        notify.setForeground(Theme.TEXT);
        toolbar.add(notify);

        levelBox.setToolTipText("Show only one level in the table below");
        agentBox.setToolTipText("Show only one agent in the table below");
        searchField.setToolTipText("Type a word (e.g. timeout) and press Enter to search the server's stored logs");
        levelBox.addActionListener(e -> applyFilters());
        agentBox.addActionListener(e -> {
            if (!updatingAgentBox) {
                applyFilters();
            }
        });
        pauseButton.addActionListener(e -> {
            if (!pauseButton.isSelected()) {
                List<LogEntry> held = new ArrayList<>(heldWhilePaused);
                heldWhilePaused.clear();
                appendToTable(held);
            }
        });
        clear.addActionListener(e -> tableModel.clear());
        Runnable doSearch = () -> {
            String k = searchField.getText().trim();
            if (!k.isEmpty()) {
                actions.search(k);
            }
        };
        searchButton.addActionListener(e -> doSearch.run());
        searchField.addActionListener(e -> doSearch.run());
        statsButton.addActionListener(e -> actions.showStats());
        notify.addActionListener(e -> actions.setNotifications(notify.isSelected()));

        table.setDefaultRenderer(Object.class, new LogTableModel.Renderer());
        table.setRowHeight(22);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.setFillsViewportHeight(true);
        table.setBackground(Theme.PANEL);
        table.getColumnModel().getColumn(0).setPreferredWidth(70);
        table.getColumnModel().getColumn(0).setMaxWidth(90);
        table.getColumnModel().getColumn(1).setPreferredWidth(110);
        table.getColumnModel().getColumn(1).setMaxWidth(160);
        table.getColumnModel().getColumn(2).setPreferredWidth(60);
        table.getColumnModel().getColumn(2).setMaxWidth(70);
        table.getColumnModel().getColumn(3).setPreferredWidth(700);
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setColumnHeaderView(table.getTableHeader()); // explicit, so it also renders off-screen
        tableScroll.getViewport().setBackground(Theme.PANEL);
        tableScroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));

        JPanel logs = new JPanel(new BorderLayout(0, 6));
        logs.setBackground(Theme.PANEL);
        logs.setBorder(Theme.cardBorder());
        JPanel logsTop = new JPanel(new BorderLayout());
        logsTop.setOpaque(false);
        logsTop.add(Theme.label("Live logs", Theme.HEADING, Theme.TEXT), BorderLayout.NORTH);
        logsTop.add(toolbar, BorderLayout.CENTER);
        logs.add(logsTop, BorderLayout.NORTH);
        logs.add(tableScroll, BorderLayout.CENTER);

        // ---- right: charts + alerts
        JPanel right = new JPanel(new GridBagLayout());
        right.setBackground(Theme.BG);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.insets = new Insets(0, 0, 8, 0);
        c.gridy = 0;
        c.weighty = 0.3;
        right.add(wrap(throughput), c);
        c.gridy = 1;
        c.weighty = 0.35;
        right.add(wrap(errorChart), c);
        c.gridy = 2;
        c.weighty = 0.35;
        c.insets = new Insets(0, 0, 0, 0);
        right.add(Theme.section("Alerts", alerts), c);
        right.setPreferredSize(new Dimension(400, 600));
        right.setMinimumSize(new Dimension(320, 300));

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, logs, right);
        split.setResizeWeight(1.0);
        split.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        split.setBackground(Theme.BG);
        split.setDividerSize(8);
        return split;
    }

    private static JPanel wrap(javax.swing.JComponent chart) {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(Theme.PANEL);
        p.setBorder(Theme.cardBorder());
        p.add(chart, BorderLayout.CENTER);
        return p;
    }

    // ------------------------------------------------------------ data input

    /**
     * Adds newly received log lines (called with small batches, a few times per second).
     *
     * @param batch new entries
     */
    void onLogs(List<LogEntry> batch) {
        if (batch.isEmpty()) {
            return;
        }
        linesThisSecond += batch.size();
        totalLines += batch.size();
        long now = System.currentTimeMillis();
        for (LogEntry e : batch) {
            if (knownAgents.add(e.getAgent())) {
                refreshAgentBox();
            }
            if (e.getLevel() == LogLevel.ERROR) {
                errorTimes.computeIfAbsent(e.getAgent(), k -> new ArrayDeque<>()).addLast(now);
            }
        }
        if (pauseButton.isSelected()) {
            heldWhilePaused.addAll(batch);
            if (heldWhilePaused.size() > LogTableModel.MAX_ROWS) {
                heldWhilePaused.subList(0, heldWhilePaused.size() - LogTableModel.MAX_ROWS).clear();
            }
        } else {
            appendToTable(batch);
        }
        updateStatusBar();
    }

    private void appendToTable(List<LogEntry> entries) {
        tableModel.addAll(entries);
        int rows = tableModel.getRowCount();
        if (rows > 0) {
            table.scrollRectToVisible(table.getCellRect(rows - 1, 0, true)); // auto-scroll to newest
        }
    }

    /** Called once per second: updates both charts. */
    void tick() {
        throughput.addSample(linesThisSecond);
        linesThisSecond = 0;
        long now = System.currentTimeMillis();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String agent : knownAgents) {
            Deque<Long> times = errorTimes.get(agent);
            if (times != null) {
                while (!times.isEmpty() && now - times.peekFirst() > ERROR_WINDOW_MS) {
                    times.pollFirst();
                }
            }
            counts.put(agent, times == null ? 0 : times.size());
        }
        errorChart.setCounts(counts);
    }

    /**
     * @param severity INFO / HIGH / CRITICAL
     * @param agent    agent
     * @param message  alert text
     * @param time     time raised
     */
    void onAlert(String severity, String agent, String message, String time) {
        banner.showAlert(severity, agent, message);
        alerts.add(severity, agent, message, time);
        updateStatusBar();
    }

    /** @param rows AGENTS reply rows */
    void onAgents(List<String> rows) {
        cards.update(rows);
        if (knownAgents.addAll(cards.agentNames())) {
            refreshAgentBox();
        }
    }

    /**
     * @param connected whether a session is open
     * @param text      text shown next to the status light
     */
    void setConnection(boolean connected, String text) {
        connectionLabel.setText("● " + text);
        connectionLabel.setForeground(connected ? Theme.OK : Theme.ERROR);
    }

    /** @param text one-off message for the status bar */
    void showStatus(String text) {
        statusBar.setText(text);
    }

    private void updateStatusBar() {
        statusBar.setText("Lines received: " + totalLines + "    Alerts: " + alerts.count()
                + "    Showing: " + tableModel.getRowCount() + " line(s)"
                + (pauseButton.isSelected() ? "    [PAUSED - " + heldWhilePaused.size() + " new lines waiting]" : ""));
    }

    private void refreshAgentBox() {
        Object selected = agentBox.getSelectedItem();
        updatingAgentBox = true;
        agentBox.removeAllItems();
        agentBox.addItem(ALL_AGENTS);
        for (String a : knownAgents) {
            agentBox.addItem(a);
        }
        agentBox.setSelectedItem(selected == null ? ALL_AGENTS : selected);
        updatingAgentBox = false;
    }

    private void applyFilters() {
        String lvl = (String) levelBox.getSelectedItem();
        String agent = (String) agentBox.getSelectedItem();
        tableModel.setFilters(ALL_LEVELS.equals(lvl) ? null : LogLevel.parse(lvl),
                agent == null || ALL_AGENTS.equals(agent) ? null : agent);
        levelBox.setForeground(ALL_LEVELS.equals(lvl) ? Theme.TEXT : Theme.WARN);
        updateStatusBar();
        int rows = tableModel.getRowCount();
        if (rows > 0) {
            table.scrollRectToVisible(table.getCellRect(rows - 1, 0, true));
        }
    }

    /** @return number of alerts shown (for tests) */
    int alertCount() {
        return alerts.count();
    }

    /** @return number of table rows currently visible (for tests) */
    int visibleRows() {
        return tableModel.getRowCount();
    }

    /** @return the log table (for tests) */
    JTable table() {
        return table;
    }
}
