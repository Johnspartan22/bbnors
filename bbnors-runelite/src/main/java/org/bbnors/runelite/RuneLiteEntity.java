package org.bbnors.runelite;

/**
 * Implemented by every adapter entity wrapper. {@link #raw()} is the underlying RuneLite object
 * (NPC, Player, TileObject, TileItem), used only as an identity key: the same in-game thing keeps
 * the same RuneLite object while it exists, so it links snapshots of one entity across ticks
 * ({@code GameClient.refresh}) and tells us when it is gone ({@code valid()}).
 * Never call methods on it from the script thread.
 */
interface RuneLiteEntity {
    Object raw();
}
