package org.bbnors.runelite;

import net.runelite.client.ui.PluginPanel;

import org.bbnors.api.script.ScriptRegistry;
import org.bbnors.api.script.ScriptRunner;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.JTabbedPane;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * bbnors sidebar: pick a script from the list, read its manifest, Start / Pause / Stop it.
 *
 * <pre>
 *  ┌─────────────────────────────┐
 *  │ bbnors          by notkashez│
 *  │ [search.......] [category ▾]│
 *  │ ┌─────────────────────────┐ │
 *  │ │ Chicken fighter    v1.1 │ │  ← click to select, double-click to start
 *  │ │ by notkashez · Combat   │ │
 *  │ │ Goblin burier ...       │ │
 *  │ └─────────────────────────┘ │
 *  │ description / requirements  │
 *  │ [ Start ] [ Pause ] [ Stop ]│
 *  │ ● RUNNING  00:12:41         │
 *  │ loops 812 · errors 0        │
 *  │ status: Fighting chicken    │
 *  └─────────────────────────────┘
 * </pre>
 *
 * All methods are safe to call from any thread; UI work is moved onto the EDT.
 */
public final class BbnorsPanel extends PluginPanel {

    /** What the panel asks the plugin to do. */
    public interface Callbacks {
        void start(String scriptId);

        void stop();

        void pause();

        void resume();
    }

    /** Snapshot of the running script for the status box. */
    /**
     * @param failure why the script failed / last loop error (with script line numbers for Lab scripts), or null
     */
    public record Status(String scriptId, String scriptName, ScriptRunner.State state, long runtimeMillis,
                         long loops, long errors, double avgLoopMillis, String statusText, String failure) { }

    public static final String CREDIT = "by notkashez";

    private static final Color BG = new Color(30, 30, 30);
    private static final Color CARD = new Color(40, 40, 40);
    private static final Color SELECTED = new Color(52, 70, 52);
    private static final Color GREEN = new Color(100, 200, 100);
    private static final Color AMBER = new Color(230, 170, 60);
    private static final Color RED = new Color(210, 90, 90);
    private static final Color TEXT = new Color(225, 225, 225);
    private static final Color TEXT_2 = new Color(160, 160, 160);
    private static final Color TEXT_3 = new Color(110, 110, 110);

    private final List<ScriptRegistry.Entry> all = new ArrayList<>();
    private final DefaultListModel<ScriptRegistry.Entry> model = new DefaultListModel<>();
    private final JList<ScriptRegistry.Entry> list = new JList<>(model);
    private final JTextField search = new JTextField();
    private final JComboBox<String> category = new JComboBox<>();
    private final JLabel details = new JLabel();
    private final JButton startButton = new JButton("Start");
    private final JButton pauseButton = new JButton("Pause");
    private final JButton stopButton = new JButton("Stop");
    private final JLabel stateLabel = new JLabel(" ");
    private final JLabel statsLabel = new JLabel(" ");
    private final JLabel statusLabel = new JLabel(" ");

    private Callbacks callbacks;
    private volatile Status status;

    private final JLabel failureLabel = new JLabel(" ");
    private final JTabbedPane tabs = new JTabbedPane();

    /**
     * @param lab    Script Lab tab content (may be null: tab omitted)
     * @param apiLog API log tab content (may be null: tab omitted)
     */
    public BbnorsPanel(JPanel lab, JPanel apiLog) {
        super(false);
        setBackground(BG);
        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(8, 8, 8, 8));

        JPanel top = column();
        top.add(header());
        top.add(Box.createVerticalStrut(6));
        add(top, BorderLayout.NORTH);

        // ---- "Scripts" tab: the installed (compiled-in) scripts ----
        JPanel scripts = new JPanel(new BorderLayout());
        scripts.setOpaque(false);
        JPanel sTop = column();
        sTop.add(Box.createVerticalStrut(6));
        sTop.add(filters());
        sTop.add(Box.createVerticalStrut(6));
        scripts.add(sTop, BorderLayout.NORTH);
        scripts.add(listPane(), BorderLayout.CENTER);
        JPanel sBottom = column();
        sBottom.add(Box.createVerticalStrut(6));
        sBottom.add(detailsCard());
        sBottom.add(Box.createVerticalStrut(6));
        sBottom.add(controls());
        scripts.add(sBottom, BorderLayout.SOUTH);

        tabs.addTab("Scripts", scripts);
        if (lab != null) tabs.addTab("Lab", lab);
        if (apiLog != null) tabs.addTab("API log", apiLog);
        add(tabs, BorderLayout.CENTER);

        JPanel bottom = column();
        bottom.add(Box.createVerticalStrut(6));
        bottom.add(statusCard());
        add(bottom, BorderLayout.SOUTH);

