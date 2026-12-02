package org.bbnors.api.model;

import org.bbnors.core.geom.Rect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Every component of one open interface group, read in one pass on the client thread. Immutable:
 * it is a picture of the interface at {@link #tick()}; read it again after the interface changes.
 */
public final class InterfaceTree {

    private final int group;
    private final int tick;
    private final List<WidgetNode> roots;
    private final List<WidgetNode> all;

    public InterfaceTree(int group, int tick, List<WidgetNode> roots) {
        this.group = group;
        this.tick = tick;
        this.roots = List.copyOf(roots);
        List<WidgetNode> flat = new ArrayList<>();
        for (WidgetNode r : this.roots) r.walk(flat::add);
        this.all = Collections.unmodifiableList(flat);
    }

    public int group() { return group; }

    /** Game tick the tree was read on. */
    public int tick() { return tick; }

    /** Top-level components (parent outside this group). */
    public List<WidgetNode> roots() { return roots; }

    /** Every component, depth-first in client order (parents before children). */
    public List<WidgetNode> all() { return all; }

    /** Static component with this packed id (not its dynamic children). */
    public Optional<WidgetNode> byId(int packedId) {
        for (WidgetNode n : all) {
            if (n.id() == packedId && !n.dynamic()) return Optional.of(n);
        }
        return Optional.empty();
    }

    public Optional<WidgetNode> byChild(int child) {
        return byId(WidgetNode.pack(group, child));
    }

    /**
     * The text a player would read on {@code n}: its name, else its text, else the first text
     * among its descendants, else the first visible text component drawn inside its bounds
     * (labels are often siblings drawn over a button, e.g. the tanner's "Hard leather").
     */
    public String label(WidgetNode n) {
        if (!n.plainName().isEmpty()) return n.plainName();
        if (!n.plainText().isEmpty()) return n.plainText();
        for (WidgetNode d : n.descendants()) {
            if (!d.hidden() && !d.plainText().isEmpty()) return d.plainText();
        }
        Rect b = n.bounds();
        if (b != null && n.visible()) {
            for (WidgetNode o : all) {
                if (o == n || !o.visible() || o.plainText().isEmpty()) continue;
                if (b.contains(o.bounds().center())) return o.plainText();
            }
        }
        return "";
    }

    @Override
    public String toString() {
        return "InterfaceTree[group=" + group + " tick=" + tick + " components=" + all.size() + "]";
    }

    /** Multi-line dump for logs and debugging ("what is on this interface?"). */
    public String dump() {
        StringBuilder sb = new StringBuilder(toString()).append('\n');
        for (WidgetNode r : roots) dump(r, 1, sb);
        return sb.toString();
    }

    private static void dump(WidgetNode n, int depth, StringBuilder sb) {
        sb.append("  ".repeat(depth)).append(n).append('\n');
        for (WidgetNode c : n.children()) dump(c, depth + 1, sb);
    }
}
