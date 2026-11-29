package org.bbnors.api.model;

import org.bbnors.core.geom.Rect;

/**
 * One right-click menu row.
 *
 * @param bounds screen area of the row when the menu is open; {@code null} for the hover entry
 */
public record MenuEntry(String action, String target, Rect bounds) {

    /**
     * Checks if this entry matches the given action and target.
     *
     * <p>Target matching uses {@code startsWith} because OSRS menu targets include
     * combat level suffixes (e.g. "Chicken  (level-1)") while entity names from
     * NPC composition are plain (e.g. "Chicken"). A strict equalsIgnoreCase would
     * never match.
     */
    public boolean matches(String action, String target) {
        return this.action.equalsIgnoreCase(action)
                && (target == null || this.target.toLowerCase().startsWith(target.toLowerCase()));
    }
}
