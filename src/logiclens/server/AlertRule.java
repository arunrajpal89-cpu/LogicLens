package logiclens.server;

import java.util.List;

/**
 * The alert rules and their tunable constants (change them here and recompile).
 */
public enum AlertRule {

    /** More than {@link #ERROR_RATE_THRESHOLD} ERRORs from one agent within {@link #ERROR_RATE_WINDOW_MS}. */
    ERROR_RATE(Alert.Severity.HIGH, "Too many ERROR lines from one agent in a short time"),
    /** Message contains one of {@link #CRITICAL_KEYWORDS}. */
    KEYWORD(Alert.Severity.CRITICAL, "Message contains a critical keyword"),
    /** No heartbeat or log for {@link #OFFLINE_TIMEOUT_MS}. */
    AGENT_OFFLINE(Alert.Severity.CRITICAL, "Agent stopped sending heartbeats"),
    /** An agent that was OFFLINE has reconnected. */
    AGENT_BACK_ONLINE(Alert.Severity.INFO, "Agent reconnected after being offline");

    /** ERROR_RATE fires when the count in the window is GREATER than this. */
    public static final int ERROR_RATE_THRESHOLD = 5;
    /** Sliding window for ERROR_RATE. */
    public static final long ERROR_RATE_WINDOW_MS = 60_000;
    /** Minimum time between two ERROR_RATE alerts for the same agent. */
    public static final long ERROR_RATE_COOLDOWN_MS = 30_000;
    /** Keywords that trigger a CRITICAL alert (case-insensitive). */
    public static final List<String> CRITICAL_KEYWORDS = List.of("OutOfMemory", "FATAL", "Disk full");
    /** Silence after which an agent is declared OFFLINE. */
    public static final long OFFLINE_TIMEOUT_MS = 15_000;
    /** How often the HeartbeatMonitor checks for silent agents. */
    public static final long HEARTBEAT_CHECK_INTERVAL_MS = 5_000;
    /** Number of alerts kept in history. */
    public static final int ALERT_HISTORY_SIZE = 100;

    private final Alert.Severity severity;
    private final String description;

    AlertRule(Alert.Severity severity, String description) {
        this.severity = severity;
        this.description = description;
    }

    /** @return severity of alerts raised by this rule */
    public Alert.Severity getSeverity() {
        return severity;
    }

    /** @return human-readable description */
    public String getDescription() {
        return description;
    }
}
