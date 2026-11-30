package org.bbnors.api.actions;

import org.bbnors.api.model.Entity;
import org.bbnors.api.model.Tile;

import java.util.List;

/**
 * Everything the overlays and panel need, captured atomically. Published by
 * {@link ActionTracker} after every change; reading it never blocks.
 *
 * @param active    executing actions, outermost first (the last one is what is happening now)
 * @param queued    planned actions not started yet, in execution order
 * @param recent    the most recently finished actions, newest first
 * @param target    the entity the framework is acting on right now, or null
 * @param destination where the framework is walking to right now, or null
 * @param lastError the newest failure message (cleared when a new top-level action starts)
 */
public record ActionSnapshot(long version, List<ActionView> active, List<ActionView> queued, List<ActionView> recent,
                             Entity target, String targetName, Tile destination, String destinationName,
                             String lastError) {

    public static final ActionSnapshot EMPTY = new ActionSnapshot(0, List.of(), List.of(), List.of(), null, null, null, null, null);

    /** The innermost executing action, or null. */
    public ActionView current() {
        return active.isEmpty() ? null : active.get(active.size() - 1);
    }
}
