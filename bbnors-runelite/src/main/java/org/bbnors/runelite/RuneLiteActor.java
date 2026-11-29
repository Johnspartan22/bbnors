package org.bbnors.runelite;

import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;

import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;

import java.awt.Shape;
import java.util.List;

/**
 * Base adapter for RuneLite {@link Actor} → bbnors {@link org.bbnors.api.model.Actor}.
 *
 * <p><b>Learning notes:</b> Both players and NPCs extend Actor in RuneLite, which provides
 * animation, movement, health, and world position. This base class handles the common
 * mappings; subclasses add entity-type-specific behaviour (NPC composition, player name, etc.).
 *
 * <p><b>Screen bounds:</b> RuneLite gives us a convex hull (java.awt.Shape) for each actor's
 * on-screen appearance. We convert it to an axis-aligned bounding box (Rect) because that's
 * what bbnors's mouse engine needs for click targeting.
 *
 * <p><b>Thread safety:</b> All RuneLite Actor getters ({@code getWorldLocation()},
 * {@code getAnimation()}, {@code getConvexHull()}, etc.) assert they must be called on the
 * client thread. This class eagerly caches ALL data at construction time, so it <b>must only
 * be constructed on the client thread</b> (e.g. during {@code snapshot()} in
 * {@link RuneLiteGameClient}). Once constructed, all getters return cached data and are safe
 * to call from any thread.
 */
abstract class RuneLiteActor implements org.bbnors.api.model.Actor {

    // Keep a reference for subclasses that need the raw actor (e.g. for identity checks)
    final Actor actor;

    // ---- eagerly cached at construction time (on the client thread) ----
    private final Tile cachedTile;
    private final int cachedAnimation;
    private final boolean cachedMoving;
    private final double cachedHealth;
    private final Rect cachedScreenBounds;

    /**
     * Eagerly reads all data from the RuneLite Actor. <b>Must be called on the client
     * thread</b> — every getter here touches obfuscated client state that asserts the
     * calling thread.
     */
    RuneLiteActor(Actor actor, Client client) {
        this.actor = actor;

        // tile — actor.getWorldLocation() asserts client thread
        WorldPoint wp = actor.getWorldLocation();
        this.cachedTile = wp != null ? new Tile(wp.getX(), wp.getY(), wp.getPlane()) : new Tile(0, 0, 0);

        // animation
        this.cachedAnimation = actor.getAnimation();

        // moving — compare pose vs idle pose animation
        this.cachedMoving = actor.getPoseAnimation() != actor.getIdlePoseAnimation();

        // health
        int ratio = actor.getHealthRatio();
        int scale = actor.getHealthScale();
        this.cachedHealth = (ratio == -1 || scale <= 0) ? -1 : (double) ratio / scale;

        // screen bounds — actor.getConvexHull() may also assert client thread
        Shape hull = actor.getConvexHull();
        if (hull != null) {
            java.awt.Rectangle r = hull.getBounds();
            this.cachedScreenBounds = new Rect(r.x, r.y, r.width, r.height);
        } else {
            this.cachedScreenBounds = null;
        }
    }

    @Override
    public Tile tile() {
        return cachedTile;
    }

    @Override
    public int animation() {
        return cachedAnimation;
    }

    @Override
    public boolean moving() {
        return cachedMoving;
    }

    @Override
    public double health() {
        return cachedHealth;
    }

    @Override
    public Rect screenBounds() {
        return cachedScreenBounds;
    }

    @Override
    public boolean valid() {
        // Subclasses may override for more specific checks
        return true;
    }
}
