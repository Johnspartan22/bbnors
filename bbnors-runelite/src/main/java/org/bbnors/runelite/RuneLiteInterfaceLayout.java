package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;

import org.bbnors.api.model.InterfaceLayout;
import org.bbnors.core.geom.Rect;

import java.awt.Rectangle;

/**
 * Reads interface geometry from the live widget tree, on the client thread.
 *
 * <p><b>What changed (2026-11-29) and why it broke before:</b>
 * <ul>
 *   <li>Every read goes through {@link ClientThreadBridge}. {@code client.getWidget} asserts the
 *       client thread; called from the script thread it threw {@code AssertionError}, which
 *       stops the script immediately. This was the main reason "bury bones", banking and walking
 *       failed.</li>
 *   <li>Inventory slots come from the actual item widgets (children of the inventory container),
 *       not a grid formula. The old formula added a +10/+8 px offset that is not in the client,
 *       so roughly one click in five landed in the gap between slots.</li>
 *   <li>While the bank is open, the normal inventory (149) is hidden and items are drawn in the
 *       bank's inventory panel (group 15). {@link #inventorySlot} now uses whichever is visible.</li>
 *   <li>Bank slots come from the bank item widgets and return {@code null} when scrolled out of
 *       view; {@link #bankScrollDirection} says which way to scroll.</li>
 *   <li>Close button, "View all items" tab and run orb are found by their action text, so they
 *       work in fixed and resizable modes without hard-coded coordinates.</li>
 *   <li>Minimap works in resizable mode: when the fixed-mode widget is hidden, the minimap is
 *       centred on the player's own minimap dot.</li>
 * </ul>
 */
final class RuneLiteInterfaceLayout implements InterfaceLayout {

    /** Bank-side inventory container: group 15 ("bankside"), child 3. */
    private static final int BANK_INVENTORY_CONTAINER = InterfaceID.Bankside.ITEMS;
    private static final int BANK_GROUP = 12;
    private static final int MINIMAP_ORBS_GROUP = 160;
    private static final Rect FALLBACK_VIEWPORT = new Rect(4, 4, 512, 334);

    private final Client client;
    private final ClientThreadBridge bridge;

    RuneLiteInterfaceLayout(Client client, ClientThreadBridge bridge) {
        this.client = client;
        this.bridge = bridge;
    }

    @Override
    public Rect viewport() {
        return bridge.call(() -> new Rect(client.getViewportXOffset(), client.getViewportYOffset(),
                client.getViewportWidth(), client.getViewportHeight()), FALLBACK_VIEWPORT);
    }

    @Override
    public Rect inventorySlot(int slot) {
        return bridge.call(() -> {
            for (int id : new int[]{BANK_INVENTORY_CONTAINER, InterfaceID.Inventory.ITEMS}) {
                Widget c = client.getWidget(id);
                if (c == null || c.isHidden()) continue;
                Widget item = child(c, slot);
                if (item != null && !item.isHidden()) {
                    return rect(item.getBounds());
                }
                // Container visible but children not built yet: standard 4-column grid, 42x36 pitch.
                Rectangle b = c.getBounds();
                return new Rect(b.x + (slot % 4) * 42, b.y + (slot / 4) * 36, 36, 32);
            }
            return null;
        }, null);
    }

    @Override
    public Rect bankSlot(int index) {
        return bridge.call(() -> {
            Widget c = client.getWidget(InterfaceID.Bankmain.ITEMS);
            if (c == null || c.isHidden()) return null;
            Widget item = child(c, index);
            if (item == null || item.isHidden()) return null;
            Rectangle area = c.getBounds();
            Rectangle r = item.getBounds();
            // Fully visible (not under the scroll edge)?
            if (r.y < area.y || r.y + r.height > area.y + area.height) return null;
            return rect(r);
        }, null);
    }

    @Override
    public int bankScrollDirection(int index) {
        return bridge.call(() -> {
            Widget c = client.getWidget(InterfaceID.Bankmain.ITEMS);
            if (c == null || c.isHidden()) return 0;
            Widget item = child(c, index);
            if (item == null || item.isHidden()) return 0;
            Rectangle area = c.getBounds();
            Rectangle r = item.getBounds();
            if (r.y < area.y) return -1;
            if (r.y + r.height > area.y + area.height) return 1;
            return 0;
        }, 0);
    }

