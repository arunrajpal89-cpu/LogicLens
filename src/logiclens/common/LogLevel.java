package logiclens.common;

/**
 * Severity of a log line. Ordered from least to most severe.
 */
public enum LogLevel {
    /** Normal informational message. */
    INFO,
    /** Something unusual that is not (yet) a failure. */
    WARN,
    /** A failure. */
    ERROR;

    /**
     * Lenient parser: accepts any case and the common alias {@code WARNING}.
     *
     * @param text level text, may be null
     * @return the level, or {@code null} if the text is not a known level
     */
    public static LogLevel parse(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim().toUpperCase();
        switch (t) {
            case "INFO":
                return INFO;
            case "WARN":
            case "WARNING":
                return WARN;
            case "ERROR":
                return ERROR;
            default:
                return null;
        }
    }

    /**
     * Like {@link #parse(String)} but never returns null.
     *
     * @param text level text
     * @param def  value used when the text is not a known level
     * @return parsed level or {@code def}
     */
    public static LogLevel parseOrDefault(String text, LogLevel def) {
        LogLevel l = parse(text);
        return l == null ? def : l;
    }
}
