package logiclens.agent;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

import logiclens.common.Colors;

/**
 * Thread-safe, time-stamped status printing for the agent (tailer, sender and
 * reader threads all print; {@code synchronized} keeps lines from interleaving).
 */
final class AgentConsole {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private AgentConsole() {
    }

    static synchronized void info(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + msg);
    }

    static synchronized void ok(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + Colors.green(msg));
    }

    static synchronized void warn(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + Colors.yellow(msg));
    }

    static synchronized void error(String msg) {
        System.out.println(Colors.gray(stamp()) + " " + Colors.red(msg));
    }

    private static String stamp() {
        return "[" + LocalTime.now().format(TIME) + "]";
    }
}
