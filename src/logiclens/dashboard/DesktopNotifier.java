package logiclens.dashboard;

import java.awt.AWTException;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;

/**
 * Operating-system notifications for alerts, using the standard {@link SystemTray}
 * API: on Windows they appear as toast notifications in the bottom-right corner, on
 * Linux desktops as notification bubbles. HIGH/CRITICAL alerts also play a beep.
 *
 * <p>If the platform has no system tray (e.g. some Linux window managers, or a
 * headless machine) notifications are simply skipped - the dashboard still shows the
 * alert banner and list.</p>
 */
final class DesktopNotifier {

    private TrayIcon trayIcon;
    private volatile boolean enabled = true;

    DesktopNotifier() {
        if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) {
            return;
        }
        try {
            trayIcon = new TrayIcon(createIcon(), "LogicLens Dashboard");
            trayIcon.setImageAutoSize(true);
            SystemTray.getSystemTray().add(trayIcon);
        } catch (AWTException | SecurityException e) {
            trayIcon = null;
        }
    }

    /** @return true if desktop notifications can be shown on this machine */
    boolean isAvailable() {
        return trayIcon != null;
    }

    /** @param on turn notifications (and sound) on or off */
    void setEnabled(boolean on) {
        enabled = on;
    }

    /**
     * Shows a desktop notification (and beeps for HIGH/CRITICAL).
     *
     * @param severity INFO / HIGH / CRITICAL
     * @param agent    agent name
     * @param message  alert text
     */
    void notify(String severity, String agent, String message) {
        if (!enabled) {
            return;
        }
        boolean serious = !"INFO".equals(severity);
        if (serious) {
            Toolkit.getDefaultToolkit().beep();
        }
        if (trayIcon != null) {
            trayIcon.displayMessage("LogicLens ALERT [" + severity + "] - " + agent, message,
                    serious ? TrayIcon.MessageType.ERROR : TrayIcon.MessageType.INFO);
        }
    }

    /** Removes the tray icon (call on exit). */
    void dispose() {
        if (trayIcon != null) {
            SystemTray.getSystemTray().remove(trayIcon);
            trayIcon = null;
        }
    }

    /** Draws a small round "L" logo at runtime, so no image file is needed. */
    private static BufferedImage createIcon() {
        BufferedImage img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x4D, 0xA3, 0xFF));
        g.fillOval(0, 0, 32, 32);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
        g.drawString("L", 10, 24);
        g.dispose();
        return img;
    }
}
