package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.HashTable;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.KnownComponent;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.core.geom.Rect;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads RuneLite widgets into the API's immutable {@link WidgetNode} trees, and maps
 * {@link KnownInterface}/{@link KnownComponent} to {@code gameval.InterfaceID} constants.
 * <b>Every read method must run on the client thread</b> (callers go through
 * {@link ClientThreadBridge} or run inside {@code onGameTick}).
 */
final class RuneLiteInterfaces {

    /** Safety cap on static components per group (real interfaces have a few hundred at most). */
    private static final int MAX_CHILDREN = 4096;
    /** Click-mask bits 0..10: "continue" (pause button) and ops 1..10. Any set bit means the client takes clicks. */
    private static final int CLICK_BITS = 0x7FF;

    private RuneLiteInterfaces() {
    }

    // ------------------------------------------------------------------ semantic ids

    static int group(KnownInterface kind) {
        return switch (kind) {
            case DIALOGUE_NPC -> InterfaceID.CHAT_LEFT;
            case DIALOGUE_PLAYER -> InterfaceID.CHAT_RIGHT;
            case DIALOGUE_OPTIONS -> InterfaceID.CHATMENU;
            case DIALOGUE_SPRITE -> InterfaceID.OBJECTBOX;
            case DIALOGUE_DOUBLE_SPRITE -> InterfaceID.OBJECTBOX_DOUBLE;
            case DIALOGUE_MESSAGE -> InterfaceID.MESSAGEBOX;
            case LEVEL_UP -> InterfaceID.LEVELUP_DISPLAY;
            case CHATBOX -> InterfaceID.CHATBOX;
            case MAKE_X -> InterfaceID.SKILLMULTI;
            case SMITHING -> InterfaceID.SMITHING;
            case TANNING -> InterfaceID.TANNER;
            case SHOP -> InterfaceID.SHOPMAIN;
            case BANK -> InterfaceID.BANKMAIN;
            case INVENTORY -> InterfaceID.INVENTORY;
        };
    }

    static int component(KnownComponent c) {
        return switch (c) {
            case NPC_NAME -> InterfaceID.ChatLeft.NAME;
            case NPC_TEXT -> InterfaceID.ChatLeft.TEXT;
            case NPC_CONTINUE -> InterfaceID.ChatLeft.CONTINUE;
            case PLAYER_NAME -> InterfaceID.ChatRight.NAME;
            case PLAYER_TEXT -> InterfaceID.ChatRight.TEXT;
            case PLAYER_CONTINUE -> InterfaceID.ChatRight.CONTINUE;
            case OPTIONS_LIST -> InterfaceID.Chatmenu.OPTIONS;
            case SPRITE_TEXT -> InterfaceID.Objectbox.TEXT;
            case DOUBLE_SPRITE_TEXT -> InterfaceID.ObjectboxDouble.TEXT;
            case MESSAGE_TEXT -> InterfaceID.Messagebox.TEXT;
            case MESSAGE_CONTINUE -> InterfaceID.Messagebox.CONTINUE;
            case LEVEL_UP_TEXT -> InterfaceID.LevelupDisplay.TEXT1;
            case LEVEL_UP_CONTINUE -> InterfaceID.LevelupDisplay.CONTINUE;
            // Same components RuneLite's own ComponentID uses for the chatbox prompt:
            // CHATBOX_CONTAINER = MES_LAYER, CHATBOX_TITLE = MES_TEXT, CHATBOX_FULL_INPUT = MES_TEXT2.
            case INPUT_LAYER -> InterfaceID.Chatbox.MES_LAYER;
            case INPUT_PROMPT -> InterfaceID.Chatbox.MES_TEXT;
            case INPUT_TEXT -> InterfaceID.Chatbox.MES_TEXT2;
        };
    }

    // ------------------------------------------------------------------ open groups

