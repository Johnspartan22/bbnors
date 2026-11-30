package org.bbnors.api.model;

/** Non-player character. */
public interface Npc extends Actor {

    /** Unique index of this NPC in the client's NPC table (stable while it exists), or -1 if unknown. */
    default int index() {
        return -1;
    }

    /** True once the NPC is dying (health bar empty / death animation). */
    default boolean dead() {
        return health() == 0;
    }

    /** True if this NPC is currently fighting/targeting the local player. */
    default boolean interactingWithMe() {
        return false;
    }
}
