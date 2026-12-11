package logiclens.viewer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Renders rows as a neat ASCII table (plain ASCII borders work on every console):
 *
 * <pre>
 * +--------------+--------+
 * | NAME         | STATUS |
 * +--------------+--------+
 * | web-server-1 | ONLINE |
 * +--------------+--------+
 * </pre>
 *
 * Colors are applied AFTER padding so escape codes do not break the alignment.
 */
final class TableFormatter {

    /** Longer cells are cut and end with "...". */
    static final int MAX_CELL_WIDTH = 70;

    private final String[] headers;
    private final List<String[]> rows = new ArrayList<>();

    /** @param headers column titles */
    TableFormatter(String... headers) {
        this.headers = headers;
    }

    /** @param cells one value per column (missing values become empty) */
    void addRow(String... cells) {
        String[] r = new String[headers.length];
        for (int i = 0; i < r.length; i++) {
            r[i] = i < cells.length && cells[i] != null ? truncate(cells[i]) : "";
        }
        rows.add(r);
    }

    /** @return number of data rows */
    int size() {
        return rows.size();
    }

    /**
     * @param colorizer (column, paddedCell) -&gt; colored cell; may be null
     * @return the table as text (ends with a newline)
     */
    String render(BiFunction<Integer, String, String> colorizer) {
        int[] w = new int[headers.length];
        for (int i = 0; i < headers.length; i++) {
            w[i] = headers[i].length();
        }
        for (String[] r : rows) {
            for (int i = 0; i < r.length; i++) {
                w[i] = Math.max(w[i], r[i].length());
            }
        }
        StringBuilder sep = new StringBuilder("+");
        for (int width : w) {
            sep.append("-".repeat(width + 2)).append('+');
        }
        StringBuilder sb = new StringBuilder();
        sb.append(sep).append('\n');
        appendRow(sb, headers, w, null);
        sb.append(sep).append('\n');
        for (String[] r : rows) {
            appendRow(sb, r, w, colorizer);
        }
        sb.append(sep).append('\n');
        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, String[] cells, int[] w, BiFunction<Integer, String, String> colorizer) {
        sb.append('|');
        for (int i = 0; i < w.length; i++) {
            String padded = String.format("%-" + w[i] + "s", cells[i]);
            sb.append(' ').append(colorizer == null ? padded : colorizer.apply(i, padded)).append(" |");
        }
        sb.append('\n');
    }

    private static String truncate(String s) {
        String oneLine = s.replace('\n', ' ').replace('\r', ' ');
        return oneLine.length() <= MAX_CELL_WIDTH ? oneLine : oneLine.substring(0, MAX_CELL_WIDTH - 3) + "...";
    }
}
