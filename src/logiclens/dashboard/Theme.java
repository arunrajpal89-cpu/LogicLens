package logiclens.dashboard;

import java.awt.Color;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.UIManager;
import javax.swing.border.Border;

import logiclens.common.LogLevel;

/**
 * Shared colors, fonts and small UI helpers for the dark "monitoring tool" look
 * used by the dashboard and the demo control panel.
 */
public final class Theme {

    /** Window background. */
    public static final Color BG = new Color(0x12, 0x16, 0x1F);
    /** Panel / card background. */
    public static final Color PANEL = new Color(0x1B, 0x21, 0x2C);
    /** Slightly lighter panel, used for alternating rows. */
    public static final Color PANEL_ALT = new Color(0x20, 0x27, 0x33);
    /** Borders and grid lines. */
    public static final Color BORDER = new Color(0x2E, 0x37, 0x46);
    /** Main text. */
    public static final Color TEXT = new Color(0xE6, 0xE9, 0xEF);
    /** Secondary text. */
    public static final Color MUTED = new Color(0x8A, 0x94, 0xA6);
    /** INFO lines. */
    public static final Color INFO = new Color(0xD0, 0xD6, 0xE0);
    /** WARN lines. */
    public static final Color WARN = new Color(0xF5, 0xB7, 0x3B);
    /** ERROR lines and HIGH/CRITICAL alerts. */
    public static final Color ERROR = new Color(0xFF, 0x5C, 0x5C);
    /** Healthy / ONLINE / INFO alerts. */
    public static final Color OK = new Color(0x3D, 0xD6, 0x8C);
    /** Accent (charts, selection). */
    public static final Color ACCENT = new Color(0x4D, 0xA3, 0xFF);
    /** Agent names. */
    public static final Color AGENT = new Color(0x5C, 0xC8, 0xFF);
    /** Background tint of ERROR rows. */
    public static final Color ERROR_ROW = new Color(0x3A, 0x1E, 0x24);

    /** Big title font. */
    public static final Font TITLE = new Font(Font.SANS_SERIF, Font.BOLD, 20);
    /** Section heading font. */
    public static final Font HEADING = new Font(Font.SANS_SERIF, Font.BOLD, 14);
    /** Normal text. */
    public static final Font BODY = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    /** Bold normal text. */
    public static final Font BODY_BOLD = new Font(Font.SANS_SERIF, Font.BOLD, 13);
    /** Small text. */
    public static final Font SMALL = new Font(Font.SANS_SERIF, Font.PLAIN, 11);
    /** Log lines. */
    public static final Font MONO = new Font(Font.MONOSPACED, Font.PLAIN, 13);

    private Theme() {
    }

    /**
     * Switches Swing to the Nimbus look-and-feel with a dark palette. Must be called
     * before any component is created. Falls back silently to the default look.
     */
    public static void install() {
        UIManager.put("control", PANEL);
        UIManager.put("info", PANEL);
        UIManager.put("nimbusBase", new Color(0x18, 0x24, 0x36));
        UIManager.put("nimbusBlueGrey", new Color(0x3A, 0x44, 0x55));
        UIManager.put("nimbusLightBackground", BG);
        UIManager.put("nimbusFocus", ACCENT);
        UIManager.put("nimbusSelectionBackground", new Color(0x2B, 0x5C, 0x99));
        UIManager.put("nimbusSelectedText", Color.WHITE);
        UIManager.put("nimbusDisabledText", MUTED);
        UIManager.put("text", TEXT);
        UIManager.put("nimbusOrange", WARN);
        UIManager.put("nimbusRed", ERROR);
        UIManager.put("nimbusGreen", OK);
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    return;
                }
            }
        } catch (ReflectiveOperationException | javax.swing.UnsupportedLookAndFeelException e) {
            // keep the default look-and-feel
        }
    }

    /**
     * @param level log level
     * @return text color for that level
     */
    public static Color forLevel(LogLevel level) {
        if (level == LogLevel.ERROR) {
            return ERROR;
        }
        return level == LogLevel.WARN ? WARN : INFO;
    }

    /**
     * @param severity INFO / HIGH / CRITICAL
     * @return color for that alert severity
     */
    public static Color forSeverity(String severity) {
        return "INFO".equals(severity) ? OK : ERROR;
    }

    /**
     * Wraps content in a dark card with a heading.
     *
     * @param title   heading text
     * @param content body
     * @return the card
     */
    public static JPanel section(String title, JComponent content) {
        JPanel p = new JPanel(new java.awt.BorderLayout(0, 6));
        p.setBackground(PANEL);
        p.setBorder(cardBorder());
        JLabel heading = label(title, HEADING, TEXT);
        p.add(heading, java.awt.BorderLayout.NORTH);
        p.add(content, java.awt.BorderLayout.CENTER);
        return p;
    }

    /** @return a thin border with inner padding */
    public static Border cardBorder() {
        return BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BORDER, 1),
                BorderFactory.createEmptyBorder(8, 10, 8, 10));
    }

    /**
     * @param text  text
     * @param font  font
     * @param color color
     * @return a configured label
     */
    public static JLabel label(String text, Font font, Color color) {
        JLabel l = new JLabel(text);
        l.setFont(font);
        l.setForeground(color);
        return l;
    }
}
