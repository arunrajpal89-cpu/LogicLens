package logiclens.dashboard;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListCellRenderer;

/**
 * List of received alerts, newest on top, colored by severity.
 */
final class AlertsPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    /** Alerts kept in the list. */
    static final int MAX_ALERTS = 100;

    /** One alert as shown in the list. */
    record Item(String severity, String agent, String message, String time) {
    }

    private final DefaultListModel<Item> model = new DefaultListModel<>();

    AlertsPanel() {
        super(new BorderLayout());
        setBackground(Theme.PANEL);
        JList<Item> list = new JList<>(model);
        list.setBackground(Theme.PANEL);
        list.setCellRenderer(new ItemRenderer());
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Theme.PANEL);
        scroll.setPreferredSize(new Dimension(360, 160));
        add(scroll, BorderLayout.CENTER);
    }

    /**
     * @param severity INFO / HIGH / CRITICAL
     * @param agent    agent
     * @param message  text
     * @param time     time raised
     */
    void add(String severity, String agent, String message, String time) {
        model.add(0, new Item(severity, agent, message, time));
        while (model.size() > MAX_ALERTS) {
            model.remove(model.size() - 1);
        }
    }

    /** @return number of alerts shown */
    int count() {
        return model.size();
    }

    /** Two-line cell: severity + agent + time, then the message. */
    private static final class ItemRenderer extends JLabel implements ListCellRenderer<Item> {
        private static final long serialVersionUID = 1L;

        ItemRenderer() {
            setOpaque(true);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, Theme.BORDER),
                    BorderFactory.createEmptyBorder(5, 6, 5, 6)));
        }

        @Override
        public Component getListCellRendererComponent(JList<? extends Item> list, Item it, int index,
                                                      boolean selected, boolean focus) {
            String color = "INFO".equals(it.severity()) ? "#3DD68C" : "#FF5C5C";
            String time = it.time().length() >= 19 ? it.time().substring(11, 19) : it.time();
            setText("<html><b style='color:" + color + "'>" + it.severity() + "</b>"
                    + " <span style='color:#5CC8FF'>" + escape(it.agent()) + "</span>"
                    + " <span style='color:#8A94A6'>" + time + "</span><br>"
                    + "<span style='color:#E6E9EF'>" + escape(it.message()) + "</span></html>");
            setFont(Theme.BODY);
            setBackground(selected ? Theme.PANEL_ALT : Theme.PANEL);
            return this;
        }

        private static String escape(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}