    @Override
    public Rect bankItemsArea() {
        return bridge.call(() -> {
            Widget c = client.getWidget(InterfaceID.Bankmain.ITEMS);
            return c == null || c.isHidden() ? null : rect(c.getBounds());
        }, null);
    }

    @Override
    public Rect bankDepositInventory() {
        return bridge.call(() -> {
            // NOTE: do NOT use ComponentID.BANK_DEPOSIT_INVENTORY: in current RuneLite it points at
            // Bankmain.DEPOSITWORN (the "deposit worn items" button) and would bank your equipment.
            // Prefer the button whose action text says what it does; fall back to DEPOSITINV.
            Widget a = findByAction(BANK_GROUP, "Deposit inventory");
            if (a != null) return rect(a.getBounds());
            Widget w = client.getWidget(InterfaceID.Bankmain.DEPOSITINV);
            return w != null && !w.isHidden() ? rect(w.getBounds()) : null;
        }, null);
    }

    @Override
    public Rect bankClose() {
        return bridge.call(() -> {
            Widget w = findByAction(BANK_GROUP, "Close");
            return w != null ? rect(w.getBounds()) : null;
        }, null);
    }

    /** The "View all items" bank tab, or null. */
    Rect bankMainTab() {
        return bridge.call(() -> {
            Widget w = findByAction(BANK_GROUP, "View all items");
            return w != null ? rect(w.getBounds()) : null;
        }, null);
    }

    @Override
    public Rect runOrb() {
        return bridge.call(() -> {
            Widget w = findByAction(MINIMAP_ORBS_GROUP, "Toggle Run");
            return w != null ? rect(w.getBounds()) : null;
        }, null);
    }

    @Override
    public Rect minimap() {
        return bridge.call(() -> {
            Widget w = client.getWidget(InterfaceID.Toplevel.MINIMAP);
            if (w != null && !w.isHidden()) return rect(w.getBounds());
            // Resizable modes: centre a 140x140 box on the player's own minimap position.
            net.runelite.api.Player p = client.getLocalPlayer();
            if (p == null) return null;
            net.runelite.api.Point c = net.runelite.api.Perspective.localToMinimap(client, p.getLocalLocation());
            return c == null ? null : new Rect(c.getX() - 70, c.getY() - 70, 140, 140);
        }, null);
    }

    // ------------------------------------------------------------------ helpers (client thread)

    private static Rect rect(Rectangle r) {
        return new Rect(r.x, r.y, Math.max(0, r.width), Math.max(0, r.height));
    }

    /** Child widget for container slot {@code index} (dynamic children are indexed by slot). */
    private static Widget child(Widget container, int index) {
        Widget[] kids = container.getDynamicChildren();
        if (kids == null || kids.length == 0) kids = container.getChildren();
        if (kids == null || index < 0 || index >= kids.length) return null;
        return kids[index];
    }

    /** First visible widget in {@code group} (any depth) whose actions include {@code action}. */
    private Widget findByAction(int group, String action) {
        for (int childId = 0; childId < 100; childId++) {
            Widget root = client.getWidget(group, childId);
            if (root == null) continue;
            Widget hit = search(root, action, 0);
            if (hit != null) return hit;
        }
        return null;
    }

    private static Widget search(Widget w, String action, int depth) {
        if (w == null || w.isHidden() || depth > 4) return null;
        String[] acts = w.getActions();
        if (acts != null) {
            for (String a : acts) {
                if (a != null && RuneLiteMenuModel.stripTags(a).equalsIgnoreCase(action)) return w;
            }
        }
        for (Widget[] kids : new Widget[][]{w.getDynamicChildren(), w.getStaticChildren(), w.getNestedChildren()}) {
            if (kids == null) continue;
            for (Widget k : kids) {
                Widget hit = search(k, action, depth + 1);
                if (hit != null) return hit;
            }
        }
        return null;
    }
}
