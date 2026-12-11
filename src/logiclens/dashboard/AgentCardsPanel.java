package logiclens.dashboard;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JPanel;

import logiclens.common.Protocol;

/**
 * A row of "agent cards": one card per connected application with a green (ONLINE)
 * or red (OFFLINE) status light, its log file, line count and when it was last heard from.
 * Fed with the rows of the server's {@code AGENTS} reply.
 */
final class AgentCardsPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final transient List<String> agentNames = new ArrayList<>();

    AgentCardsPanel() {
        super(new FlowLayout(FlowLayout.LEFT, 10, 6));
        setBackground(Theme.BG);
        showWaiting();
    }

    private void showWaiting() {
        add(Theme.label("Waiting for agents to connect...", Theme.BODY, Theme.MUTED));
    }

    /**
     * Rebuilds the cards from AGENTS rows (name, file, status, connected, lastSeen, lines).
     *
     * @param rows tab-separated rows
     */
    void update(List<String> rows) {
        removeAll();
        agentNames.clear();
        for (String row : rows) {
            String[] c = row.split(Protocol.COLUMN_SEPARATOR, -1);
            if (c.length < 6) {
                continue;
            }
            agentNames.add(c[0]);
            add(new AgentCard(c[0], c[1], "ONLINE".equals(c[2]), "yes".equals(c[3]), c[4], c[5]));
        }
        if (agentNames.isEmpty()) {
            showWaiting();
        }
        revalidate();
        repaint();
    }

    /** @return names of the agents currently shown */
    List<String> agentNames() {
        return new ArrayList<>(agentNames);
    }

    /** One custom-painted card. */
    private static final class AgentCard extends JComponent {
        private static final long serialVersionUID = 1L;

        private final String name;
        private final String file;
        private final boolean online;
        private final boolean connected;
        private final String lastSeen;
        private final String lines;

        AgentCard(String name, String file, boolean online, boolean connected, String lastSeen, String lines) {
            this.name = name;
            this.file = file;
            this.online = online;
            this.connected = connected;
            this.lastSeen = lastSeen;
            this.lines = lines;
            setPreferredSize(new Dimension(230, 82));
            setToolTipText(name + " watching " + file + " - " + (online ? "ONLINE" : "OFFLINE"));
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            Color status = online ? Theme.OK : Theme.ERROR;
            g.setColor(online ? Theme.PANEL : new Color(0x3A, 0x1A, 0x1F));
            g.fillRoundRect(0, 0, w - 1, h - 1, 14, 14);
            g.setColor(status);
            g.setStroke(new BasicStroke(2f));
            g.drawRoundRect(1, 1, w - 3, h - 3, 14, 14);

            // status light
            g.fillOval(14, 15, 14, 14);
            g.setColor(new Color(status.getRed(), status.getGreen(), status.getBlue(), 70));
            g.fillOval(10, 11, 22, 22);

            g.setFont(Theme.BODY_BOLD.deriveFont(15f));
            g.setColor(Theme.TEXT);
            g.drawString(fit(g, name, w - 120), 38, 28);

            g.setFont(Theme.BODY_BOLD);
            g.setColor(status);
            String st = online ? "ONLINE" : "OFFLINE";
            g.drawString(st, w - 14 - g.getFontMetrics().stringWidth(st), 28);

            g.setFont(Theme.SMALL);
            g.setColor(Theme.MUTED);
            String conn = connected ? "connected" : "disconnected";
            int connW = g.getFontMetrics().stringWidth(conn);
            g.drawString(fit(g, "file: " + file, w - 40 - connW), 14, 50);
            g.setColor(connected ? Theme.OK : Theme.ERROR);
            g.drawString(conn, w - 14 - connW, 50);
            g.setColor(Theme.MUTED);
            String seen = lastSeen.contains("(") ? lastSeen.substring(lastSeen.indexOf('(') + 1).replace(")", "") : lastSeen;
            String l = lines + " lines";
            int lW = g.getFontMetrics().stringWidth(l);
            g.drawString(fit(g, "last seen " + seen, w - 40 - lW), 14, 68);
            g.setColor(Theme.TEXT);
            g.drawString(l, w - 14 - lW, 68);
            g.dispose();
        }

        private static String fit(Graphics2D g, String s, int maxWidth) {
            if (g.getFontMetrics().stringWidth(s) <= maxWidth) {
                return s;
            }
            String t = s;
            while (t.length() > 1 && g.getFontMetrics().stringWidth(t + "...") > maxWidth) {
                t = t.substring(0, t.length() - 1);
            }
            return t + "...";
        }
    }
}
