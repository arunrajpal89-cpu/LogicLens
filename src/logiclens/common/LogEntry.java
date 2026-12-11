package logiclens.common;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One log line, immutable (therefore safe to share between threads without locking).
 *
 * <p>Text format on disk: {@code yyyy-MM-dd HH:mm:ss LEVEL message}, e.g.
 * {@code 2026-12-06 10:15:32 INFO  User ali logged in}.</p>
 */
public final class LogEntry {

    /** Formatter for the timestamp part of a log line. */
    public static final DateTimeFormatter TIMESTAMP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** timestamp, whitespace, level word, optional whitespace, rest-of-line. */
    private static final Pattern LINE_PATTERN = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})\\s+(INFO|WARN|WARNING|ERROR)(?:\\s+(.*)|\\s*)$",
            Pattern.CASE_INSENSITIVE);

    private final String agent;
    private final String timestamp;
    private final LogLevel level;
    private final String message;
    private final long receivedAtMillis;

    /**
     * Creates an entry.
     *
     * @param agent     name of the agent that produced it
     * @param timestamp text timestamp {@code yyyy-MM-dd HH:mm:ss}
     * @param level     severity
     * @param message   message text
     */
    public LogEntry(String agent, String timestamp, LogLevel level, String message) {
        this.agent = agent == null ? "" : agent;
        this.timestamp = timestamp == null ? now() : timestamp;
        this.level = level == null ? LogLevel.INFO : level;
        this.message = message == null ? "" : message;
        this.receivedAtMillis = System.currentTimeMillis();
    }

    // ---- Flexible parsing of OTHER programs' log formats (Chrome, Python, Java, JSON...) ----

    /** Upper-case level words anywhere, e.g. Chrome {@code [..:ERROR:..]}, Spring {@code  ERROR 4412 ---}. */
    private static final Pattern UPPER_LEVEL = Pattern.compile(
            "\\b(FATAL|CRITICAL|SEVERE|ERROR|ERR|WARNING|WARN|INFO|NOTICE|DEBUG|TRACE|FINE)\\b");

    /**
     * Any-case level words, but only in typical "level positions" so that a sentence such as
     * "no errors found" is NOT mistaken for an error: {@code level=error}, {@code "level":"warn"},
     * {@code [error]}, {@code <warn>}, {@code (info)}, {@code - error -}, or {@code error:} at line start.
     */
    private static final Pattern DELIMITED_LEVEL = Pattern.compile(
            "(?i)(?:level\"?\\s*[=:]\\s*\"?|\\[|<|\\(|\\s-\\s|^)"
            + "(fatal|critical|severe|error|err|warning|warn|info|notice|debug|trace)"
            + "(?=\"|\\]|>|\\)|\\s-\\s|:|\\s|,|$)");

    /** {@code 2026-12-07 10:15:32}, {@code 2026/12/07T10:15:32.123}, {@code 2026-12-07 10:15:32,123}. */
    private static final Pattern ANY_TIMESTAMP = Pattern.compile(
            "(\\d{4})[-/](\\d{2})[-/](\\d{2})[ T](\\d{2}:\\d{2}:\\d{2})");

    /** Chrome/Edge debug log: {@code [1234:5678:1207/101532.123:ERROR:...]} = month 12, day 07, 10:15:32. */
    private static final Pattern CHROME_TIMESTAMP = Pattern.compile(
            "[:\\[](\\d{2})(\\d{2})/(\\d{2})(\\d{2})(\\d{2})\\.\\d+");

    /**
     * Parses a raw line from a log file. Never throws.
     *
     * <ol>
     *   <li>LogicLens's own format {@code yyyy-MM-dd HH:mm:ss LEVEL message} is parsed exactly.</li>
     *   <li>Any other format (Chrome, Python, Java/Spring, JSON, syslog-like...) is parsed
     *       <em>flexibly</em>: the level word and timestamp are looked for anywhere in the line,
     *       and the WHOLE original line is kept as the message so nothing is lost.</li>
     *   <li>A line with no recognisable level becomes INFO; no timestamp means "now".</li>
     * </ol>
     *
     * @param agent   agent name
     * @param rawLine one line of text
     * @return parsed entry
     */
    public static LogEntry parseLine(String agent, String rawLine) {
        String line = rawLine == null ? "" : rawLine;
        if (!line.isEmpty() && line.charAt(0) == '﻿') { // UTF-8 byte-order mark
            line = line.substring(1);
        }
        line = stripTrailingCr(line);
        Matcher m = LINE_PATTERN.matcher(line);
        if (m.matches() && isValidTimestamp(m.group(1))) {
            String msg = m.group(3) == null ? "" : m.group(3);
            return new LogEntry(agent, m.group(1), LogLevel.parse(m.group(2)), msg);
        }
        return new LogEntry(agent, findTimestamp(line), detectLevel(line), line);
    }

    /**
     * Finds the most likely severity in a line of any format (earliest level word wins).
     *
     * @param line raw line
     * @return detected level, INFO if none found
     */
    static LogLevel detectLevel(String line) {
        Matcher upper = UPPER_LEVEL.matcher(line);
        Matcher delimited = DELIMITED_LEVEL.matcher(line);
        int upperAt = upper.find() ? upper.start(1) : Integer.MAX_VALUE;
        int delimitedAt = delimited.find() ? delimited.start(1) : Integer.MAX_VALUE;
        if (upperAt == Integer.MAX_VALUE && delimitedAt == Integer.MAX_VALUE) {
            return LogLevel.INFO;
        }
        String word = upperAt <= delimitedAt ? upper.group(1) : delimited.group(1);
        switch (word.toUpperCase()) {
            case "FATAL":
            case "CRITICAL":
            case "SEVERE":
            case "ERROR":
            case "ERR":
                return LogLevel.ERROR;
            case "WARNING":
            case "WARN":
                return LogLevel.WARN;
            default:
                return LogLevel.INFO; // INFO, NOTICE, DEBUG, TRACE, FINE
        }
    }

    /** Looks for an ISO-like or Chrome timestamp anywhere in the line; falls back to "now". */
    private static String findTimestamp(String line) {
        Matcher iso = ANY_TIMESTAMP.matcher(line);
        if (iso.find()) {
            String ts = iso.group(1) + "-" + iso.group(2) + "-" + iso.group(3) + " " + iso.group(4);
            if (isValidTimestamp(ts)) {
                return ts;
            }
        }
        Matcher chrome = CHROME_TIMESTAMP.matcher(line);
        if (chrome.find()) {
            String ts = LocalDateTime.now().getYear() + "-" + chrome.group(1) + "-" + chrome.group(2) + " "
                    + chrome.group(3) + ":" + chrome.group(4) + ":" + chrome.group(5);
            if (isValidTimestamp(ts)) {
                return ts;
            }
        }
        return now();
    }

    /**
     * Builds an entry from decoded protocol fields {@code LOG|agent|ts|level|message}.
     *
     * @param fields        decoded fields (index 0 = "LOG")
     * @param agentOverride if non-null, replaces the agent name in the message
     *                      (the server trusts the registered name, not the payload)
     * @return the entry
     * @throws IllegalArgumentException if fewer than 5 fields are present
     */
    public static LogEntry fromProtocol(String[] fields, String agentOverride) {
        if (fields.length < 5) {
            throw new IllegalArgumentException("LOG needs 5 fields, got " + fields.length);
        }
        String ts = isValidTimestamp(fields[2]) ? fields[2] : now();
        String agentName = agentOverride != null ? agentOverride : fields[1];
        return new LogEntry(agentName, ts, LogLevel.parseOrDefault(fields[3], LogLevel.INFO), fields[4]);
    }

    /** @return {@code LOG|agent|timestamp|level|message} (escaped, no newline) */
    public String toProtocol() {
        return Protocol.encode(Protocol.LOG, agent, timestamp, level.name(), message);
    }

    /** @return the line as written to a log file, e.g. {@code 2026-12-06 10:15:32 INFO  hello} */
    public String toLogLine() {
        String oneLine = message.replace('\n', ' ').replace('\r', ' ');
        return String.format("%s %-5s %s", timestamp, level.name(), oneLine);
    }

    /** @return the HH:mm:ss part of the timestamp */
    public String timeOfDay() {
        return timestamp.length() >= 19 ? timestamp.substring(11, 19) : timestamp;
    }

    /** @return agent name */
    public String getAgent() {
        return agent;
    }

    /** @return timestamp text */
    public String getTimestamp() {
        return timestamp;
    }

    /** @return level */
    public LogLevel getLevel() {
        return level;
    }

    /** @return message */
    public String getMessage() {
        return message;
    }

    /** @return wall-clock millis when this object was created (i.e. received) */
    public long getReceivedAtMillis() {
        return receivedAtMillis;
    }

    @Override
    public String toString() {
        return "[" + agent + "] " + toLogLine();
    }

    /** @return current time formatted as a log timestamp */
    public static String now() {
        return LocalDateTime.now().format(TIMESTAMP_FORMAT);
    }

    private static boolean isValidTimestamp(String ts) {
        if (ts == null) {
            return false;
        }
        try {
            LocalDateTime.parse(ts, TIMESTAMP_FORMAT);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static String stripTrailingCr(String s) {
        int end = s.length();
        while (end > 0 && (s.charAt(end - 1) == '\r' || s.charAt(end - 1) == '\n')) {
            end--;
        }
        return s.substring(0, end);
    }
}
