package org.bbnors.api.game;

import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.WidgetNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * Fluent search over the components of one or more {@link InterfaceTree}s. Filters combine with
 * AND; matching is case-insensitive on tag-free text. Results keep client order.
 * <pre>{@code
 *   ctx.interfaces().query(KnownInterface.SHOP).itemId(1265).action("Buy 5").first();
 *   ctx.interfaces().queryOpen().textContains("Hard leather").clickable().first();
 *   ctx.interfaces().query(270).label("Iron bar").visible().first();
 * }</pre>
 * "Label" is what a player reads on the component (see {@link InterfaceTree#label}): its name,
 * its text, a child's text, or a text drawn inside its bounds.
 */
public final class WidgetQuery {

    private final List<InterfaceTree> trees;
    private final List<BiPredicate<InterfaceTree, WidgetNode>> filters = new ArrayList<>();

    public WidgetQuery(List<InterfaceTree> trees) {
        this.trees = List.copyOf(trees);
    }

    private WidgetQuery add(BiPredicate<InterfaceTree, WidgetNode> f) {
        filters.add(f);
        return this;
    }

    private WidgetQuery add(Predicate<WidgetNode> f) {
        return add((t, n) -> f.test(n));
    }

    // ---------------------------------------------------------------- filters

    public WidgetQuery group(int group) { return add(n -> n.group() == group); }

    /** Packed component id ({@code group << 16 | child}); dynamic children share it. */
    public WidgetQuery id(int packedId) { return add(n -> n.id() == packedId); }

    public WidgetQuery child(int child) { return add(n -> n.child() == child); }

    /** Dynamic child index (static components have -1). */
    public WidgetQuery index(int index) { return add(n -> n.index() == index); }

    /** Direct children of the component with this packed id. */
    public WidgetQuery parent(int packedId) { return add(n -> n.parentId() == packedId); }

    public WidgetQuery type(int type) { return add(n -> n.type() == type); }

    /** Exact text, any of {@code texts}. */
    public WidgetQuery text(String... texts) { return add(n -> equalsAny(n.plainText(), texts)); }

    public WidgetQuery textContains(String fragment) { return add(n -> containsIc(n.plainText(), fragment)); }

    /** Exact name (shops, Make-X products), any of {@code names}. */
    public WidgetQuery name(String... names) { return add(n -> equalsAny(n.plainName(), names)); }

    public WidgetQuery nameContains(String fragment) { return add(n -> containsIc(n.plainName(), fragment)); }

    /** Exact label (name, text, child text or text drawn inside it), any of {@code labels}. */
    public WidgetQuery label(String... labels) { return add((t, n) -> equalsAny(t.label(n), labels)); }

    public WidgetQuery labelContains(String fragment) { return add((t, n) -> containsIc(t.label(n), fragment)); }

    /** Offers this right-click action (any of {@code actions}). */
    public WidgetQuery action(String... actions) {
        return add(n -> n.actions().stream().anyMatch(a -> equalsAny(a, actions)));
    }

    public WidgetQuery actionContains(String fragment) {
        return add(n -> n.actions().stream().anyMatch(a -> containsIc(a, fragment)));
    }

    /** Shows one of these items. */
    public WidgetQuery itemId(int... ids) {
        return add(n -> Arrays.stream(ids).anyMatch(i -> i == n.itemId()));
    }

    public WidgetQuery hasItem() { return add(n -> n.itemId() >= 0); }

    public WidgetQuery spriteId(int spriteId) { return add(n -> n.spriteId() == spriteId); }

    /** Not hidden and laid out on screen. */
    public WidgetQuery visible() { return add(WidgetNode::visible); }

    /** Has actions or an op listener. */
    public WidgetQuery clickable() { return add(WidgetNode::clickable); }

    public WidgetQuery where(Predicate<WidgetNode> filter) { return add(filter); }

    /** Filter that also sees the tree (e.g. to resolve labels or neighbours). */
    public WidgetQuery where(BiPredicate<InterfaceTree, WidgetNode> filter) { return add(filter); }

    // ---------------------------------------------------------------- terminals

    public List<WidgetNode> list() {
        List<WidgetNode> out = new ArrayList<>();
        for (InterfaceTree t : trees) {
            for (WidgetNode n : t.all()) {
                if (matches(t, n)) out.add(n);
            }
        }
        return out;
    }

    public Optional<WidgetNode> first() {
        for (InterfaceTree t : trees) {
            for (WidgetNode n : t.all()) {
                if (matches(t, n)) return Optional.of(n);
            }
        }
        return Optional.empty();
    }

    public int count() {
        return list().size();
    }

    public boolean exists() {
        return first().isPresent();
    }

    /** Labels of the matches, for logs and error messages. */
    public List<String> labels() {
        List<String> out = new ArrayList<>();
        for (InterfaceTree t : trees) {
            for (WidgetNode n : t.all()) {
                if (matches(t, n)) out.add(t.label(n));
            }
        }
        return out;
    }

    /** The tree a node came from (for {@link InterfaceTree#label}). */
    public Optional<InterfaceTree> treeOf(WidgetNode n) {
        return trees.stream().filter(t -> t.group() == n.group()).findFirst();
    }

    private boolean matches(InterfaceTree t, WidgetNode n) {
        for (BiPredicate<InterfaceTree, WidgetNode> f : filters) {
            if (!f.test(t, n)) return false;
        }
        return true;
    }

    private static boolean equalsAny(String s, String... options) {
        for (String o : options) {
            if (o != null && WidgetNode.plain(o).equalsIgnoreCase(s)) return true;
        }
        return false;
    }

    private static boolean containsIc(String s, String fragment) {
        return fragment != null && s.toLowerCase().contains(WidgetNode.plain(fragment).toLowerCase());
    }
}
