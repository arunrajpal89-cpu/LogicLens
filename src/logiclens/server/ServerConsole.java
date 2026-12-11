package logiclens.server;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

import logiclens.common.Colors;

/**
 * Thread-safe printing for the server console.
 *
 * <p>Many handler threads print at the same time. The methods are
 * {@code synchronized} on the class so that two messages never interleave
 * character-by-character on the screen.</p>
 */
public final class ServerConsole {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private ServerConsole() {
    }

    /** @param msg informational message */
    public static synchronized void info(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + msg);
    }

    /** @param msg connection / lifecycle event, printed in cyan */
    public static synchronized void event(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + Colors.cyan(msg));
    }

    /** @param msg warning, printed in yellow */
    public static synchronized void warn(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + Colors.yellow(msg));
    }

    /** @param msg error, printed in red */
    public static synchronized void error(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + Colors.red(msg));
    }

    /** @param msg pre-formatted line printed as-is */
    public static synchronized void raw(String msg) {
        System.out.println(msg);
    }

    private static String stamp() {
        return "[" + LocalTime.now().format(TIME) + "]";
    }
}
