package logiclens.server;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import logiclens.common.Protocol;

/**
 * One raised alert (immutable, so it can be shared between threads freely).
 */
public final class Alert {

    /** Alert severity. */
    public enum Severity {
        /** Informational (e.g. agent back online). */
        INFO,
        /** Needs attention soon. */
        HIGH,
        /** Needs attention now. */
        CRITICAL
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final AlertRule rule;
    private final String agent;
    private final String message;
    private final String time;

    /**
     * @param rule    rule that fired (defines the severity)
     * @param agent   affected agent
     * @param message human-readable message
     */
    public Alert(AlertRule rule, String agent, String message) {
        this.rule = rule;
        this.agent = agent;
        this.message = message;
        this.time = LocalDateTime.now().format(TIME);
    }

    /** @return rule */
    public AlertRule getRule() {
        return rule;
    }

    /** @return severity */
    public Alert.Severity getSeverity() {
        return rule.getSeverity();
    }

    /** @return agent name */
    public String getAgent() {
        return agent;
    }

    /** @return message */
    public String getMessage() {
        return message;
    }

    /** @return time raised, {@code yyyy-MM-dd HH:mm:ss} */
    public String getTime() {
        return time;
    }

    /** @return {@code ALERT|severity|agent|message|time} */
    public String toProtocol() {
        return Protocol.encode(Protocol.ALERT, getSeverity().name(), agent, message, time);
    }

    /** @return tab-separated row for the ALERTS command: time, severity, rule, agent, message */
    public String toResultRow() {
        return String.join(Protocol.COLUMN_SEPARATOR, time, getSeverity().name(), rule.name(), agent, message);
    }

    @Override
    public String toString() {
        return "ALERT [" + getSeverity() + "] " + agent + ": " + message;
    }
}
