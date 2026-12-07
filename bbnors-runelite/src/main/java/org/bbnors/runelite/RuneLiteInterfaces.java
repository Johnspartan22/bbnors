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
import java.util.HashSet;
import java.util.List;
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
            case DEPOSIT_BOX -> InterfaceID.BANK_DEPOSITBOX;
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
    //
    // Structure comes from the client itself, not from probing ids:
    //   roots     the top-level interface: client.getWidgetRoots(); a sub-interface: the component
    //             it is mounted on (component-table key) -> getNestedChildren()
    //   statics   Widget.getStaticChildren() (RuneLite's own parent-id lookup)
    //   dynamics  Widget.getChildren(): the SPARSE array, so a child's position is its real index
    //             (getDynamicChildren() may be compacted). Dynamic widgets are leaves: they share
    //             their parent's id, so asking them for static children returns the parent's.
    // Probing child ids is only a fallback for finding roots, and is reported as such.

    /** Where a tree's roots came from (for diagnostics). */
    record Roots(List<Widget> widgets, String source) { }

    /** Every component of {@code group}, or null if it is not loaded. Client thread. */
    static InterfaceTree tree(Client client, int group, int tick) {
        Roots roots = roots(client, group);
        if (roots.widgets().isEmpty()) return null;
        Set<Integer> seen = new HashSet<>();
        List<WidgetNode> rootNodes = new ArrayList<>();
        for (Widget r : roots.widgets()) rootNodes.add(node(r, -1, r.getParentId(), seen, 0));
        return new InterfaceTree(group, tick, rootNodes);
    }

    /** One static component and its descendants, or null if it does not exist. Client thread. */
    static WidgetNode component(Client client, int packedId) {
        Widget w = client.getWidget(packedId);
        if (w == null) return null;
        return node(w, -1, w.getParentId(), new HashSet<>(), 0);
    }

    /** Roots of {@code group}: exact when the client says where it is mounted, else probed. Client thread. */
    static Roots roots(Client client, int group) {
        if (client.getTopLevelInterfaceId() == group) {
            List<Widget> r = inGroup(client.getWidgetRoots(), group);
            if (!r.isEmpty()) return new Roots(r, "top-level roots");
        }
        HashTable<net.runelite.api.WidgetNode> table = client.getComponentTable();
        if (table != null) {
            for (net.runelite.api.WidgetNode n : table) {
                if (n.getId() != group) continue;
                int mountId = (int) n.getHash();
                Widget mount = client.getWidget(mountId);
                if (mount == null) continue;
                List<Widget> r = inGroup(mount.getNestedChildren(), group);
                if (!r.isEmpty()) {
                    return new Roots(r, "mounted on " + (mountId >>> 16) + ":" + (mountId & 0xffff));
                }
            }
        }
        return new Roots(probeRoots(client, group), "probed (fallback)");
    }

    /** Fallback: statics found by probing child ids (gaps tolerated); roots are those whose parent is outside the group. */
    private static List<Widget> probeRoots(Client client, int group) {
        List<Widget> roots = new ArrayList<>();
        int misses = 0;
        for (int child = 0; child < MAX_CHILDREN && misses < 16; child++) {
            Widget w = client.getWidget(group, child);
            if (w == null) {
                misses++;
                continue;
            }
            misses = 0;
            int parent = w.getParentId();
            if (parent == -1 || (parent >>> 16) != group) roots.add(w);
        }
        return roots;
    }

    /**
     * One line per group for the adapter diagnostic: where the roots came from, how many static and
     * dynamic components the exact read found, and how many statics id-probing would have found.
     * A mismatch means the client's structure differs from what the API assumes: report it.
     * Client thread.
     */
    static String report(Client client, Set<Integer> groups, int tick) {
        StringBuilder sb = new StringBuilder();
        for (int g : new java.util.TreeSet<>(groups)) {
            Roots r = roots(client, g);
            InterfaceTree t = r.widgets().isEmpty() ? null : tree(client, g, tick);
            long statics = t == null ? 0 : t.all().stream().filter(n -> !n.dynamic()).count();
            long dynamics = t == null ? 0 : t.all().size() - statics;
            int probed = probeStaticCount(client, g);
            sb.append(String.format("  group %-4d %-22s statics=%-4d dynamics=%-4d probe=%-4d %s%n", g, r.source(), statics, dynamics,
                    probed, probed == statics ? "OK" : "MISMATCH (send this line)"));
        }
        return sb.toString();
    }

    private static int probeStaticCount(Client client, int group) {
        int n = 0, misses = 0;
        for (int child = 0; child < MAX_CHILDREN && misses < 16; child++) {
            if (client.getWidget(group, child) == null) {
                misses++;
            } else {
                misses = 0;
                n++;
            }
        }
        return n;
    }

    private static List<Widget> inGroup(Widget[] ws, int group) {
        List<Widget> out = new ArrayList<>();
        if (ws == null) return out;
        for (Widget w : ws) {
            if (w != null && (w.getId() >>> 16) == group) out.add(w);
        }
        return out;
    }

    /**
     * @param index dynamic child index, or -1 for a static component
     * @param seen  static ids already built in this read (guards against cycles / double visits)
     */
    private static WidgetNode node(Widget w, int index, int parentId, Set<Integer> seen, int depth) {
        List<WidgetNode> children = new ArrayList<>();
        boolean isStatic = index < 0;
        if (isStatic && seen.add(w.getId()) && depth < 64) {
            for (Widget c : array(w.getStaticChildren())) {
                children.add(node(c, -1, w.getId(), seen, depth + 1));
            }
            Widget[] dyn = w.getChildren();   // sparse: position == child index
            if (dyn != null) {
                for (int i = 0; i < dyn.length; i++) {
                    if (dyn[i] != null) children.add(node(dyn[i], i, w.getId(), seen, depth + 1));
                }
            }
        }
        List<String> actions = actions(w.getActions());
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
                .clickable(clickable(actions, w))
                .children(children)
                .build();
    }

    /**
     * Whether the client acts on a click here: listed actions, an if3 op listener, or a click-mask
     * bit 0..10 ("continue" pause button and transmitted ops 1..10). Drag and use-target bits do not
     * count. Heuristic: verify unfamiliar interfaces with the diagnostic dump.
     */
    static boolean clickable(List<String> actions, Widget w) {
        return !actions.isEmpty() || w.getOnOpListener() != null || (w.getClickMask() & CLICK_BITS) != 0;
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
