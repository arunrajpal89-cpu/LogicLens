package logiclens.dashboard;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;

import javax.swing.JComponent;

/**
 * Line chart of "log lines received per second" over the last {@value #SECONDS} seconds.
 * One sample is added per second by a Swing timer.
 */
final class ThroughputChart extends JComponent {

    private static final long serialVersionUID = 1L;

    /** Width of the time window in seconds. */
    static final int SECONDS = 60;

    private final int[] samples = new int[SECONDS]; // ring buffer
    private int next;
    private int count;

    ThroughputChart() {
        setPreferredSize(new Dimension(360, 150));
    }

    /** @param linesThisSecond lines received during the last second */
    void addSample(int linesThisSecond) {
        samples[next] = linesThisSecond;
        next = (next + 1) % SECONDS;
        count = Math.min(SECONDS, count + 1);
        repaint();
    }

    private int sample(int i) { // i = 0 oldest .. count-1 newest
        return samples[Math.floorMod(next - count + i, SECONDS)];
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

        int left = 34;
        int right = w - 10;
        int top = 26;
        int bottom = h - 20;
        int max = 5;
        for (int i = 0; i < count; i++) {
            max = Math.max(max, sample(i));
        }
        max = ((max + 4) / 5) * 5; // round up to a multiple of 5

        // grid + y labels
        g.setFont(Theme.SMALL);
        for (int step = 0; step <= 4; step++) {
            int y = bottom - (bottom - top) * step / 4;
            g.setColor(Theme.BORDER);
            g.drawLine(left, y, right, y);
            g.setColor(Theme.MUTED);
            String lbl = String.valueOf(max * step / 4);
            g.drawString(lbl, left - 6 - g.getFontMetrics().stringWidth(lbl), y + 4);
        }
        g.drawString("60 s ago", left, h - 5);
        g.drawString("now", right - g.getFontMetrics().stringWidth("now"), h - 5);

        int current = count == 0 ? 0 : sample(count - 1);
        g.setFont(Theme.BODY_BOLD);
        g.setColor(Theme.TEXT);
        g.drawString("Lines per second", left, 16);
        g.setColor(Theme.ACCENT);
        String now = current + " /s";
        g.drawString(now, right - g.getFontMetrics().stringWidth(now), 16);

        if (count > 1) {
            Polygon area = new Polygon();
            int[] xs = new int[count];
            int[] ys = new int[count];
            for (int i = 0; i < count; i++) {
                // newest sample at the right edge
                xs[i] = right - (right - left) * (count - 1 - i) / (SECONDS - 1);
                ys[i] = bottom - (bottom - top) * sample(i) / max;
                area.addPoint(xs[i], ys[i]);
            }
            area.addPoint(xs[count - 1], bottom);
            area.addPoint(xs[0], bottom);
            g.setColor(new Color(Theme.ACCENT.getRed(), Theme.ACCENT.getGreen(), Theme.ACCENT.getBlue(), 60));
            g.fillPolygon(area);
            g.setColor(Theme.ACCENT);
            g.setStroke(new BasicStroke(2f));
            g.drawPolyline(xs, ys, count);
        }
        g.dispose();
    }
}
