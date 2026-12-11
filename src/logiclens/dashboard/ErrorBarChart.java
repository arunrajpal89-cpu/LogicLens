package logiclens.dashboard;

import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.swing.JComponent;

/**
 * Bar chart of ERROR lines per agent in the last 60 seconds, with a dashed line at
 * the server's alert threshold. When a bar crosses the line, the server raises the
 * ERROR_RATE alert - so the audience can literally see why an alert fires.
 */
final class ErrorBarChart extends JComponent {

    private static final long serialVersionUID = 1L;

    /** Must match {@code AlertRule.ERROR_RATE_THRESHOLD} on the server (alert when count &gt; 5). */
    static final int THRESHOLD = 5;

    private transient Map<String, Integer> counts = new LinkedHashMap<>();

    ErrorBarChart() {
        setPreferredSize(new Dimension(360, 170));
    }

    /** @param errorsPerAgent agent name -&gt; ERROR count in the last 60 s */
    void setCounts(Map<String, Integer> errorsPerAgent) {
        counts = new LinkedHashMap<>(errorsPerAgent);
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();
        g.setColor(Theme.PANEL);
        g.fillRect(0, 0, w, h);

        g.setFont(Theme.BODY_BOLD);
        g.setColor(Theme.TEXT);
        g.drawString("Errors per agent (last 60 s)", 10, 16);

        int left = 30;
        int right = w - 10;
        int top = 30;
        int bottom = h - 24;
        int max = THRESHOLD + 3;
        for (int c : counts.values()) {
            max = Math.max(max, c + 1);
        }

        g.setFont(Theme.SMALL);
        g.setColor(Theme.BORDER);
        g.drawLine(left, bottom, right, bottom);

        if (counts.isEmpty()) {
            g.setColor(Theme.MUTED);
            g.drawString("No agents yet", left + 10, (top + bottom) / 2);
        } else {
            int n = counts.size();
            int slot = (right - left) / n;
            int barW = Math.min(70, slot - 20);
            int i = 0;
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                int x = left + i * slot + (slot - barW) / 2;
                int value = e.getValue();
                int barH = (bottom - top) * value / max;
                g.setColor(value > THRESHOLD ? Theme.ERROR : Theme.WARN);
                g.fillRoundRect(x, bottom - barH, barW, barH, 6, 6);
                g.setColor(Theme.TEXT);
                String v = String.valueOf(value);
                g.drawString(v, x + (barW - g.getFontMetrics().stringWidth(v)) / 2, bottom - barH - 4);
                g.setColor(Theme.MUTED);
                String name = e.getKey();
                while (name.length() > 3 && g.getFontMetrics().stringWidth(name) > slot - 4) {
                    name = name.substring(0, name.length() - 1);
                }
                g.drawString(name, left + i * slot + (slot - g.getFontMetrics().stringWidth(name)) / 2, h - 8);
                i++;
            }
        }

        // alert threshold line
        int ty = bottom - (bottom - top) * THRESHOLD / max;
        g.setColor(Theme.ERROR);
        g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {6f, 4f}, 0f));
        g.drawLine(left, ty, right, ty);
        String lbl = "alert threshold (more than " + THRESHOLD + ")";
        g.drawString(lbl, right - g.getFontMetrics().stringWidth(lbl), ty - 4);
        g.dispose();
    }
}
