package org.bbnors.runelite;

import org.bbnors.api.lab.ScriptCompiler;
import org.bbnors.api.lab.ScriptStorage;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "Lab" tab of the sidebar: saved scripts, create / edit / rename / delete, run / pause / stop,
 * and compile problems. The editor itself opens in its own window ({@link ScriptEditorWindow})
 * because the sidebar is only 225 px wide.
 */
final class LabPanel extends JPanel {

    private static final Color CARD = new Color(40, 40, 40);
    private static final Color TEXT_2 = new Color(160, 160, 160);

    private final ScriptLabController lab;
    private final DefaultListModel<String> model = new DefaultListModel<>();
    private final JList<String> list = new JList<>(model);
    private final JTextArea problems = new JTextArea(6, 20);
    private final Map<String, ScriptEditorWindow> editors = new HashMap<>();

    LabPanel(ScriptLabController lab) {
        this.lab = lab;
        setOpaque(false);
        setLayout(new BorderLayout());
        setBorder(new EmptyBorder(6, 0, 0, 0));

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setOpaque(false);
        JLabel hint = new JLabel("<html><body style='width:190px;color:#a0a0a0'>Scripts in "
                + esc(lab.storage().directory().toString()) + ". Double-click to edit.</body></html>");
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        top.add(hint);
        if (!lab.compilerAvailable()) {
            JLabel warn = new JLabel("<html><body style='width:190px;color:#d25a5a'>No Java compiler in this JVM. "
                    + "Run RuneLite on a JDK (e.g. 'gradlew run') to run Lab scripts.</body></html>");
            warn.setAlignmentX(Component.LEFT_ALIGNMENT);
            top.add(warn);
        }
        top.add(Box.createVerticalStrut(4));
        add(top, BorderLayout.NORTH);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setBackground(CARD);
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) edit();
            }
        });
        JScrollPane sp = new JScrollPane(list);
        sp.setPreferredSize(new Dimension(200, 160));
        add(sp, BorderLayout.CENTER);

        JPanel bottom = new JPanel();
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        bottom.setOpaque(false);
        JPanel files = new JPanel(new GridLayout(2, 3, 3, 3));
        files.setOpaque(false);
        files.add(button("New", "Create a script from the template", this::create));
        files.add(button("Edit", "Open the editor window", this::edit));
        files.add(button("Rename", "Rename the selected script", this::rename));
        files.add(button("Delete", "Move the selected script to .trash", this::delete));
        files.add(button("Examples", "(Re)install the bundled test scripts that are missing", this::examples));
        files.add(button("Folder", "Open the scripts folder", this::openFolder));
        bottom.add(Box.createVerticalStrut(4));
        bottom.add(files);
        JPanel run = new JPanel(new GridLayout(1, 3, 3, 0));
        run.setOpaque(false);
        run.add(button("Run", "Compile the saved file and start it", this::runSelected));
        run.add(button("Pause", "Pause / resume", lab::togglePause));
        run.add(button("Stop", "Stop now", lab::stop));
        bottom.add(Box.createVerticalStrut(4));
        bottom.add(run);
        problems.setEditable(false);
        problems.setLineWrap(true);
        problems.setWrapStyleWord(true);
        problems.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        problems.setForeground(TEXT_2);
        problems.setBackground(CARD);
        JScrollPane pp = new JScrollPane(problems);
        pp.setBorder(BorderFactory.createTitledBorder("Compile output"));
        pp.setPreferredSize(new Dimension(200, 110));
        bottom.add(Box.createVerticalStrut(4));
        bottom.add(pp);
        add(bottom, BorderLayout.SOUTH);

        refresh();
        String last = lab.storage().state("selected", null);
        if (last != null) list.setSelectedValue(last, true);
    }

    /** Reloads the script list (keeps the selection). */
    void refresh() {
        SwingUtilities.invokeLater(() -> {
            String sel = list.getSelectedValue();
            model.clear();
            try {
                for (ScriptStorage.StoredScript s : lab.list()) model.addElement(s.name());
            } catch (IOException e) {
                problems.setText("Could not list scripts: " + e.getMessage());
            }
            if (sel != null && model.contains(sel)) list.setSelectedValue(sel, true);
            else if (!model.isEmpty() && list.getSelectedIndex() < 0) list.setSelectedIndex(0);
        });
    }

    void dispose() {
        editors.values().forEach(ScriptEditorWindow::dispose);
        editors.clear();
    }

    // ------------------------------------------------------------------ actions

    private void create() {
        String name = JOptionPane.showInputDialog(this, "Script name (letters, digits, - or _):", "New Lab script",
                JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) return;
        try {
            lab.storage().create(name.trim());
            refresh();
            SwingUtilities.invokeLater(() -> {
                list.setSelectedValue(name.trim(), true);
                edit();
            });
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    private void edit() {
        String name = list.getSelectedValue();
        if (name == null) return;
        ScriptEditorWindow w = editors.get(name);
        if (w != null && w.isDisplayable()) {
            w.toFront();
            return;
        }
        try {
            String src = lab.storage().load(name);
            w = new ScriptEditorWindow(lab, name, src, this::refresh);
            editors.put(name, w);
            w.setLocationRelativeTo(this);
            w.setVisible(true);
            lab.storage().setState("selected", name);
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    private void rename() {
        String from = list.getSelectedValue();
        if (from == null) return;
        if (editors.containsKey(from) && editors.get(from).isDisplayable()) {
            error("Close the editor window for " + from + " first.");
            return;
        }
        String to = (String) JOptionPane.showInputDialog(this, "New name:", "Rename " + from, JOptionPane.PLAIN_MESSAGE,
                null, null, from);
        if (to == null || to.isBlank() || to.equals(from)) return;
        try {
            lab.storage().rename(from, to.trim());
            editors.remove(from);
            refresh();
            SwingUtilities.invokeLater(() -> list.setSelectedValue(to.trim(), true));
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    private void delete() {
        String name = list.getSelectedValue();
        if (name == null) return;
        int r = JOptionPane.showConfirmDialog(this, "Move '" + name + "' to the .trash folder?", "Delete script",
                JOptionPane.OK_CANCEL_OPTION);
        if (r != JOptionPane.OK_OPTION) return;
        try {
            ScriptEditorWindow w = editors.remove(name);
            if (w != null) w.dispose();
            lab.storage().delete(name);
            refresh();
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    private void examples() {
        try {
            List<String> added = lab.storage().installExamples();
            problems.setText(added.isEmpty() ? "All example scripts are already present." : "Added: " + String.join(", ", added));
            refresh();
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    private void openFolder() {
        try {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(lab.storage().directory().toFile());
            else problems.setText(lab.storage().directory().toString());
        } catch (IOException | UnsupportedOperationException e) {
            problems.setText(lab.storage().directory().toString());
        }
    }

    private void runSelected() {
        String name = list.getSelectedValue();
        if (name == null) return;
        ScriptEditorWindow w = editors.get(name);
        if (w != null && w.isDisplayable()) {
            problems.setText("Running the saved file. Unsaved changes in the editor window are not included: use Run there.");
        } else {
            problems.setText("Compiling " + name + "…");
        }
        try {
            String src = lab.storage().load(name);
            lab.saveCompileRun(name, src, r -> SwingUtilities.invokeLater(() -> showResult(name, r)));
        } catch (IOException e) {
            error(e.getMessage());
        }
    }

    private void showResult(String name, ScriptCompiler.Result r) {
        StringBuilder sb = new StringBuilder();
        if (r.success()) {
            sb.append("Compiled ").append(name).append(" in ").append(r.millis()).append(" ms — started.\n");
        } else {
            sb.append(r.errors().size()).append(" error(s) — not started.\n");
        }
        for (ScriptCompiler.Problem p : r.problems()) sb.append(p).append('\n');
        problems.setText(sb.toString());
        problems.setCaretPosition(0);
    }

    private void error(String msg) {
        JOptionPane.showMessageDialog(this, msg, "Script Lab", JOptionPane.ERROR_MESSAGE);
    }

    private static JButton button(String text, String tip, Runnable r) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.setMargin(new java.awt.Insets(2, 2, 2, 2));
        b.setFont(b.getFont().deriveFont(Font.BOLD, 10.5f));
        b.addActionListener(e -> r.run());
        return b;
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
