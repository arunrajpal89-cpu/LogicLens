package logiclens.dashboard;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

import logiclens.common.LogLevel;
import logiclens.common.Protocol;

/**
 * Pop-up windows for the answers to "Search stored logs" and "Statistics".
 * The content builders are separate from the dialog so they can be tested/rendered headless.
 */
final class ResultDialogs {

    private ResultDialogs() {
    }

    /**
     * @param keyword searched text
     * @param rows    SEARCH rows: agent, timestamp, level, message
     * @return content component
     */
    static JComponent searchView(String keyword, List<String> rows) {
        List<String[]> data = new ArrayList<>();
        for (String r : rows) {
            String[] c = r.split(Protocol.COLUMN_SEPARATOR, -1);
            if (c.length >= 4) {
                data.add(new String[] {c[1], c[0], c[2], c[3]});
            }
        }
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(Theme.BG);
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        p.add(Theme.label(data.size() + " stored line(s) containing \"" + keyword + "\" (newest 50 shown)",
                Theme.HEADING, Theme.TEXT), BorderLayout.NORTH);
        p.add(scroll(table(new String[] {"Timestamp", "Agent", "Level", "Message"}, data, 2, 3)), BorderLayout.CENTER);
        return p;
    }

    /**
     * @param rows STATS rows: section, key, value
     * @return content component with four tables
     */
    static JComponent statsView(List<String> rows) {
        List<String[]> summary = new ArrayList<>();
        List<String[]> levels = new ArrayList<>();
        List<String[]> agents = new ArrayList<>();
        List<String[]> errors = new ArrayList<>();
        for (String r : rows) {
            String[] c = r.split(Protocol.COLUMN_SEPARATOR, -1);
            if (c.length < 3) {
                continue;
            }
            switch (c[0]) {
                case "summary" -> summary.add(new String[] {c[1], c[2]});
                case "level" -> levels.add(new String[] {c[1], c[2]});
                case "agent" -> agents.add(new String[] {c[1], c[2]});
                case "toperror" -> errors.add(new String[] {c[1], c[2]});
                default -> { }
            }
        }
        JPanel grid = new JPanel(new GridLayout(2, 2, 10, 10));
        grid.setBackground(Theme.BG);
        grid.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        grid.add(Theme.section("Summary", scroll(table(new String[] {"Metric", "Value"}, summary, -1, -1))));
        grid.add(Theme.section("Lines per level", scroll(table(new String[] {"Level", "Count"}, levels, 0, -1))));
        grid.add(Theme.section("Lines per agent", scroll(table(new String[] {"Agent", "Lines"}, agents, -1, -1))));
        grid.add(Theme.section("Top 5 error messages (numbers shown as #)",
                scroll(table(new String[] {"Count", "Message"}, errors, -1, -1))));
        return grid;
    }

    /**
     * Shows content in a non-modal dialog.
     *
     * @param parent  owner component
     * @param title   window title
     * @param content content
     */
    static void show(Component parent, String title, JComponent content) {
        JDialog d = new JDialog(SwingUtilities.getWindowAncestor(parent), title);
        d.setContentPane(content);
        d.setSize(new Dimension(880, 540));
        d.setLocationRelativeTo(parent);
        d.setVisible(true);
    }

    private static JScrollPane scroll(JTable t) {
        JScrollPane s = new JScrollPane(t);
        s.setColumnHeaderView(t.getTableHeader());
        s.getViewport().setBackground(Theme.PANEL);
        s.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        return s;
    }

    /**
     * @param levelCol   column holding a level name (colors its row), or -1
     * @param messageCol column to make wide, or -1
     */
    private static JTable table(String[] headers, List<String[]> data, int levelCol, int messageCol) {
        DefaultTableModel model = new DefaultTableModel(headers, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        for (String[] row : data) {
            model.addRow(row);
        }
        JTable t = new JTable(model);
        t.setRowHeight(24);
        t.setFillsViewportHeight(true);
        t.setBackground(Theme.PANEL);
        t.setForeground(Theme.TEXT);
        t.setGridColor(Theme.BORDER);
        t.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean sel,
                                                           boolean focus, int row, int col) {
                super.getTableCellRendererComponent(table, value, sel, false, row, col);
                setOpaque(true);
                setBackground(row % 2 == 0 ? Theme.PANEL : Theme.PANEL_ALT);
                setFont(Theme.BODY);
                LogLevel lvl = levelCol >= 0 ? LogLevel.parse(String.valueOf(table.getValueAt(row, levelCol))) : null;
                setForeground(lvl != null ? Theme.forLevel(lvl) : Theme.TEXT);
                return this;
            }
        });
        if (messageCol >= 0) {
            t.getColumnModel().getColumn(messageCol).setPreferredWidth(520);
        }
        return t;
    }
}
