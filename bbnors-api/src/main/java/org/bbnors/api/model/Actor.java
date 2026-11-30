package org.bbnors.api.model;

/**
 * A moving character (player or NPC).
 *
 * <p><b>Snapshot note:</b> on the RuneLite adapter an Actor object is a snapshot taken on one game
 * tick. {@link #animation()}, {@link #moving()} etc. never change on that object. To watch a value
 * change, re-read it each poll: {@code ctx.player().animation()} (fresh player every tick), or
 * {@code ctx.client().refresh(npc)} for an NPC you are holding on to. {@link #valid()} is the
 * exception: it is always live.
 */
public interface Actor extends Entity {

    /** Current animation id, or -1 when not animating. */
    int animation();

    boolean moving();

    /** Health as a fraction in [0,1], or -1 if no health bar is showing. */
    default double health() {
        return -1;
    }

    /** True while an animation is playing (chopping, swinging, burying, ...). DreamBot's {@code isAnimating()}. */
    default boolean animating() {
        return animation() != -1;
    }

    /**
     * Not animating and not moving <i>on this tick</i>. Careful: in combat the player's animation
     * drops back to -1 between swings, so a single idle tick does not mean "done". Use
     * {@code ctx.game().idleTicks()} / {@code ctx.waitUntilIdle(...)} for a debounced check.
     */
    default boolean idle() {
        return animation() == -1 && !moving();
    }

    /** True if this actor is targeting someone/something (attacking, talking, following). */
    default boolean interacting() {
        return false;
    }

    /** Name of the actor this one is interacting with, or {@code null}. */
    default String interactingName() {
        return null;
    }

    /**
     * Rough "in combat" check: interacting with something, or a health bar is visible
     * (OSRS only shows health bars on actors that were recently hit).
     */
    default boolean inCombat() {
        return interacting() || health() >= 0;
    }
}