        refreshButtons();
    }

    /** Selects the Lab tab (used after creating a script). */
    public void showTab(String title) {
        SwingUtilities.invokeLater(() -> {
            for (int i = 0; i < tabs.getTabCount(); i++) {
                if (tabs.getTitleAt(i).equals(title)) tabs.setSelectedIndex(i);
            }
        });
    }

    // ------------------------------------------------------------------ public API

    public void setCallbacks(Callbacks callbacks) {
        this.callbacks = callbacks;
    }

    /** (Re)loads the script list. Pass {@code registry.visible()}. */
    public void loadScripts(List<ScriptRegistry.Entry> entries) {
        SwingUtilities.invokeLater(() -> {
            all.clear();
            all.addAll(entries);
            String current = (String) category.getSelectedItem();
            category.removeAllItems();
            category.addItem("All categories");
            entries.stream().map(ScriptRegistry.Entry::category).distinct().sorted().forEach(category::addItem);
            if (current != null) category.setSelectedItem(current);
            applyFilter();
        });
    }

    /** Updates the status box; pass {@code null} when nothing is running. */
    public void setStatus(Status s) {
        this.status = s;
        SwingUtilities.invokeLater(() -> {
            if (s == null) {
                stateLabel.setText("● idle");
                stateLabel.setForeground(TEXT_3);
                statsLabel.setText(" ");
                statusLabel.setText(" ");
                failureLabel.setText(" ");
            } else {
                stateLabel.setText("● " + s.state() + "  " + s.scriptName() + "  " + hms(s.runtimeMillis()));
                stateLabel.setForeground(switch (s.state()) {
                    case RUNNING -> GREEN;
                    case PAUSED -> AMBER;
                    case FAILED -> RED;
                    default -> TEXT_2;
                });
                statsLabel.setText(String.format("loops %d · errors %d · %.0f ms/loop", s.loops(), s.errors(), s.avgLoopMillis()));
                statusLabel.setText(s.statusText() == null || s.statusText().isBlank() ? " " : "status: " + s.statusText());
                failureLabel.setText(s.failure() == null ? " " : html("<span style='color:#d25a5a'>" + esc(s.failure()) + "</span>"));
            }
            refreshButtons();
            list.repaint();
        });
    }

    // ------------------------------------------------------------------ layout pieces

    private JPanel header() {
        JPanel p = new JPanel(new BorderLayout());
        p.setOpaque(false);
        JLabel title = new JLabel("bbnors");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 17f));
        title.setForeground(TEXT);
        JLabel credit = new JLabel(CREDIT);
        credit.setFont(credit.getFont().deriveFont(Font.ITALIC, 11f));
        credit.setForeground(GREEN);
        p.add(title, BorderLayout.WEST);
        p.add(credit, BorderLayout.EAST);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    private JPanel filters() {
        JPanel p = new JPanel(new GridLayout(2, 1, 0, 4));
        p.setOpaque(false);
        search.setToolTipText("Filter by name, author, tag...");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void removeUpdate(DocumentEvent e) { applyFilter(); }
            @Override public void changedUpdate(DocumentEvent e) { applyFilter(); }
        });
        category.addActionListener(e -> applyFilter());
        p.add(search);
        p.add(category);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
        return p;
    }

    private JScrollPane listPane() {
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(CARD);
        list.setCellRenderer(new EntryRenderer());
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showDetails(list.getSelectedValue());
                refreshButtons();
            }
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && list.getSelectedValue() != null) {
                    onStart();
                }
            }
        });
        JScrollPane sp = new JScrollPane(list);
        sp.setBorder(BorderFactory.createLineBorder(new Color(55, 55, 55)));
        sp.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        sp.setPreferredSize(new Dimension(PANEL_WIDTH, 200));
        return sp;
    }

    private JPanel detailsCard() {
        JPanel p = card();
        details.setForeground(TEXT_2);
        details.setVerticalAlignment(JLabel.TOP);
        details.setText(html("<i>Select a script to see its details.</i>"));
        p.add(details, BorderLayout.CENTER);
        return p;
    }

    private JPanel controls() {
        JPanel p = new JPanel(new GridLayout(1, 3, 4, 0));
        p.setOpaque(false);
        style(startButton, GREEN, Color.BLACK);
        style(pauseButton, AMBER, Color.BLACK);
        style(stopButton, RED, Color.WHITE);
        startButton.addActionListener(e -> onStart());
        pauseButton.addActionListener(e -> onPause());
        stopButton.addActionListener(e -> {
            if (callbacks != null) callbacks.stop();
        });
        p.add(startButton);
        p.add(pauseButton);
        p.add(stopButton);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        return p;
    }

    private JPanel statusCard() {
        JPanel p = card();
        JPanel inner = column();
        for (JLabel l : new JLabel[]{stateLabel, statsLabel, statusLabel, failureLabel}) {
            l.setFont(l.getFont().deriveFont(Font.PLAIN, 11f));
            l.setForeground(TEXT_2);
            l.setAlignmentX(Component.LEFT_ALIGNMENT);
            inner.add(l);
        }
        stateLabel.setFont(stateLabel.getFont().deriveFont(Font.BOLD, 11f));
        stateLabel.setText("● idle");
        stateLabel.setForeground(TEXT_3);
        p.add(inner, BorderLayout.CENTER);
        return p;
    }

    // ------------------------------------------------------------------ behaviour

    private void applyFilter() {
        ScriptRegistry.Entry keep = list.getSelectedValue();
        String q = search.getText();
        String cat = (String) category.getSelectedItem();
        model.clear();
        for (ScriptRegistry.Entry e : all) {
            boolean catOk = cat == null || cat.startsWith("All") || e.category().equals(cat);
            if (catOk && e.matches(q)) model.addElement(e);
        }
        if (keep != null && model.contains(keep)) {
            list.setSelectedValue(keep, true);
        } else if (!model.isEmpty() && list.getSelectedIndex() < 0) {
            list.setSelectedIndex(0);
        }
    }

    private void onStart() {
        ScriptRegistry.Entry e = list.getSelectedValue();
        if (e != null && callbacks != null) callbacks.start(e.id());
    }

    private void onPause() {
        Status s = status;
        if (s == null || callbacks == null) return;
        if (s.state() == ScriptRunner.State.PAUSED) callbacks.resume();
        else if (s.state() == ScriptRunner.State.RUNNING) callbacks.pause();
    }

    private void refreshButtons() {
        Status s = status;
        boolean running = s != null && (s.state() == ScriptRunner.State.RUNNING || s.state() == ScriptRunner.State.PAUSED);
        ScriptRegistry.Entry sel = list.getSelectedValue();
        boolean selIsRunning = running && sel != null && sel.id().equals(s.scriptId());
        startButton.setEnabled(sel != null && !selIsRunning);
        startButton.setText(running && !selIsRunning ? "Switch" : "Start");
        pauseButton.setEnabled(running);
        pauseButton.setText(s != null && s.state() == ScriptRunner.State.PAUSED ? "Resume" : "Pause");
        stopButton.setEnabled(running);
    }

    private void showDetails(ScriptRegistry.Entry e) {
        if (e == null) {
            details.setText(html("<i>Select a script to see its details.</i>"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<b style='color:#e1e1e1'>").append(esc(e.name())).append("</b>");
        if (!e.version().isBlank()) sb.append(" <span style='color:#6e6e6e'>v").append(esc(e.version())).append("</span>");
        sb.append("<br><span style='color:#64c864'>").append(esc(e.author().isBlank() ? "unknown author" : e.byline()))
                .append("</span> <span style='color:#6e6e6e'>· ").append(esc(e.category()))
                .append(e.members() ? " · members" : " · F2P").append("</span>");
        if (!e.description().isBlank()) sb.append("<br><br>").append(esc(e.description()));
        if (!e.requirements().isEmpty()) {
            sb.append("<br><br><b>Requirements</b>");
            for (String r : e.requirements()) sb.append("<br>• ").append(esc(r));
        }
        if (!e.startLocation().isBlank()) sb.append("<br><br><b>Start at:</b> ").append(esc(e.startLocation()));
        if (!e.tags().isEmpty()) sb.append("<br><span style='color:#6e6e6e'>#").append(esc(String.join(" #", e.tags()))).append("</span>");
        sb.append("<br><span style='color:#6e6e6e'>id: ").append(esc(e.id())).append("</span>");
        details.setText(html(sb.toString()));
    }

    // ------------------------------------------------------------------ helpers

    private final class EntryRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected, boolean focus) {
            JLabel c = (JLabel) super.getListCellRendererComponent(l, value, index, selected, focus);
            ScriptRegistry.Entry e = (ScriptRegistry.Entry) value;
            Status s = status;
            boolean active = s != null && e.id().equals(s.scriptId())
                    && (s.state() == ScriptRunner.State.RUNNING || s.state() == ScriptRunner.State.PAUSED);
            String dot = active ? "<span style='color:#64c864'>● </span>" : "";
            c.setText(html(dot + "<b>" + esc(e.name()) + "</b> <span style='color:#6e6e6e'>"
                    + (e.version().isBlank() ? "" : "v" + esc(e.version())) + "</span><br>"
                    + "<span style='color:#a0a0a0'>" + esc(e.byline().isBlank() ? e.category() : e.byline() + " · " + e.category())
                    + "</span>"));
            c.setBorder(new EmptyBorder(5, 6, 5, 6));
            c.setBackground(selected ? SELECTED : CARD);
            c.setForeground(TEXT);
            return c;
        }
    }

    private static JPanel column() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setOpaque(false);
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    private static JPanel card() {
        JPanel p = new JPanel(new BorderLayout());
        p.setBackground(CARD);
        p.setBorder(new EmptyBorder(8, 8, 8, 8));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    private static void style(JButton b, Color bg, Color fg) {
        b.setBackground(bg);
        b.setForeground(fg);
        b.setFocusPainted(false);
        b.setFont(b.getFont().deriveFont(Font.BOLD, 11f));
    }

    private static String html(String body) {
        return "<html><body style='width:" + (PANEL_WIDTH - 40) + "px'>" + body + "</body></html>";
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String hms(long ms) {
        long s = ms / 1000;
        return String.format("%02d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }
}
