package logiclens.viewer;

import java.util.List;
import java.util.function.Consumer;

import logiclens.common.Colors;
import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * Turns the RESULT rows of a SEARCH / STATS / AGENTS / ALERTS reply into
 * readable, colored console output. Each row is a tab-separated list of columns.
 */
final class ResultRenderer {

    private ResultRenderer() {
    }

    /**
     * @param tag  which command the rows answer, e.g. {@code STATS} or {@code SEARCH timeout}
     * @param rows tab-separated rows
     * @param out  where to print
     */
    static void render(String tag, List<String> rows, Consumer<String> out) {
        if (tag.startsWith("SEARCH ")) {
            renderSearch(tag.substring(7), rows, out);
        } else if (tag.equals(Protocol.STATS)) {
            renderStats(rows, out);
        } else if (tag.equals(Protocol.AGENTS)) {
            renderAgents(rows, out);
        } else if (tag.equals(Protocol.ALERTS)) {
            renderAlerts(rows, out);
        } else {
            rows.forEach(out);
        }
    }

    private static String[] cols(String row) {
        return row.split(Protocol.COLUMN_SEPARATOR, -1);
    }

    private static void renderSearch(String keyword, List<String> rows, Consumer<String> out) {
        out.accept(Colors.bold("Search results for '" + keyword + "': " + rows.size() + " match(es)"));
        for (String r : rows) {
            String[] c = cols(r);
            if (c.length < 4) {
                continue;
            }
            LogLevel level = LogLevel.parseOrDefault(c[2], LogLevel.INFO);
            out.accept(Colors.cyan("[" + c[0] + "]") + " " + Colors.gray(c[1]) + " "
                    + Colors.forLevel(level, String.format("%-5s %s", level.name(), c[3])));
        }
        if (rows.isEmpty()) {
            out.accept(Colors.gray("(no matches among the stored lines)"));
        }
    }

    private static void renderStats(List<String> rows, Consumer<String> out) {
        TableFormatter summary = new TableFormatter("METRIC", "VALUE");
        TableFormatter levels = new TableFormatter("LEVEL", "COUNT");
        TableFormatter agents = new TableFormatter("AGENT", "LINES");
        TableFormatter errors = new TableFormatter("#", "COUNT", "TOP ERROR MESSAGES (numbers shown as #)");
        int rank = 0;
        for (String r : rows) {
            String[] c = cols(r);
            if (c.length < 3) {
                continue;
            }
            switch (c[0]) {
                case "summary" -> summary.addRow(c[1], c[2]);
                case "level" -> levels.addRow(c[1], c[2]);
                case "agent" -> agents.addRow(c[1], c[2]);
                case "toperror" -> errors.addRow(String.valueOf(++rank), c[1], c[2]);
                default -> { }
            }
        }
        out.accept(Colors.bold("=== LogicLens statistics ==="));
        out.accept(summary.render((col, cell) -> col == 0 ? Colors.cyan(cell) : Colors.bold(cell)));
        out.accept(levels.render((col, cell) -> col == 0 ? Colors.forLevel(LogLevel.parse(cell.trim()), cell) : cell));
        if (agents.size() > 0) {
            out.accept(agents.render((col, cell) -> col == 0 ? Colors.cyan(cell) : cell));
        }
        if (errors.size() > 0) {
            out.accept(errors.render((col, cell) -> col == 2 ? Colors.red(cell) : cell));
        } else {
            out.accept(Colors.gray("(no ERROR lines yet)"));
        }
    }

    private static void renderAgents(List<String> rows, Consumer<String> out) {
        TableFormatter t = new TableFormatter("AGENT", "FILE", "STATUS", "CONNECTED", "LAST SEEN", "LINES");
        for (String r : rows) {
            t.addRow(cols(r));
        }
        if (t.size() == 0) {
            out.accept(Colors.gray("(no agents have connected yet)"));
            return;
        }
        out.accept(t.render((col, cell) -> {
            if (col == 2) {
                return cell.trim().equals("ONLINE") ? Colors.green(cell) : Colors.boldRed(cell);
            }
            return col == 0 ? Colors.cyan(cell) : cell;
        }));
    }

    private static void renderAlerts(List<String> rows, Consumer<String> out) {
        TableFormatter t = new TableFormatter("TIME", "SEVERITY", "RULE", "AGENT", "MESSAGE");
        for (String r : rows) {
            t.addRow(cols(r));
        }
        if (t.size() == 0) {
            out.accept(Colors.gray("(no alerts yet)"));
            return;
        }
        out.accept(Colors.bold("Alert history (oldest first, last " + t.size() + "):"));
        out.accept(t.render((col, cell) -> {
            if (col != 1) {
                return cell;
            }
            return cell.trim().equals("INFO") ? Colors.green(cell) : Colors.boldRed(cell);
        }));
    }
}
