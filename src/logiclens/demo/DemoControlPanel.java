package logiclens.demo;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;

import logiclens.dashboard.Theme;

/**
 * One window that runs the whole demo: start/stop buttons, an error-rate slider per
 * application, one-click failure scenarios and a tab with the console output of every
 * process. Replaces opening eight terminals by hand.
 *
 * <p>Usage: {@code java -cp out logiclens.demo.DemoControlPanel [port] [--autostart]}</p>
 *
 * <p>{@code --autostart} presses "Start demo" automatically when the window opens.</p>
 *
 * <p><b>Threading:</b> the controller's background threads never touch Swing. They put
 * output lines into a queue that a Swing {@link Timer} empties every 200 ms on the
 * event thread.</p>
 */
public final class DemoControlPanel extends JPanel implements DemoController.Listener {

    private static final long serialVersionUID = 1L;
    private static final int MAX_CHARS_PER_TAB = 200_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final transient DemoController controller;
    private final transient ConcurrentLinkedQueue<String[]> pending = new ConcurrentLinkedQueue<>();
    private final transient Map<String, JTextArea> outputs = new LinkedHashMap<>();
    private final transient Map<String, JLabel> statusLabels = new LinkedHashMap<>();
    private final transient Map<String, JSlider> sliders = new LinkedHashMap<>();
    private final transient Map<String, JLabel> sliderValues = new LinkedHashMap<>();
    private final JTextArea events = textArea();
    private final JLabel statusBar = Theme.label(" Press \"Start demo\" to begin.", Theme.BODY, Theme.MUTED);
    private final JTabbedPane tabs = new JTabbedPane();
    private transient boolean syncingSliders;
    private volatile boolean statusDirty = true;

