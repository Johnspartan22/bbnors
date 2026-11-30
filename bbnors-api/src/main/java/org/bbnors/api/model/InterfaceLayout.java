package org.bbnors.api.model;

import org.bbnors.core.geom.Rect;

/**
 * Screen geometry of the interface regions the managers click on.
 *
 * <p>Methods may return {@code null} when the region is not currently visible (e.g. a bank slot
 * that is scrolled out of view). Callers must handle that.
 */
public interface InterfaceLayout {

    Rect viewport();

    /**
     * Screen rect of inventory slot {@code slot}. While the bank (or deposit box) is open, this is
     * the slot in the bank's own inventory panel, which is where the items are drawn then.
     */
    Rect inventorySlot(int slot);

    /** Screen rect of bank slot {@code index}, or {@code null} if it is scrolled out of view. */
    Rect bankSlot(int index);

    Rect bankDepositInventory();

    Rect bankClose();

    Rect minimap();

    /** Visible area of the bank item grid (where to scroll), or {@code null} if unknown. */
    default Rect bankItemsArea() {
        return null;
    }

    /** Run orb next to the minimap, or {@code null} if unknown. */
    default Rect runOrb() {
        return null;
    }

    /**
     * For a bank slot that exists but is not visible: -1 if it is above the visible area (scroll
     * up), +1 if below (scroll down), 0 if visible or unknown.
     */
    default int bankScrollDirection(int index) {
        return 0;
    }
}
