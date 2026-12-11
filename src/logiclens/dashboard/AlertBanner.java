package logiclens.dashboard;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.Timer;

/**
 * Wide strip under the header. Normally calm ("All systems normal"); when an alert
 * arrives it turns red (or green for good news), flashes a few times, and returns to
 * normal after {@value #SHOW_MS} ms.
 */
final class AlertBanner extends JPanel {

    private static final long serialVersionUID = 1L;

    /** How long an alert stays on the banner. */
    static final int SHOW_MS = 12_000;

    private static final Color CALM = new Color(0x16, 0x2B, 0x22);

    private final JLabel text = new JLabel();
    private final Timer resetTimer;
    private Timer flashTimer;

    AlertBanner() {
        super(new BorderLayout());
        text.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
        text.setBorder(BorderFactory.createEmptyBorder(9, 14, 9, 14));
        add(text, BorderLayout.CENTER);
        resetTimer = new Timer(SHOW_MS, e -> showCalm());
        resetTimer.setRepeats(false);
        showCalm();
    }

    private void showCalm() {
        stopFlash();
        setBackground(CALM);
        text.setForeground(Theme.OK);
        text.setText("✔  All systems normal - no active alerts");
    }

    /**
     * Shows an alert.
     *
     * @param severity INFO / HIGH / CRITICAL
     * @param agent    agent name
     * @param message  alert text
     */
    void showAlert(String severity, String agent, String message) {
        boolean good = "INFO".equals(severity);
        Color base = good ? new Color(0x1F, 0x6B, 0x45) : new Color(0xB3, 0x26, 0x2E);
        Color bright = good ? new Color(0x2C, 0x8F, 0x5D) : new Color(0xE0, 0x3A, 0x44);
        text.setForeground(Color.WHITE);
        text.setText((good ? "✔  " : "⚠  ") + "ALERT [" + severity + "]  " + agent + ": " + message);
        setBackground(bright);
        stopFlash();
        int[] ticks = {0};
        flashTimer = new Timer(350, e -> {
            ticks[0]++;
            setBackground(ticks[0] % 2 == 0 ? bright : base);
            if (ticks[0] >= 7) {
                ((Timer) e.getSource()).stop();
            }
        });
        flashTimer.start();
        resetTimer.restart();
    }

    private void stopFlash() {
        if (flashTimer != null) {
            flashTimer.stop();
        }
    }
}