    /** Top-level interface plus every sub-interface in the component table. Client thread. */
    static Set<Integer> openGroups(Client client) {
        Set<Integer> s = new HashSet<>();
        int top = client.getTopLevelInterfaceId();
        if (top >= 0) s.add(top);
        HashTable<net.runelite.api.WidgetNode> table = client.getComponentTable();
        if (table != null) {
            for (net.runelite.api.WidgetNode n : table) {
                s.add(n.getId());
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ trees

    /** Every component of {@code group}, or null if it is not loaded. Client thread. */
    static InterfaceTree tree(Client client, int group, int tick) {
        List<Widget> statics = new ArrayList<>();
        int misses = 0;
        for (int child = 0; child < MAX_CHILDREN && misses < 16; child++) {
            Widget w = client.getWidget(group, child);
            if (w == null) {
                misses++;   // tolerate gaps; 16 in a row means the end of the group
                continue;
            }
            misses = 0;
            statics.add(w);
        }
        if (statics.isEmpty()) return null;
        Map<Integer, List<Widget>> kids = new HashMap<>();
        List<Widget> roots = new ArrayList<>();
        for (Widget w : statics) {
            int parent = w.getParentId();
            if (parent != -1 && (parent >>> 16) == group) {
                kids.computeIfAbsent(parent, k -> new ArrayList<>()).add(w);
            } else {
                roots.add(w);
            }
        }
        List<WidgetNode> rootNodes = new ArrayList<>();
        for (Widget r : roots) rootNodes.add(node(r, -1, r.getParentId(), kids, 0));
        return new InterfaceTree(group, tick, rootNodes);
    }

    /** One component and its descendants, or null if it does not exist. Client thread. */
    static WidgetNode component(Client client, int packedId) {
        Widget w = client.getWidget(packedId);
        if (w == null) return null;
        return node(w, -1, w.getParentId(), null, 0);
    }

    /**
     * @param kids static children by parent id (a whole-group read), or null to ask the widget
     *             for its static children (a single-component read)
     */
    private static WidgetNode node(Widget w, int index, int parentId, Map<Integer, List<Widget>> kids, int depth) {
        List<WidgetNode> children = new ArrayList<>();
        if (depth < 64) {
            List<Widget> stat = kids != null ? kids.getOrDefault(w.getId(), List.of()) : array(w.getStaticChildren());
            for (Widget c : stat) children.add(node(c, -1, w.getId(), kids, depth + 1));
            Widget[] dyn = w.getDynamicChildren();
            if (dyn != null) {
                for (int i = 0; i < dyn.length; i++) {
                    if (dyn[i] != null) children.add(node(dyn[i], i, w.getId(), null, depth + 1));
                }
            }
        }
        List<String> actions = actions(w.getActions());
        boolean clickable = !actions.isEmpty() || w.getOnOpListener() != null || (w.getClickMask() & CLICK_BITS) != 0;
        return WidgetNode.builder(w.getId())
                .index(index)
                .parentId(parentId)
                .type(w.getType())
                .text(w.getText())
                .name(w.getName())
                .actions(actions)
                .item(w.getItemId(), w.getItemQuantity())
                .spriteId(w.getSpriteId())
                .bounds(rect(w.getBounds()))
                .hidden(w.isSelfHidden())
                .hiddenByParent(w.isHidden() && !w.isSelfHidden())
                .clickable(clickable)
                .children(children)
                .build();
    }

    private static List<Widget> array(Widget[] a) {
        if (a == null) return List.of();
        List<Widget> out = new ArrayList<>(a.length);
        for (Widget w : a) if (w != null) out.add(w);
        return out;
    }

    static List<String> actions(String[] raw) {
        if (raw == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String a : raw) {
            if (a != null && !a.isEmpty()) out.add(a.replaceAll("<[^>]+>", ""));
        }
        return out;
    }

    private static Rect rect(Rectangle b) {
        return b == null ? null : new Rect(b.x, b.y, b.width, b.height);
    }
}
