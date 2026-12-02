package org.bbnors.api.model;

import java.util.List;

/**
 * An item stack in a container (inventory, bank, equipment).
 *
 * @param slot      container slot index
 * @param noted     a bank note (e.g. noted "Iron ore"); same name as the unnoted item, different id
 * @param stackable many of this item share one slot (coins, runes, notes, arrows)
 */
public record Item(int id, String name, int quantity, int slot, List<String> actions, boolean noted, boolean stackable) {

    public Item {
        actions = List.copyOf(actions);
    }

    /** Pre-2026-12 constructor: not noted, not stackable. Kept so existing callers compile unchanged. */
    public Item(int id, String name, int quantity, int slot, List<String> actions) {
        this(id, name, quantity, slot, actions, false, false);
    }

    public boolean hasAction(String action) {
        return actions.stream().anyMatch(a -> a.equalsIgnoreCase(action));
    }
}