    /**
     * @param root project root directory
     * @param port server port
     */
    DemoControlPanel(File root, int port) {
        super(new BorderLayout(10, 10));
        controller = new DemoController(root, port, this);
        setBackground(Theme.BG);
        setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(Theme.label("LogicLens Demo Control Panel", Theme.TITLE, Theme.TEXT), BorderLayout.NORTH);
        header.add(Theme.label("Runs the server, three simulated applications with their agents, and the dashboard"
                + " - each as a separate program talking over TCP port " + port + ".", Theme.BODY, Theme.MUTED),
                BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        JPanel left = new WidthTrackingPanel();
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setBackground(Theme.BG);
        left.add(Theme.section("1. Start / stop", startStopPanel()));
        left.add(Box.createVerticalStrut(8));
        left.add(Theme.section("2. What is running", statusPanel()));
        left.add(Box.createVerticalStrut(8));
        left.add(Theme.section("3. Applications - how many errors they write", appsPanel()));
        left.add(Box.createVerticalStrut(8));
        left.add(Theme.section("4. Scenarios - one click, then watch the dashboard", scenariosPanel()));
        left.add(Box.createVerticalGlue());
        JScrollPane leftScroll = new JScrollPane(left, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        leftScroll.setBorder(null);
        leftScroll.getViewport().setBackground(Theme.BG);
        leftScroll.setPreferredSize(new Dimension(540, 600));
        leftScroll.getVerticalScrollBar().setUnitIncrement(16);
        add(leftScroll, BorderLayout.WEST);

        tabs.setFont(Theme.BODY);
        tabs.addTab("Events", scroll(events));
        for (String key : controller.keys()) {
            JTextArea area = textArea();
            outputs.put(key, area);
            tabs.addTab(controller.process(key).name(), scroll(area));
        }
        add(Theme.section("Program output (what each terminal would have shown)", tabs), BorderLayout.CENTER);

        statusBar.setBorder(BorderFactory.createEmptyBorder(2, 2, 0, 2));
        add(statusBar, BorderLayout.SOUTH);

        Timer timer = new Timer(200, e -> drain());
        timer.start();
        drain();
    }

    // ------------------------------------------------------------------ building

    private JComponent startStopPanel() {
        JPanel p = row();
        p.add(button("Start demo", Theme.OK, () -> controller.startAll(true)));
        p.add(button("Stop all", Theme.ERROR, controller::stopAll));
        p.add(button("Open dashboard", Theme.ACCENT, controller::startDashboard));
        return p;
    }

    private JComponent statusPanel() {
        JPanel p = new JPanel(new GridLayout(0, 2, 12, 4));
        p.setBackground(Theme.PANEL);
        for (String key : controller.keys()) {
            JLabel l = Theme.label("", Theme.BODY, Theme.MUTED);
            statusLabels.put(key, l);
            p.add(l);
        }
        return p;
    }

    private JComponent appsPanel() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(Theme.PANEL);
        for (DemoController.App a : DemoController.APPS) {
            JPanel top = new JPanel(new BorderLayout());
            top.setOpaque(false);
            top.add(Theme.label(a.description() + "  (" + a.agent() + ")", Theme.BODY_BOLD, Theme.TEXT), BorderLayout.WEST);
            JLabel value = Theme.label("", Theme.BODY_BOLD, Theme.MUTED);
            sliderValues.put(a.agent(), value);
            top.add(value, BorderLayout.EAST);

            JSlider s = new JSlider(0, 100, DemoController.NORMAL_ERROR_RATE);
            s.setOpaque(false);
            s.setToolTipText("Share of ERROR lines this application writes. About 5% or more (at 2 lines/s) is over 5 errors a minute: the server raises an alert.");
            s.addChangeListener(e -> {
                showSliderValue(a.agent(), s.getValue());
                if (!s.getValueIsAdjusting() && !syncingSliders) {
                    controller.setErrorRate(a.agent(), s.getValue());
                }
            });
            sliders.put(a.agent(), s);
            showSliderValue(a.agent(), s.getValue());

            JPanel buttons = row();
            buttons.setOpaque(false);
            buttons.add(smallButton("Crash agent", () -> controller.crashAgent(a.agent())));
            buttons.add(smallButton("Restart agent", () -> controller.restartAgent(a.agent())));

            JPanel block = new JPanel(new BorderLayout(0, 2));
            block.setOpaque(false);
            block.setBorder(BorderFactory.createEmptyBorder(2, 0, 6, 0));
            block.add(top, BorderLayout.NORTH);
            block.add(s, BorderLayout.CENTER);
            block.add(buttons, BorderLayout.EAST);
            block.setAlignmentX(Component.LEFT_ALIGNMENT);
            p.add(block);
        }
        return p;
    }

    private JComponent scenariosPanel() {
        JPanel p = new JPanel(new GridLayout(0, 1, 0, 6));
        p.setBackground(Theme.PANEL);
        p.add(scenario("Database failure", Theme.ERROR, controller::databaseFailure,
                "db-server starts writing " + DemoController.FAILURE_ERROR_RATE
                        + "% errors. Within seconds: HIGH alert, red bar crosses the line."));
        p.add(scenario("Out of memory", Theme.ERROR, controller::outOfMemory,
                "web-server-1 writes an OutOfMemoryError line. Instant CRITICAL alert."));
        p.add(scenario("Crash payment agent", Theme.WARN, () -> controller.crashAgent("payment-app"),
                "The payment agent dies without a goodbye. ~15 s later: CRITICAL \"offline\" alert."));
        p.add(scenario("Restart payment agent", Theme.OK, () -> controller.restartAgent("payment-app"),
                "It reconnects. INFO \"back online\" alert, its card turns green."));
        p.add(scenario("Restart central server", Theme.WARN, controller::restartServer,
                "Server goes down for " + DemoController.SERVER_DOWN_SECONDS
                        + " s. Agents keep lines in memory and send them after - nothing lost."));
        p.add(scenario("Back to normal", Theme.ACCENT, controller::fixEverything,
                "Every application goes back to " + DemoController.NORMAL_ERROR_RATE + "% errors."));
        return p;
    }

    private JComponent scenario(String title, Color color, Runnable action, String explanation) {
        JPanel p = new JPanel(new BorderLayout(10, 0));
        p.setOpaque(false);
        JButton b = button(title, color, action);
        b.setPreferredSize(new Dimension(195, 30));
        p.add(b, BorderLayout.WEST);
        JLabel l = new JLabel("<html><div style='width:225px'>" + explanation + "</div></html>");
        l.setFont(Theme.SMALL);
        l.setForeground(Theme.MUTED);
        p.add(l, BorderLayout.CENTER);
        return p;
    }

    /** Panel that always takes the scroll pane's width, so long text wraps instead of being cut off. */
    private static final class WidthTrackingPanel extends JPanel implements javax.swing.Scrollable {
        private static final long serialVersionUID = 1L;

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(java.awt.Rectangle r, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(java.awt.Rectangle r, int orientation, int direction) {
            return r.height - 16;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    private static JPanel row() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        p.setBackground(Theme.PANEL);
        return p;
    }

    private static JButton button(String text, Color color, Runnable action) {
        JButton b = new JButton(text);
        b.setFont(Theme.BODY_BOLD);
        b.setForeground(color);
        b.setFocusPainted(false);
        b.addActionListener(e -> action.run());
        return b;
    }

    private static JButton smallButton(String text, Runnable action) {
        JButton b = button(text, Theme.TEXT, action);
        b.setFont(Theme.SMALL);
        return b;
    }

    private static JTextArea textArea() {
        JTextArea a = new JTextArea();
        a.setEditable(false);
        a.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        a.setBackground(Theme.PANEL);
        a.setForeground(Theme.TEXT);
        a.setCaretColor(Theme.TEXT);
        a.setLineWrap(false);
        return a;
    }

    private static JScrollPane scroll(JTextArea a) {
        JScrollPane s = new JScrollPane(a);
        s.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        return s;
    }

    private void showSliderValue(String agent, int value) {
        JLabel l = sliderValues.get(agent);
        l.setText(value + "% errors");
        l.setForeground(value >= 5 ? Theme.ERROR : value >= 3 ? Theme.WARN : Theme.OK);
    }

    // --------------------------------------------------- listener (any thread)

    @Override
    public void output(String key, String line) {
        pending.add(new String[] {key, line});
    }

    @Override
    public void event(String text) {
        pending.add(new String[] {null, text});
    }

    @Override
    public void statusChanged() {
        statusDirty = true;
    }

    // ---------------------------------------------------------- event thread

    /** Moves queued output into the text areas and refreshes the status labels. */
    void drain() {
        Map<JTextArea, StringBuilder> appends = new LinkedHashMap<>();
        String lastEvent = null;
        String[] item;
        while ((item = pending.poll()) != null) {
            JTextArea target;
            String text;
            if (item[0] == null) {
                target = events;
                text = LocalTime.now().format(TIME) + "  " + item[1];
                lastEvent = item[1];
            } else {
                target = outputs.get(item[0]);
                text = item[1];
            }
            appends.computeIfAbsent(target, k -> new StringBuilder()).append(text).append('\n');
        }
        for (Map.Entry<JTextArea, StringBuilder> e : appends.entrySet()) {
            append(e.getKey(), e.getValue().toString());
        }
        if (lastEvent != null) {
            statusBar.setText(" " + lastEvent);
        }
        refreshStatus();
    }

    private static void append(JTextArea area, String text) {
        area.append(text);
        int len = area.getDocument().getLength();
        if (len > MAX_CHARS_PER_TAB) {
            area.replaceRange("", 0, len - MAX_CHARS_PER_TAB / 2);
        }
        area.setCaretPosition(area.getDocument().getLength());
    }

    private void refreshStatus() {
        if (!statusDirty) {
            return;
        }
        statusDirty = false;
        for (Map.Entry<String, JLabel> e : statusLabels.entrySet()) {
            boolean on = controller.isRunning(e.getKey());
            JLabel l = e.getValue();
            l.setText("● " + controller.process(e.getKey()).name() + (on ? " - running" : " - stopped"));
            l.setForeground(on ? Theme.OK : Theme.MUTED);
        }
        syncingSliders = true;
        for (Map.Entry<String, JSlider> e : sliders.entrySet()) {
            JSlider s = e.getValue();
            if (!s.getValueIsAdjusting()) {
                s.setValue(controller.errorRate(e.getKey()));
            }
        }
        syncingSliders = false;
    }

    /** @return the controller (for tests) */
    DemoController controller() {
        return controller;
    }

    /** @return names of all output tabs (for tests) */
    List<String> tabTitles() {
        List<String> t = new ArrayList<>();
        for (int i = 0; i < tabs.getTabCount(); i++) {
            t.add(tabs.getTitleAt(i));
        }
        return t;
    }

    // ------------------------------------------------------------------- main

    /**
     * Program entry point.
     *
     * @param args optional port (default 5050)
     */
    public static void main(String[] args) {
        int port = 5050;
        boolean autoStart = false;
        for (String a : args) {
            if (a.equals("--autostart")) {
                autoStart = true;
                continue;
            }
            try {
                port = Integer.parseInt(a);
            } catch (NumberFormatException e) {
                System.err.println("Usage: java -cp out logiclens.demo.DemoControlPanel [port] [--autostart]");
                System.exit(2);
            }
        }
        final boolean start = autoStart;
        final int p = port;
        File root = new File(System.getProperty("user.dir"));
        SwingUtilities.invokeLater(() -> {
            Theme.install();
            DemoControlPanel panel = new DemoControlPanel(root, p);
            JFrame f = new JFrame("LogicLens - Demo Control Panel");
            f.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            f.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent e) {
                    f.setTitle("LogicLens - stopping all demo processes...");
                    panel.controller.stopAll();
                    new Thread(() -> {
                        try {
                            panel.controller.awaitIdle(30_000);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                        System.exit(0); // shutdown hook kills anything still running
                    }, "exit").start();
                }
            });
            f.setContentPane(panel);
            f.setSize(1280, 820);
            f.setMinimumSize(new Dimension(1000, 640));
            f.setLocationRelativeTo(null);
            f.setVisible(true);
            if (start) {
                panel.controller.startAll(true);
            } else {
                panel.event("Ready. Press \"Start demo\" - the dashboard window opens by itself.");
            }
        });
    }
}
