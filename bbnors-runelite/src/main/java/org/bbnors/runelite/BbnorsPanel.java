package org.bbnors.runelite;

import net.runelite.client.ui.PluginPanel;

import org.bbnors.api.script.ScriptRegistry;
import org.bbnors.api.script.ScriptRunner;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Sidebar panel that lists discovered scripts as clickable rows with toggle buttons.
 *
 * <p>Each script shows its name, description and a Start/Stop toggle. Only one script
 * can run at a time — selecting a new one stops the current one first.
 *
 * <p>The panel is registered via {@link net.runelite.client.ui.ClientToolbar} in
 * {@link BbnorsPlugin#startUp()}.
 */
public final class BbnorsPanel extends PluginPanel {

    private static final Color BG_DARK = new Color(30, 30, 30);
    private static final Color ROW_DEFAULT = new Color(43, 43, 43);
    private static final Color ROW_HOVER = new Color(53, 53, 53);
    private static final Color ROW_ACTIVE = new Color(35, 60, 35);
    private static final Color ACCENT_GREEN = new Color(100, 200, 100);
    private static final Color ACCENT_RED = new Color(200, 90, 90);
    private static final Color TEXT_PRIMARY = new Color(220, 220, 220);
    private static final Color TEXT_SECONDARY = new Color(150, 150, 150);
    private static final Color TEXT_DIM = new Color(100, 100, 100);

    private final Map<String, ScriptRow> rows = new LinkedHashMap<>();
    private final JPanel listPanel;
    private final JLabel statusLabel;

    private Consumer<String> onStart;
    private Runnable onStop;
    private String activeScriptId;

    public BbnorsPanel() {
        super(false);
        setBackground(BG_DARK);
        setLayout(new BorderLayout());

        // ---- header ----
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(BG_DARK);
        header.setBorder(new EmptyBorder(10, 10, 6, 10));

        JLabel title = new JLabel("bbnors Scripts");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
        title.setForeground(TEXT_PRIMARY);
        header.add(title, BorderLayout.NORTH);

        statusLabel = new JLabel("No scripts loaded");
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.PLAIN, 11f));
        statusLabel.setForeground(TEXT_SECONDARY);
        statusLabel.setBorder(new EmptyBorder(4, 0, 0, 0));
        header.add(statusLabel, BorderLayout.SOUTH);

        add(header, BorderLayout.NORTH);

        // ---- scrollable script list ----
        listPanel = new JPanel();
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
        listPanel.setBackground(BG_DARK);

        JScrollPane scroll = new JScrollPane(listPanel);
        scroll.setBackground(BG_DARK);
        scroll.getViewport().setBackground(BG_DARK);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        add(scroll, BorderLayout.CENTER);
    }

    /** Called by the plugin to wire up start/stop callbacks. */
    public void setCallbacks(Consumer<String> onStart, Runnable onStop) {
        this.onStart = onStart;
        this.onStop = onStop;
    }

    /** Rebuilds the script list from the registry. */
    public void loadScripts(List<ScriptRegistry.Entry> entries) {
        SwingUtilities.invokeLater(() -> {
            listPanel.removeAll();
            rows.clear();

            if (entries.isEmpty()) {
                JLabel empty = new JLabel("No scripts found on classpath.");
                empty.setForeground(TEXT_DIM);
                empty.setFont(empty.getFont().deriveFont(Font.ITALIC, 12f));
                empty.setBorder(new EmptyBorder(20, 10, 20, 10));
                empty.setAlignmentX(Component.LEFT_ALIGNMENT);
                listPanel.add(empty);
            } else {
                for (ScriptRegistry.Entry e : entries) {
                    ScriptRow row = new ScriptRow(e);
                    row.setAlignmentX(Component.LEFT_ALIGNMENT);
                    rows.put(e.id(), row);
                    listPanel.add(row);
                    listPanel.add(Box.createVerticalStrut(4));
                }
            }

            statusLabel.setText(entries.size() + " script" + (entries.size() != 1 ? "s" : "") + " available");
            listPanel.revalidate();
            listPanel.repaint();
        });
    }

    /** Update the panel to reflect which script is running (or null if none). */
    public void setActiveScript(String scriptId, ScriptRunner.State state) {
        SwingUtilities.invokeLater(() -> {
            this.activeScriptId = scriptId;
            for (Map.Entry<String, ScriptRow> entry : rows.entrySet()) {
                boolean isActive = entry.getKey().equals(scriptId);
                entry.getValue().setActive(isActive, state);
            }
        });
    }

    /** Update the status of the running script (loops, errors). */
    public void updateRunnerStats(long loops, long errors, double avgLoopMs) {
        if (activeScriptId == null) return;
        SwingUtilities.invokeLater(() -> {
            ScriptRow row = rows.get(activeScriptId);
            if (row != null) {
                row.updateStats(loops, errors, avgLoopMs);
            }
        });
    }

    // ======================================================================== inner class

    private final class ScriptRow extends JPanel {

        private final ScriptRegistry.Entry entry;
        private final JButton toggleButton;
        private final JLabel statsLabel;
        private boolean active;

        ScriptRow(ScriptRegistry.Entry entry) {
            this.entry = entry;
            setLayout(new BorderLayout(8, 0));
            setBackground(ROW_DEFAULT);
            setBorder(new EmptyBorder(8, 10, 8, 10));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 80));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            // ---- left: script info ----
            JPanel info = new JPanel();
            info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
            info.setOpaque(false);

            JLabel nameLabel = new JLabel(entry.name());
            nameLabel.setFont(nameLabel.getFont().deriveFont(Font.BOLD, 13f));
            nameLabel.setForeground(TEXT_PRIMARY);
            nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            info.add(nameLabel);

            if (!entry.description().isEmpty()) {
                JLabel descLabel = new JLabel("<html><body style='width:160px'>"
                        + escapeHtml(entry.description()) + "</body></html>");
                descLabel.setFont(descLabel.getFont().deriveFont(Font.PLAIN, 11f));
                descLabel.setForeground(TEXT_SECONDARY);
                descLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
                info.add(descLabel);
            }

            JLabel idLabel = new JLabel("id: " + entry.id()
                    + (entry.category().isEmpty() ? "" : "  •  " + entry.category()));
            idLabel.setFont(idLabel.getFont().deriveFont(Font.PLAIN, 10f));
            idLabel.setForeground(TEXT_DIM);
            idLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            info.add(idLabel);

            statsLabel = new JLabel(" ");
            statsLabel.setFont(statsLabel.getFont().deriveFont(Font.PLAIN, 10f));
            statsLabel.setForeground(TEXT_DIM);
            statsLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            info.add(statsLabel);

            add(info, BorderLayout.CENTER);

            // ---- right: toggle button ----
            toggleButton = new JButton("Start");
            toggleButton.setFont(toggleButton.getFont().deriveFont(Font.BOLD, 11f));
            toggleButton.setFocusPainted(false);
            toggleButton.setPreferredSize(new Dimension(70, 30));
            styleButton(false);

            toggleButton.addActionListener(e -> onToggle());

            JPanel buttonWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            buttonWrap.setOpaque(false);
            buttonWrap.add(toggleButton);
            add(buttonWrap, BorderLayout.EAST);

            // ---- hover effect ----
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseEntered(java.awt.event.MouseEvent e) {
                    if (!active) setBackground(ROW_HOVER);
                }

                @Override
                public void mouseExited(java.awt.event.MouseEvent e) {
                    if (!active) setBackground(ROW_DEFAULT);
                }

                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    onToggle();
                }
            });
        }

        private void onToggle() {
            if (active) {
                if (onStop != null) onStop.run();
            } else {
                if (onStart != null) onStart.accept(entry.id());
            }
        }

        void setActive(boolean active, ScriptRunner.State state) {
            this.active = active;
            if (active) {
                setBackground(ROW_ACTIVE);
                toggleButton.setText("Stop");
                styleButton(true);
                String stateStr = state != null ? state.name() : "?";
                statsLabel.setText("state: " + stateStr);
                statsLabel.setForeground(ACCENT_GREEN);
            } else {
                setBackground(ROW_DEFAULT);
                toggleButton.setText("Start");
                styleButton(false);
                statsLabel.setText(" ");
                statsLabel.setForeground(TEXT_DIM);
            }
        }

        void updateStats(long loops, long errors, double avgLoopMs) {
            statsLabel.setText(String.format("loops=%d  errors=%d  avg=%.0fms", (int) loops, (int) errors, avgLoopMs));
        }

        private void styleButton(boolean isStop) {
            if (isStop) {
                toggleButton.setBackground(ACCENT_RED);
                toggleButton.setForeground(Color.WHITE);
            } else {
                toggleButton.setBackground(ACCENT_GREEN);
                toggleButton.setForeground(Color.BLACK);
            }
        }

        private String escapeHtml(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}
