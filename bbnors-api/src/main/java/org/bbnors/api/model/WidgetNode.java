package org.bbnors.api.model;

import org.bbnors.core.geom.Rect;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * One interface component and its children, as read from the client in a single pass. Unlike
 * {@link Widget} (one component addressed by group/child), a node carries everything needed to
 * inspect an interface you have never seen before: ids, parent, children, text, name, actions,
 * item, visibility and screen bounds.
 *
 * @param id           packed component id {@code group << 16 | child}
 * @param index        position among the parent's dynamic children, or -1 for a static component
 * @param parentId     packed id of the parent component, or -1 for an interface root
 * @param type         component type (0 layer, 3 rectangle, 4 text, 5 graphic, 6 model, ...)
 * @param text         raw text (may contain {@code <col>} / {@code <br>} tags; see {@link #plainText()})
 * @param name         raw name / op base (shops, Make-X products: {@code <col=ff9040>Iron bar</col>})
 * @param actions      right-click actions, tags stripped, empty entries removed
 * @param itemId       item shown, or -1
 * @param itemQuantity quantity shown with the item, or 0
 * @param spriteId     sprite shown, or -1
 * @param bounds       screen rect, or {@code null} if not laid out
 * @param hidden       hidden itself or through an ancestor
 * @param selfHidden   hidden itself
 * @param clickable    has actions or an op listener (the client will accept a click on it)
 * @param children     static children, then dynamic children, in client order
 */
public record WidgetNode(int id, int index, int parentId, int type, String text, String name, List<String> actions,
                         int itemId, int itemQuantity, int spriteId, Rect bounds, boolean hidden, boolean selfHidden,
                         boolean clickable, List<WidgetNode> children) {

    public static final int TYPE_LAYER = 0;
    public static final int TYPE_RECTANGLE = 3;
    public static final int TYPE_TEXT = 4;
    public static final int TYPE_GRAPHIC = 5;
    public static final int TYPE_MODEL = 6;

    public WidgetNode {
        text = text == null ? "" : text;
        name = name == null ? "" : name;
        actions = List.copyOf(actions);
        children = List.copyOf(children);
    }

    /** Packs a group and child into a component id. */
    public static int pack(int group, int child) {
        return (group << 16) | (child & 0xffff);
    }

    /** Interface group (the {@code InterfaceID} number). */
    public int group() {
        return id >>> 16;
    }

    /** Static child number within the group. Dynamic children share their parent's id; see {@link #index()}. */
    public int child() {
        return id & 0xffff;
    }

    public boolean dynamic() {
        return index >= 0;
    }

    /** Not hidden and laid out with a non-empty screen rect. */
    public boolean visible() {
        return !hidden && bounds != null && bounds.width() > 0 && bounds.height() > 0;
    }

    public String plainText() {
        return plain(text);
    }

    public String plainName() {
        return plain(name);
    }

    public boolean hasAction(String action) {
        return actions.stream().anyMatch(a -> a.equalsIgnoreCase(action));
    }

    /** All nodes below this one (not including it), depth-first in client order. */
    public List<WidgetNode> descendants() {
        List<WidgetNode> out = new ArrayList<>();
        for (WidgetNode c : children) c.walk(out::add);
        return out;
    }

    /** Visits this node, then every descendant, depth-first. */
    public void walk(Consumer<WidgetNode> visitor) {
        visitor.accept(this);
        for (WidgetNode c : children) c.walk(visitor);
    }

    /** "group:child" or "group:child[index]" for logs. */
    public String address() {
        return group() + ":" + child() + (dynamic() ? "[" + index + "]" : "");
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("WidgetNode[").append(address())
                .append(" id=0x").append(String.format("%08x", id)).append(" type=").append(type);
        if (!plainText().isEmpty()) sb.append(" text='").append(plainText()).append('\'');
        if (!plainName().isEmpty()) sb.append(" name='").append(plainName()).append('\'');
        if (!actions.isEmpty()) sb.append(" actions=").append(actions);
        if (itemId >= 0) sb.append(" item=").append(itemId).append('x').append(itemQuantity);
        if (selfHidden) sb.append(" hidden");
        else if (hidden) sb.append(" hidden(by parent)");
        if (bounds == null) sb.append(" no-bounds");
        if (clickable) sb.append(" clickable");
        if (!children.isEmpty()) sb.append(" children=").append(children.size());
        return sb.append(']').toString();
    }

    /** Strips {@code <...>} tags, turns {@code <br>} into a space and collapses whitespace. */
    public static String plain(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.replaceAll("(?i)<br>", " ").replaceAll("<[^>]+>", "").replace(' ', ' ').replaceAll("\\s+", " ").trim();
    }

    /** Builder for adapters, the simulator and tests. */
    public static Builder builder(int id) {
        return new Builder(id);
    }

    public static final class Builder {
        private final int id;
        private int index = -1;
        private int parentId = -1;
        private int type = TYPE_LAYER;
        private String text = "";
        private String name = "";
        private List<String> actions = List.of();
        private int itemId = -1;
        private int itemQuantity;
        private int spriteId = -1;
        private Rect bounds;
        private boolean parentHidden;
        private boolean selfHidden;
        private Boolean clickable;
        private final List<WidgetNode> children = new ArrayList<>();

        private Builder(int id) {
            this.id = id;
        }

        public Builder index(int v) { index = v; return this; }
        public Builder parentId(int v) { parentId = v; return this; }
        public Builder type(int v) { type = v; return this; }
        public Builder text(String v) { text = v; return this; }
        public Builder name(String v) { name = v; return this; }
        public Builder actions(List<String> v) { actions = v; return this; }
        public Builder item(int id, int quantity) { itemId = id; itemQuantity = quantity; return this; }
        public Builder spriteId(int v) { spriteId = v; return this; }
        public Builder bounds(Rect v) { bounds = v; return this; }
        /** Hidden itself. */
        public Builder hidden(boolean v) { selfHidden = v; return this; }
        /** Hidden through an ancestor. */
        public Builder hiddenByParent(boolean v) { parentHidden = v; return this; }
        public Builder clickable(boolean v) { clickable = v; return this; }
        public Builder child(WidgetNode c) { children.add(c); return this; }
        public Builder children(List<WidgetNode> c) { children.addAll(c); return this; }

        public WidgetNode build() {
            boolean click = clickable != null ? clickable : !actions.isEmpty();
            return new WidgetNode(id, index, parentId, type, text, name, actions, itemId, itemQuantity, spriteId, bounds,
                    selfHidden || parentHidden, selfHidden, click, children);
        }
    }
}
