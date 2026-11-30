package org.bbnors.runelite;

import org.bbnors.api.lab.ScriptCompiler;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;

/**
 * Pop-out editor for one Lab script: line numbers, Save (Ctrl+S), Check (compile only),
 * Run (Ctrl+Enter: save + compile + start), Stop, and a clickable problem list that jumps to
 * the offending line. Everything slow (saving, compiling) runs on the Lab worker thread.
 */
final class ScriptEditorWindow extends JFrame {

    private static final Color BG = new Color(30, 30, 30);
    private static final Color FG = new Color(220, 220, 220);

    private final ScriptLabController lab;
    private final Runnable onSaved;
    private final String name;
    private final JTextArea editor = new JTextArea();
    private final DefaultListModel<ScriptCompiler.Problem> problems = new DefaultListModel<>();
    private final JList<ScriptCompiler.Problem> problemList = new JList<>(problems);
    private final JLabel statusBar = new JLabel(" ");
    private boolean dirty;

    ScriptEditorWindow(ScriptLabController lab, String name, String source, Runnable onSaved) {
        super("bbnors Script Lab — " + name);
        this.lab = lab;
        this.name = name;
        this.onSaved = onSaved;
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setSize(new Dimension(900, 700));

        editor.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        editor.setBackground(BG);
        editor.setForeground(FG);
        editor.setCaretColor(Color.WHITE);
        editor.setTabSize(4);
        editor.setText(source);
        editor.setCaretPosition(0);
        editor.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { markDirty(); }
            @Override public void removeUpdate(DocumentEvent e) { markDirty(); }
            @Override public void changedUpdate(DocumentEvent e) { }
        });
        bind(editor, KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "save", this::save);
        bind(editor, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), "run", this::run);
        bind(editor, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "indent", () -> editor.replaceSelection("    "));

        JScrollPane sp = new JScrollPane(editor);
        sp.setRowHeaderView(new LineNumbers(editor));

        problemList.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        problemList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                ScriptCompiler.Problem p = problemList.getSelectedValue();
                if (p != null && p.line() > 0) goToLine((int) p.line());
            }
        });
        JScrollPane pp = new JScrollPane(problemList);
        pp.setBorder(BorderFactory.createTitledBorder("Problems (click to jump)"));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, sp, pp);
        split.setResizeWeight(0.8);

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.add(button("Save", "Ctrl+S", this::save));
        bar.add(button("Check", "Compile only", this::check));
        bar.add(button("Run", "Ctrl+Enter: save, compile and start", this::run));
        bar.add(button("Pause/Resume", "Pause or resume the running script", this::togglePause));
        bar.add(button("Stop", "Stop the running script now", lab::stop));
        bar.add(new JLabel("   " + lab.storage().directory().resolve(name + ".java")));

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(bar, BorderLayout.NORTH);
        getContentPane().add(split, BorderLayout.CENTER);
        getContentPane().add(statusBar, BorderLayout.SOUTH);
        if (!lab.compilerAvailable()) {
            statusBar.setText("No Java compiler in this JVM: run RuneLite on a JDK (e.g. 'gradlew run') to compile Lab scripts.");
            statusBar.setForeground(Color.RED);
        }

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (dirty) {
                    int r = JOptionPane.showConfirmDialog(ScriptEditorWindow.this, "Save changes to " + name + "?",
                            "Script Lab", JOptionPane.YES_NO_CANCEL_OPTION);
                    if (r == JOptionPane.CANCEL_OPTION || r == JOptionPane.CLOSED_OPTION) return;
                    if (r == JOptionPane.YES_OPTION && !saveNow()) return;
                }
                dispose();
            }
        });
    }

    String scriptName() {
        return name;
    }

    // ------------------------------------------------------------------ actions

    private void save() {
        saveNow();
    }

    private boolean saveNow() {
        try {
            lab.storage().save(name, editor.getText());
            dirty = false;
            setTitle("bbnors Script Lab — " + name);
            statusBar.setText("Saved.");
            onSaved.run();
            return true;
        } catch (IOException e) {
            statusBar.setText("Save failed: " + e.getMessage());
            return false;
        }
    }

    private void check() {
        statusBar.setText("Compiling…");
        lab.compile(name, editor.getText()).thenAccept(r -> SwingUtilities.invokeLater(() -> show(r, false)));
    }

    private void run() {
        statusBar.setText("Saving, compiling…");
        String src = editor.getText();
        lab.saveCompileRun(name, src, r -> SwingUtilities.invokeLater(() -> {
            dirty = false;
            setTitle("bbnors Script Lab — " + name);
            onSaved.run();
            show(r, true);
        }));
    }

    private void togglePause() {
        lab.togglePause();
    }

    private void show(ScriptCompiler.Result r, boolean started) {
        problems.clear();
        r.problems().forEach(problems::addElement);
        if (r.success()) {
            statusBar.setForeground(new Color(60, 160, 60));
            statusBar.setText("Compiled in " + r.millis() + " ms" + (started ? " — started '" + r.scriptName() + "'" : " — no errors")
                    + (r.problems().isEmpty() ? "" : " (" + r.problems().size() + " warnings)"));
        } else {
            statusBar.setForeground(Color.RED);
            statusBar.setText(r.errors().size() + " error(s) — not started");
            r.errors().stream().filter(p -> p.line() > 0).findFirst().ifPresent(p -> goToLine((int) p.line()));
        }
    }

    void goToLine(int line) {
        Element root = editor.getDocument().getDefaultRootElement();
        int idx = Math.max(0, Math.min(root.getElementCount() - 1, line - 1));
        editor.setCaretPosition(root.getElement(idx).getStartOffset());
        editor.requestFocusInWindow();
        try {
            Rectangle r = editor.modelToView2D(editor.getCaretPosition()).getBounds();
            editor.scrollRectToVisible(r);
        } catch (BadLocationException ignored) {
            // line vanished while jumping: ignore
        }
    }

    private void markDirty() {
        if (!dirty) {
            dirty = true;
            setTitle("bbnors Script Lab — " + name + " *");
        }
    }

    private static JButton button(String text, String tip, Runnable r) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.addActionListener(e -> r.run());
        return b;
    }

    private static void bind(JComponent c, KeyStroke ks, String key, Runnable r) {
        c.getInputMap().put(ks, key);
        c.getActionMap().put(key, new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                r.run();
            }
        });
    }

    /** Line-number gutter for the editor. */
    private static final class LineNumbers extends JComponent {
        private static final long serialVersionUID = 1L;
        private final JTextArea area;

        LineNumbers(JTextArea area) {
            this.area = area;
            setFont(area.getFont());
            setBackground(new Color(40, 40, 40));
            setForeground(new Color(120, 120, 120));
            area.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { revalidate(); repaint(); }
                @Override public void removeUpdate(DocumentEvent e) { revalidate(); repaint(); }
                @Override public void changedUpdate(DocumentEvent e) { }
            });
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            int lines = area.getLineCount();
            return new Dimension(fm.stringWidth(Integer.toString(Math.max(99, lines))) + 12, area.getHeight());
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(getBackground());
            Rectangle clip = g.getClipBounds();
            g.fillRect(clip.x, clip.y, clip.width, clip.height);
            g.setColor(getForeground());
            FontMetrics fm = g.getFontMetrics(getFont());
            int lh = fm.getHeight();
            int first = Math.max(0, clip.y / lh);
            int last = Math.min(area.getLineCount(), (clip.y + clip.height) / lh + 1);
            int top = area.getInsets().top;
            for (int i = first; i < last; i++) {
                String n = Integer.toString(i + 1);
                g.drawString(n, getWidth() - fm.stringWidth(n) - 6, top + i * lh + fm.getAscent());
            }
        }
    }
}
