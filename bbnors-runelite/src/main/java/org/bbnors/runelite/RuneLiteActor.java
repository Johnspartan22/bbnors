package org.bbnors.runelite;

import net.runelite.api.Actor;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;

import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;

import java.awt.Rectangle;
import java.awt.Shape;

/**
 * Base adapter for RuneLite {@link Actor} -> bbnors {@link org.bbnors.api.model.Actor}.
 *
 * <p><b>Thread safety:</b> all RuneLite Actor getters assert the client thread, so every value
 * is read once in the constructor, which <b>must</b> run on the client thread (inside
 * {@link RuneLiteGameClient#snapshot()}). Getters return the cached values.
 *
 * <p><b>2026-11-29:</b>
 * <ul>
 *   <li>{@link #valid()} is now live: it asks the game client whether this actor is still in the
 *       latest snapshot. It used to be frozen at {@code true}, so
 *       {@code waitUntil(() -> !npc.valid())} always ran to its full timeout (15 s in the chicken
 *       script — the "waits too long" problem).</li>
 *   <li>Screen bounds are a rectangle <i>inside</i> the convex hull (see {@link ShapeUtil}),
 *       clipped to the 3D viewport, instead of the hull's bounding box.</li>
 *   <li>Caches who the actor is interacting with, and whether it is dead.</li>
 * </ul>
 */
abstract class RuneLiteActor implements org.bbnors.api.model.Actor, RuneLiteEntity {

    final Actor actor;
    final RuneLiteGameClient gameClient;

    private final Tile cachedTile;
    private final int cachedAnimation;
    private final boolean cachedMoving;
    private final double cachedHealth;
    private final boolean cachedDead;
    private final boolean cachedInteracting;
    private final String cachedInteractingName;
    private final boolean cachedInteractingWithLocal;
    private final Shape hull;
    private final Rectangle viewport;
    private volatile Rect screenBounds;
    private volatile boolean boundsComputed;

    RuneLiteActor(Actor actor, Client client, RuneLiteGameClient gameClient, Rectangle viewport) {
        this.actor = actor;
        this.gameClient = gameClient;
        this.viewport = viewport;

        WorldPoint wp = actor.getWorldLocation();
        this.cachedTile = wp != null ? new Tile(wp.getX(), wp.getY(), wp.getPlane()) : new Tile(0, 0, 0);
        this.cachedAnimation = actor.getAnimation();
        this.cachedMoving = actor.getPoseAnimation() != actor.getIdlePoseAnimation();

        int ratio = actor.getHealthRatio();
        int scale = actor.getHealthScale();
        this.cachedHealth = (ratio == -1 || scale <= 0) ? -1 : (double) ratio / scale;
        this.cachedDead = actor.isDead() || (ratio == 0 && scale > 0);

        Actor target = actor.getInteracting();
        this.cachedInteracting = target != null;
        String tn = target != null ? target.getName() : null;
        this.cachedInteractingName = tn != null ? tn.replaceAll("<[^>]+>", "") : null;
        this.cachedInteractingWithLocal = target != null && target == client.getLocalPlayer();

        this.hull = actor.getConvexHull();
    }

    @Override
    public Object raw() {
        return actor;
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

    boolean deadNow() {
        return cachedDead;
    }

    boolean interactingWithLocal() {
        return cachedInteractingWithLocal;
    }

    @Override
    public boolean interacting() {
        return cachedInteracting;
    }

    @Override
    public String interactingName() {
        return cachedInteractingName;
    }

    @Override
    public Rect screenBounds() {
        if (!boundsComputed) {
            screenBounds = ShapeUtil.innerRect(hull, viewport);
            boundsComputed = true;
        }
        return screenBounds;
    }

    /** Live: true while this actor is in the latest snapshot. */
    @Override
    public boolean valid() {
        return gameClient.latest(actor) != null;
    }
}
