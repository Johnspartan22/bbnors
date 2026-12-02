package org.bbnors.api.sim;

import org.bbnors.api.model.WidgetNode;
import org.bbnors.core.geom.Rect;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Mutable interface component of the simulator. Converted to immutable {@link WidgetNode}s for
 * the API, the same shape the RuneLite adapter produces: static components keyed by
 * (group, child), dynamic children with an index, parent ids, hidden propagation.
 */
final class SimWidget {

    final int group;
    final int child;
    final int index;
    int type = WidgetNode.TYPE_LAYER;
    String text = "";
    String name = "";
    int itemId = -1;
    int itemQuantity;
    Rect bounds;
    boolean hidden;
    /** Right-click actions in menu order, each with what it does. */
    final Map<String, Runnable> ops = new LinkedHashMap<>();
    /** Left click on a component without actions (continue, option rows, quantity buttons). */
    Runnable onClick;
    /** Menu text for {@link #onClick} ("Continue", "Select"...). */
    String clickVerb = "Continue";
    final List<SimWidget> children = new ArrayList<>();

    SimWidget(int group, int child) {
        this(group, child, -1);
    }

    SimWidget(int group, int child, int index) {
        this.group = group;
        this.child = child;
        this.index = index;
    }

    int id() {
        return WidgetNode.pack(group, child);
    }

    SimWidget text(String t) { text = t; type = WidgetNode.TYPE_TEXT; return this; }
    SimWidget name(String n) { name = n; return this; }
    SimWidget bounds(Rect r) { bounds = r; return this; }
    SimWidget hidden(boolean h) { hidden = h; return this; }
    SimWidget item(int id, int qty) { itemId = id; itemQuantity = qty; type = WidgetNode.TYPE_GRAPHIC; return this; }
    SimWidget op(String action, Runnable r) { ops.put(action, r); return this; }
    SimWidget click(String verb, Runnable r) { clickVerb = verb; onClick = r; return this; }
    SimWidget add(SimWidget c) { children.add(c); return this; }

    boolean clickable() {
        return !ops.isEmpty() || onClick != null;
    }

    WidgetNode toNode(int parentId, boolean parentHidden) {
        List<WidgetNode> kids = new ArrayList<>();
        boolean h = hidden || parentHidden;
        for (SimWidget c : children) kids.add(c.toNode(id(), h));
        return WidgetNode.builder(id()).index(index).parentId(parentId).type(type).text(text).name(name)
                .actions(List.copyOf(ops.keySet())).item(itemId, itemQuantity).bounds(bounds)
                .hidden(hidden).hiddenByParent(parentHidden).clickable(clickable()).children(kids).build();
    }

    /** Topmost visible clickable component containing the point (later = drawn on top). */
    SimWidget hit(org.bbnors.core.geom.Vec2 p, boolean parentHidden) {
        boolean h = hidden || parentHidden;
        if (h) return null;
        SimWidget best = clickable() && bounds != null && bounds.contains(p) ? this : null;
        for (SimWidget c : children) {
            SimWidget x = c.hit(p, false);
            if (x != null) best = x;
        }
        return best;
    }
}
