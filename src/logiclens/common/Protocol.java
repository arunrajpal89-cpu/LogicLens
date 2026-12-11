package logiclens.common;

import java.util.ArrayList;
import java.util.List;

/**
 * The LogicLens wire protocol: command names plus encode/decode helpers.
 *
 * <p>Every message is ONE line of UTF-8 text. Fields are separated by the pipe
 * character {@code |}. Because a log message could itself contain a pipe or a
 * newline, every field is <em>escaped</em> before sending and <em>unescaped</em>
 * after receiving:</p>
 *
 * <pre>
 *   backslash  \   -&gt;  \\
 *   pipe       |   -&gt;  \p
 *   newline    LF  -&gt;  \n
 *   return     CR  -&gt;  \r
 * </pre>
 *
 * <p>After escaping, a raw {@code |} can only ever be a field separator and a raw
 * newline can only ever be the end of a message, so splitting is unambiguous.</p>
 */
public final class Protocol {

    /** Default TCP port of the LogServer. */
    public static final int DEFAULT_PORT = 5050;

    /** Field separator. */
    public static final char SEPARATOR = '|';

    // ---- Agent -> Server ----------------------------------------------------
    /** {@code REGISTER|agentName|fileName} - first message of an agent. */
    public static final String REGISTER = "REGISTER";
    /** {@code LOG|agentName|timestamp|level|message} - one log line (also Server -&gt; Viewer). */
    public static final String LOG = "LOG";
    /** {@code HEARTBEAT|agentName} - "I am still alive", sent every 5 s. */
    public static final String HEARTBEAT = "HEARTBEAT";
    /** {@code BYE|agentName} - agent is shutting down cleanly. */
    public static final String BYE = "BYE";

    // ---- Viewer -> Server ---------------------------------------------------
    /** {@code VIEWER|viewerName} - first message of a viewer. */
    public static final String VIEWER = "VIEWER";
    /** {@code SUBSCRIBE|ALL} or {@code SUBSCRIBE|agentName}. */
    public static final String SUBSCRIBE = "SUBSCRIBE";
    /** {@code UNSUBSCRIBE} - stop the live stream. */
    public static final String UNSUBSCRIBE = "UNSUBSCRIBE";
    /** {@code FILTER|LEVEL} or {@code FILTER|ALL}. */
    public static final String FILTER = "FILTER";
    /** {@code SEARCH|keyword|maxResults}. */
    public static final String SEARCH = "SEARCH";
    /** {@code STATS}. */
    public static final String STATS = "STATS";
    /** {@code AGENTS}. */
    public static final String AGENTS = "AGENTS";
    /** {@code ALERTS}. */
    public static final String ALERTS = "ALERTS";
    /** {@code QUIT}. */
    public static final String QUIT = "QUIT";

    // ---- Server -> Client ---------------------------------------------------
    /** {@code OK|info}. */
    public static final String OK = "OK";
    /** {@code ERR|reason}. */
    public static final String ERR = "ERR";
    /** {@code ALERT|severity|agentName|message|time}. */
    public static final String ALERT = "ALERT";
    /** {@code RESULT|line} - one row of a SEARCH/STATS/AGENTS/ALERTS answer. */
    public static final String RESULT = "RESULT";
    /** {@code RESULT_END} - terminates a block of RESULT rows. */
    public static final String RESULT_END = "RESULT_END";

    /** Keyword meaning "every agent" / "every level". */
    public static final String ALL = "ALL";

    /**
     * Prefix of the info text the server sends in reply to a HEARTBEAT:
     * {@code OK|ACK <n>} where n = number of LOG lines received on this connection.
     * The agent uses it as an application-level acknowledgement (see LogAgent).
     */
    public static final String ACK_PREFIX = "ACK ";

    /** Column separator used inside a RESULT row (tabs are not escaped). */
    public static final String COLUMN_SEPARATOR = "\t";

    private Protocol() {
    }

    /**
     * Escapes one field so it can safely be placed inside a protocol line.
     *
     * @param field raw text (null is treated as empty)
     * @return escaped text containing no '|' and no line breaks
     */
    public static String escape(String field) {
        if (field == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(field.length() + 8);
        for (int i = 0; i < field.length(); i++) {
            char c = field.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '|' -> sb.append("\\p");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Reverses {@link #escape(String)}. Unknown escape sequences are kept as-is
     * so malformed input never throws.
     *
     * @param field escaped text
     * @return original text
     */
    public static String unescape(String field) {
        if (field == null || field.indexOf('\\') < 0) {
            return field == null ? "" : field;
        }
        StringBuilder sb = new StringBuilder(field.length());
        for (int i = 0; i < field.length(); i++) {
            char c = field.charAt(i);
            if (c != '\\' || i == field.length() - 1) {
                sb.append(c);
                continue;
            }
            char next = field.charAt(++i);
            switch (next) {
                case '\\' -> sb.append('\\');
                case 'p' -> sb.append('|');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                default -> sb.append('\\').append(next); // unknown: keep both chars
            }
        }
        return sb.toString();
    }

    /**
     * Builds one protocol line from a command and its fields (each field is escaped).
     *
     * @param command the command word, e.g. {@link #LOG}
     * @param fields  zero or more fields
     * @return the encoded line WITHOUT a trailing newline
     */
    public static String encode(String command, String... fields) {
        StringBuilder sb = new StringBuilder(command);
        for (String f : fields) {
            sb.append(SEPARATOR).append(escape(f));
        }
        return sb.toString();
    }

    /**
     * Splits a received line into unescaped fields. Index 0 is the command.
     * Never returns null and never throws: a null/empty line yields {@code [""]}.
     *
     * @param line raw line read from the socket
     * @return array of fields (at least one element)
     */
    public static String[] decode(String line) {
        if (line == null) {
            return new String[] {""};
        }
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == SEPARATOR) {
                parts.add(unescape(line.substring(start, i)));
                start = i + 1;
            }
        }
        parts.add(unescape(line.substring(start)));
        return parts.toArray(new String[0]);
    }

    /**
     * Returns the upper-cased command word of decoded fields.
     *
     * @param fields output of {@link #decode(String)}
     * @return command, never null
     */
    public static String command(String[] fields) {
        return fields.length == 0 ? "" : fields[0].trim().toUpperCase();
    }

    /**
     * Safe field access: returns {@code fields[index]} or the default when absent.
     *
     * @param fields decoded fields
     * @param index  wanted index
     * @param def    default value
     * @return the field or {@code def}
     */
    public static String field(String[] fields, int index, String def) {
        return index < fields.length ? fields[index] : def;
    }
}
