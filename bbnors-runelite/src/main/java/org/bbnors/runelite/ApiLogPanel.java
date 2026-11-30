package org.bbnors.runelite;

import org.bbnors.api.actions.ActionState;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.actions.ActionView;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.util.List;
import java.util.stream.Collectors;

/**
 * "API log" tab: every tracked API call (method, parameters, result, verified or not, duration,
 * error), newest first, colour-coded by state. Refreshed once per game tick, and only when the
 * tracker actually changed.
 */
final class ApiLogPanel extends JPanel {

    private static final Color CARD = new Color(40, 40, 40);

    private final ActionTracker tracker;
    private final DefaultListModel<ActionView> model = new DefaultListModel<>();
    private final JList<ActionView> list = new JList<>(model);
    private final JComboBox<String> filter = new JComboBox<>(new String[]{"API calls", "Failed only", "Not verified", "Everything"});
    private final JTextArea detail = new JTextArea(7, 20);
    private long shownVersion = -1;
    private volatile boolean frozen;

    ApiLogPanel(ActionTracker tracker) {
        this.tracker = tracker;
        setOpaque(false);
        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(6, 0, 0, 0));

        JPanel top = new JPanel(new GridLayout(2, 1, 0, 3));
        top.setOpaque(false);
        filter.setToolTipText("'API calls' hides loop steps and test checks");
        filter.addActionListener(e -> rebuild());
        top.add(filter);
        JPanel buttons = new JPanel(new GridLayout(1, 3, 3, 0));
        buttons.setOpaque(false);
        JButton freeze = new JButton("Freeze");
        freeze.addActionListener(e -> {
            frozen = !frozen;
            freeze.setText(frozen ? "Live" : "Freeze");
            if (!frozen) rebuild();
        });
        JButton copy = new JButton("Copy");
        copy.setToolTipText("Copy the visible entries to the clipboard");
        copy.addActionListener(e -> copyAll());
        JButton clear = new JButton("Clear");
        clear.addActionListener(e -> {
            tracker.reset();
            rebuild();
        });
        for (JButton b : new JButton[]{freeze, copy, clear}) {
            b.setMargin(new java.awt.Insets(2, 2, 2, 2));
            buttons.add(b);
        }
        top.add(buttons);
        add(top, BorderLayout.NORTH);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(CARD);
        list.setCellRenderer(new Renderer());
        list.addListSelectionListener(e -> showDetail(list.getSelectedValue()));
        JScrollPane sp = new JScrollPane(list);
        sp.setPreferredSize(new Dimension(200, 260));
        add(sp, BorderLayout.CENTER);

        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        detail.setBackground(CARD);
        detail.setForeground(new Color(200, 200, 200));
        JScrollPane dp = new JScrollPane(detail);
        dp.setBorder(BorderFactory.createTitledBorder("Selected call"));
        add(dp, BorderLayout.SOUTH);
    }

    /** Call once per game tick; cheap when nothing changed. */
    void refreshIfChanged() {
        if (frozen || !isShowing()) return;
        long v = tracker.version();
        if (v == shownVersion) return;
        SwingUtilities.invokeLater(this::rebuild);
    }

    private void rebuild() {
        shownVersion = tracker.version();
        ActionView sel = list.getSelectedValue();
        List<ActionView> h = tracker.history();
        model.clear();
        int mode = filter.getSelectedIndex();
        for (ActionView v : h) {
            if (mode == 0 && ("step".equals(v.category()) || "check".equals(v.category()))) continue;
            if (mode == 1 && v.state() != ActionState.FAILED) continue;
            if (mode == 2 && !(v.state() == ActionState.COMPLETED && !v.verified())) continue;
            model.addElement(v);
        }
        if (sel != null) {
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).id() == sel.id()) {
                    list.setSelectedIndex(i);
                    break;
                }
            }
        }
    }

    private void showDetail(ActionView v) {
        if (v == null) {
            detail.setText("");
            return;
        }
        detail.setText("#" + v.id() + "  " + v.state() + (v.state() == ActionState.COMPLETED ? (v.verified() ? " (verified by game state)" : " (input sent, effect not verified)") : "")
                + "\nmethod:   " + v.method()
                + "\nparams:   " + String.join(", ", v.params())
                + (v.targetName() != null ? "\ntarget:   " + v.targetName() : "")
                + (v.destination() != null ? "\ndest:     " + (v.destinationName() != null ? v.destinationName() + " " : "") + v.destination() : "")
                + "\nresult:   " + (v.result() == null ? "-" : v.result())
                + (v.error() != null ? "\nerror:    " + v.error() : "")
                + "\nduration: " + v.durationMs() + " ms");
        detail.setCaretPosition(0);
    }

    private void copyAll() {
        String text = java.util.stream.IntStream.range(0, model.size()).mapToObj(i -> model.get(i).summary())
                .collect(Collectors.joining("\n"));
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
    }

    private static final class Renderer extends DefaultListCellRenderer {
        private static final long serialVersionUID = 1L;

        @Override
        public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected, boolean focus) {
            JLabel c = (JLabel) super.getListCellRendererComponent(l, value, index, selected, focus);
            ActionView v = (ActionView) value;
            String mark = switch (v.state()) {
                case COMPLETED -> v.verified() ? "✓" : "✓?";
                case FAILED -> "✗";
                case CANCELLED -> "–";
                default -> "▶";
            };
            c.setText(mark + " " + v.label() + "  " + v.durationMs() + "ms");
            c.setToolTipText(v.summary());
            c.setForeground(ActionQueueOverlay.color(v.state()));
            c.setBackground(selected ? new Color(60, 60, 60) : CARD);
            c.setBorder(new EmptyBorder(2, 4, 2, 4));
            return c;
        }
    }
}
