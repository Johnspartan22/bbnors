package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.HashTable;
import net.runelite.api.widgets.Widget;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.WidgetNode;
import org.junit.Test;

import java.awt.Rectangle;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Tree reading against proxy-mocked RuneLite interfaces that reproduce the client's documented
 * shapes: sparse {@code getChildren()}, dynamic widgets sharing their parent's id, sub-interfaces
 * found through the component table's mount point. No live client.
 */
public class RuneLiteInterfacesTest {

    private static final int CHATBOX = 162, OPTIONS = 219, TOP = 161;

    /** Mutable fake widget; {@link #proxy()} exposes it as a RuneLite {@link Widget}. */
    private final class W {
        final int id;
        int parentId = -1;
        boolean selfHidden;
        String text = "";
        String[] actions;
        int clickMask;
        Object[] onOp;
        boolean dynamic;
        W[] sparse;            // getChildren()
        List<W> nested = List.of();
        Widget proxy;

        W(int id) {
            this.id = id;
            widgets.put(id, this);
        }

        Widget proxy() {
            if (proxy == null) {
                proxy = (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class}, (p, m, a) -> switch (m.getName()) {
                    case "getId" -> id;
                    case "getParentId" -> parentId;
                    case "getText" -> text;
                    case "getName" -> "";
                    case "getActions" -> actions;
                    case "getClickMask" -> clickMask;
                    case "getOnOpListener" -> onOp;
                    case "getType" -> 4;
                    case "getItemId", "getSpriteId" -> -1;
                    case "getItemQuantity" -> 0;
                    case "getBounds" -> new Rectangle(10, 10, 50, 12);
                    case "isSelfHidden" -> selfHidden;
                    case "isHidden" -> hiddenChain(this);
                    case "getChildren" -> sparse == null ? null : proxies(sparse);
                    case "getDynamicChildren" -> sparse == null ? new Widget[0] : compact(sparse);
                    // RuneLite resolves static children by parent id. A dynamic widget shares its
                    // parent's id, so this returns the PARENT's static children for it (the trap).
                    case "getStaticChildren" -> staticChildrenOf(id);
                    case "getNestedChildren" -> nested.stream().map(W::proxy).toArray(Widget[]::new);
                    case "hashCode" -> System.identityHashCode(p);
                    case "equals" -> p == a[0];
                    case "toString" -> "W" + Integer.toHexString(id);
                    default -> null;
                });
            }
            return proxy;
        }
    }

    private final Map<Integer, W> widgets = new HashMap<>();
    private final List<int[]> componentTable = new ArrayList<>();   // {groupId, mountId}
    private int topLevel = TOP;

    private boolean hiddenChain(W w) {
        for (W cur = w; cur != null; cur = cur.parentId == -1 ? null : widgets.get(cur.parentId)) {
            if (cur.selfHidden) return true;
        }
        return false;
    }

    private Widget[] staticChildrenOf(int id) {
        return widgets.values().stream().filter(c -> !c.dynamic && c.parentId == id)
                .sorted((x, y) -> Integer.compare(x.id, y.id)).map(W::proxy).toArray(Widget[]::new);
    }

    private static Widget[] proxies(W[] ws) {
        Widget[] out = new Widget[ws.length];
        for (int i = 0; i < ws.length; i++) out[i] = ws[i] == null ? null : ws[i].proxy();
        return out;
    }

    private static Widget[] compact(W[] ws) {
        return java.util.Arrays.stream(ws).filter(java.util.Objects::nonNull).map(W::proxy).toArray(Widget[]::new);
    }

    private W dynamicChild(W parent, String text) {
        W d = new W(parent.id);   // same id as the parent, like the client
        widgets.put(parent.id, parent); // keep the map keyed to the static parent
        d.dynamic = true;
        d.parentId = parent.id;
        d.text = text;
        return d;
    }

    @SuppressWarnings("unchecked")
    private Client client() {
        HashTable<net.runelite.api.WidgetNode> table = (HashTable<net.runelite.api.WidgetNode>) Proxy.newProxyInstance(
                HashTable.class.getClassLoader(), new Class<?>[]{HashTable.class}, (p, m, a) -> {
                    if (m.getName().equals("iterator")) {
                        List<net.runelite.api.WidgetNode> nodes = new ArrayList<>();
                        for (int[] e : componentTable) {
                            nodes.add((net.runelite.api.WidgetNode) Proxy.newProxyInstance(net.runelite.api.WidgetNode.class.getClassLoader(),
                                    new Class<?>[]{net.runelite.api.WidgetNode.class}, (p2, m2, a2) -> switch (m2.getName()) {
                                        case "getId" -> e[0];
                                        case "getHash" -> (long) e[1];
                                        default -> null;
                                    }));
                        }
                        Iterator<net.runelite.api.WidgetNode> it = nodes.iterator();
                        return it;
                    }
                    return null;
                });
        return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class}, (p, m, a) -> switch (m.getName()) {
            case "getTopLevelInterfaceId" -> topLevel;
            case "getWidgetRoots" -> widgets.values().stream().filter(w -> !w.dynamic && w.parentId == -1 && (w.id >>> 16) == topLevel)
                    .map(W::proxy).toArray(Widget[]::new);
            case "getComponentTable" -> table;
            case "getWidget" -> {
                int id = a.length == 2 ? ((int) a[0] << 16) | (int) a[1] : (int) a[0];
                W w = widgets.get(id);
                yield w == null ? null : w.proxy();
            }
            default -> null;
        });
    }

    private static int id(int group, int child) {
        return (group << 16) | child;
    }

    /** Options menu mounted inside the chatbox: root, a list layer with a sparse dynamic array. */
    private W optionsMenu() {
        W mount = new W(id(CHATBOX, 0x21));
        W root = new W(id(OPTIONS, 0));
        root.parentId = mount.id;
        mount.nested = List.of(root);
        W list = new W(id(OPTIONS, 1));
        list.parentId = root.id;
        W title = dynamicChild(list, "Select an Option");
        W a = dynamicChild(list, "Yes");
        W b = dynamicChild(list, "No");
        list.sparse = new W[]{title, null, a, b};   // gap at index 1
        componentTable.add(new int[]{OPTIONS, mount.id});
        return list;
    }

    @Test
    public void subInterfaceRootsComeFromItsMountPoint() {
        optionsMenu();
        RuneLiteInterfaces.Roots r = RuneLiteInterfaces.roots(client(), OPTIONS);
        assertEquals("mounted on 162:33", r.source());
        assertEquals(1, r.widgets().size());
    }

    @Test
    public void sparseDynamicChildrenKeepTheirRealIndex() {
        optionsMenu();
        InterfaceTree t = RuneLiteInterfaces.tree(client(), OPTIONS, 5);
        assertNotNull(t);
        List<WidgetNode> dyn = t.all().stream().filter(WidgetNode::dynamic).toList();
        assertEquals(List.of(0, 2, 3), dyn.stream().map(WidgetNode::index).toList());
        assertEquals("No", dyn.get(2).plainText());
    }

    @Test
    public void dynamicWidgetsAreLeavesNotCopiesOfTheirParent() {
        W list = optionsMenu();
        W staticSibling = new W(id(OPTIONS, 2));   // a static child of the list layer
        staticSibling.parentId = list.id;
        staticSibling.text = "static";
        InterfaceTree t = RuneLiteInterfaces.tree(client(), OPTIONS, 5);
        // root, list, 1 static child, 3 dynamic children; the dynamic ones must not re-list "static"
        assertEquals(6, t.all().size());
        assertEquals(1, t.all().stream().filter(n -> n.plainText().equals("static")).count());
        for (WidgetNode n : t.all()) {
            if (n.dynamic()) assertTrue(n.children().isEmpty());
        }
    }

    @Test
    public void topLevelRootsAndProbeFallback() {
        W root = new W(id(TOP, 0));
        W child = new W(id(TOP, 1));
        child.parentId = root.id;
        assertEquals("top-level roots", RuneLiteInterfaces.roots(client(), TOP).source());
        assertEquals(2, RuneLiteInterfaces.tree(client(), TOP, 1).all().size());

        topLevel = 999;   // not top-level and not in the component table: probe
        RuneLiteInterfaces.Roots r = RuneLiteInterfaces.roots(client(), TOP);
        assertEquals("probed (fallback)", r.source());
        assertEquals(1, r.widgets().size());
        assertNull(RuneLiteInterfaces.tree(client(), 777, 1));   // nothing loaded
    }

    @Test
    public void hiddenStateDistinguishesSelfFromAncestor() {
        W list = optionsMenu();
        widgets.get(id(OPTIONS, 0)).selfHidden = true;
        InterfaceTree t = RuneLiteInterfaces.tree(client(), OPTIONS, 1);
        WidgetNode root = t.roots().get(0);
        WidgetNode listNode = t.byId(list.id).orElseThrow();
        assertTrue(root.hidden() && root.selfHidden());
        assertTrue(listNode.hidden());
        assertFalse(listNode.selfHidden());
        assertFalse(listNode.visible());
    }

    @Test
    public void clickabilityHeuristic() {
        W w = new W(id(TOP, 5));
        assertFalse(RuneLiteInterfaces.clickable(List.of(), w.proxy()));
        w.clickMask = 1;                      // "continue" pause button
        assertTrue(RuneLiteInterfaces.clickable(List.of(), w.proxy()));
        w.clickMask = 1 << 17;                // drag only
        assertFalse(RuneLiteInterfaces.clickable(List.of(), w.proxy()));
        w.clickMask = 16 << 11;               // use-item target only
        assertFalse(RuneLiteInterfaces.clickable(List.of(), w.proxy()));
        w.onOp = new Object[]{1};
        assertTrue(RuneLiteInterfaces.clickable(List.of(), w.proxy()));
        assertTrue(RuneLiteInterfaces.clickable(List.of("Tan 1"), new W(id(TOP, 6)).proxy()));
    }

    @Test
    public void singleComponentReadDoesNotPickUpSiblings() {
        W list = optionsMenu();
        W other = new W(id(OPTIONS, 9));
        other.parentId = id(OPTIONS, 0);      // sibling of the list, not its child
        WidgetNode n = RuneLiteInterfaces.component(client(), list.id);
        assertNotNull(n);
        assertEquals(3, n.children().size());   // the three dynamic options only
        assertTrue(n.children().stream().allMatch(WidgetNode::dynamic));
        assertEquals(List.of("Select an Option", "Yes", "No"), n.children().stream().map(WidgetNode::plainText).toList());
    }

    @Test
    public void actionsDropNullsAndTags() {
        assertEquals(List.of("Tan 1", "Tan All"), RuneLiteInterfaces.actions(new String[]{"<col=ff9040>Tan 1</col>", null, "", "Tan All"}));
        assertEquals(List.of(), RuneLiteInterfaces.actions(null));
    }

    @Test
    public void reportFlagsStructureTheExactReadCannotReach() {
        optionsMenu();
        String ok = RuneLiteInterfaces.report(client(), java.util.Set.of(OPTIONS), 1);
        assertTrue(ok, ok.contains("mounted on 162:33") && ok.contains("statics=2") && ok.contains("dynamics=3") && ok.contains("OK"));

        W orphan = new W(id(OPTIONS, 5));          // parent id points nowhere in the tree
        orphan.parentId = id(OPTIONS, 40);
        String bad = RuneLiteInterfaces.report(client(), java.util.Set.of(OPTIONS), 1);
        assertTrue(bad, bad.contains("MISMATCH"));
    }
}
