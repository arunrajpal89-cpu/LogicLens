package logiclens.dashboard;

import java.awt.Color;
import java.awt.Component;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import logiclens.common.LogEntry;
import logiclens.common.LogLevel;

/**
 * Table model for the live log view. Keeps the newest {@value #MAX_ROWS} received
 * lines and shows those matching the current level / agent filter.
 *
 * <p>Only ever touched on the Swing event thread, so it needs no locking.</p>
 */
final class LogTableModel extends AbstractTableModel {

    private static final long serialVersionUID = 1L;

    /** Lines kept in memory by the dashboard. */
    static final int MAX_ROWS = 5_000;

    private static final String[] COLUMNS = {"Time", "Agent", "Level", "Message"};

    private final transient Deque<LogEntry> all = new ArrayDeque<>();
    private final transient List<LogEntry> visible = new ArrayList<>();
    private LogLevel levelFilter;   // null = all
    private String agentFilter;     // null = all

    /**
     * Appends a batch of new entries (called a few times per second, not per line).
     *
     * @param batch new entries, oldest first
     */
    void addAll(List<LogEntry> batch) {
        if (batch.isEmpty()) {
            return;
        }
        int before = visible.size();
        boolean trimmed = false;
        for (LogEntry e : batch) {
            all.addLast(e);
            if (all.size() > MAX_ROWS) {
                LogEntry dropped = all.pollFirst();
                if (!visible.isEmpty() && visible.get(0) == dropped) {
                    visible.remove(0);
                    trimmed = true;
                }
            }
            if (matches(e)) {
                visible.add(e);
            }
        }
        if (trimmed) {
            fireTableDataChanged();
        } else if (visible.size() > before) {
            fireTableRowsInserted(before, visible.size() - 1);
        }
    }

    /**
     * @param level level to show, or null for all
     * @param agent agent to show, or null for all
     */
    void setFilters(LogLevel level, String agent) {
        levelFilter = level;
        agentFilter = agent;
        visible.clear();
        for (LogEntry e : all) {
            if (matches(e)) {
                visible.add(e);
            }
        }
        fireTableDataChanged();
    }

    /** Removes every line. */
    void clear() {
        all.clear();
        visible.clear();
        fireTableDataChanged();
    }

    private boolean matches(LogEntry e) {
        return (levelFilter == null || e.getLevel() == levelFilter)
                && (agentFilter == null || agentFilter.equals(e.getAgent()));
    }

    /**
     * @param row visible row index
     * @return the entry shown in that row
     */
    LogEntry entryAt(int row) {
        return visible.get(row);
    }

    @Override
    public int getRowCount() {
        return visible.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public Object getValueAt(int row, int col) {
        LogEntry e = visible.get(row);
        switch (col) {
            case 0:
                return e.timeOfDay();
            case 1:
                return e.getAgent();
            case 2:
                return e.getLevel().name();
            default:
                return e.getMessage();
        }
    }

    /** Colors each cell by the level of its row (ERROR rows get a red tint). */
    static final class Renderer extends DefaultTableCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected,
                                                       boolean focus, int row, int col) {
            super.getTableCellRendererComponent(table, value, selected, false, row, col);
            LogTableModel model = (LogTableModel) table.getModel();
            LogLevel level = model.entryAt(table.convertRowIndexToModel(row)).getLevel();
            setOpaque(true);
            setFont(col == 3 ? Theme.MONO : Theme.BODY);
            setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
            Color bg = level == LogLevel.ERROR ? Theme.ERROR_ROW : (row % 2 == 0 ? Theme.PANEL : Theme.PANEL_ALT);
            setBackground(selected ? new Color(0x2B, 0x5C, 0x99) : bg);
            switch (col) {
                case 0 -> setForeground(Theme.MUTED);
                case 1 -> setForeground(Theme.AGENT);
                case 2 -> {
                    setForeground(Theme.forLevel(level));
                    setFont(Theme.BODY_BOLD);
                }
                default -> setForeground(Theme.forLevel(level));
            }
            return this;
        }
    }
}
