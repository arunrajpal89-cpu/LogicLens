package logiclens.common;

import java.util.ArrayList;
import java.util.List;

/**
 * ANSI color helpers for console output.
 *
 * <p>Colors are on by default and can be turned off with the {@code --no-color}
 * command-line flag or the standard {@code NO_COLOR} environment variable.
 * When disabled every helper simply returns the plain text.</p>
 */
public final class Colors {

    /** Command-line flag that disables colors. */
    public static final String NO_COLOR_FLAG = "--no-color";

    private static final String ESC = "\u001B[";
    private static final String RESET = ESC + "0m";
    private static final String BOLD = ESC + "1m";
    private static final String RED = ESC + "31m";
    private static final String GREEN = ESC + "32m";
    private static final String YELLOW = ESC + "33m";
    private static final String CYAN = ESC + "36m";
    private static final String WHITE = ESC + "37m";
    private static final String GRAY = ESC + "90m";

    private static volatile boolean enabled = System.getenv("NO_COLOR") == null;

    private Colors() {
    }

    /**
     * Removes {@code --no-color} from the argument list (disabling colors if present).
     *
     * @param args raw program arguments
     * @return the remaining arguments
     */
    public static List<String> applyFlag(String[] args) {
        List<String> rest = new ArrayList<>();
        for (String a : args) {
            if (NO_COLOR_FLAG.equalsIgnoreCase(a)) {
                enabled = false;
            } else {
                rest.add(a);
            }
        }
        return rest;
    }

    /** @param on true to enable colors */
    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** @return whether ANSI colors are emitted */
    public static boolean isEnabled() {
        return enabled;
    }

    private static String wrap(String code, String text) {
        return enabled ? code + text + RESET : text;
    }

    /** @param t text @return red text */
    public static String red(String t) {
        return wrap(RED, t);
    }

    /** @param t text @return yellow text */
    public static String yellow(String t) {
        return wrap(YELLOW, t);
    }

    /** @param t text @return green text */
    public static String green(String t) {
        return wrap(GREEN, t);
    }

    /** @param t text @return cyan text */
    public static String cyan(String t) {
        return wrap(CYAN, t);
    }

    /** @param t text @return white text */
    public static String white(String t) {
        return wrap(WHITE, t);
    }

    /** @param t text @return gray (dim) text */
    public static String gray(String t) {
        return wrap(GRAY, t);
    }

    /** @param t text @return bold text */
    public static String bold(String t) {
        return wrap(BOLD, t);
    }

    /** @param t text @return bold red text (used for alerts) */
    public static String boldRed(String t) {
        return wrap(BOLD + RED, t);
    }

    /** @param t text @return bold green text */
    public static String boldGreen(String t) {
        return wrap(BOLD + GREEN, t);
    }

    /**
     * Colors text by log level: INFO=white, WARN=yellow, ERROR=red.
     *
     * @param level level
     * @param text  text
     * @return colored text
     */
    public static String forLevel(LogLevel level, String text) {
        if (level == null) {
            return text;
        }
        switch (level) {
            case WARN:
                return yellow(text);
            case ERROR:
                return red(text);
            default:
                return white(text);
        }
    }

    /**
     * Decides whether the console can show an emoji. Requires colors to be enabled
     * and the console encoding to be UTF-8 (on Windows run {@code chcp 65001} first).
     *
     * @return true if emoji output is safe
     */
    public static boolean emojiSupported() {
        if (!enabled) {
            return false;
        }
        String enc = firstNonNull(System.getProperty("stdout.encoding"),
                System.getProperty("sun.stdout.encoding"),
                System.getProperty("native.encoding"),
                System.getProperty("file.encoding"));
        if (enc == null) {
            return false;
        }
        String e = enc.toUpperCase();
        return e.contains("UTF-8") || e.contains("UTF8") || e.contains("65001");
    }

    /** @return the alert icon: an emoji when supported, otherwise {@code [!]} */
    public static String alertIcon() {
        return emojiSupported() ? "🚨" : "[!]";
    }

    private static String firstNonNull(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
