package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.ObjectComposition;
import net.runelite.api.TileObject;
import net.runelite.api.coords.WorldPoint;

import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;

import java.awt.Rectangle;
import java.awt.Shape;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Adapts a RuneLite {@link TileObject} (game object, wall, decoration, ground object).
 * Constructed on the client thread only.
 *
 * <p><b>2026-11-29:</b>
 * <ul>
 *   <li>{@link #valid()} is live. When a tree is chopped down the game replaces it with a new
 *       "Tree stump" object, so the old tree's RuneLite object disappears from the scene and
 *       {@code valid()} turns false. Doors work the same way when opened.</li>
 *   <li>Screen bounds are a rectangle inside the clickbox (not its bounding box), so clicks land
 *       on the trunk/leaves instead of the grass next to the tree.</li>
 *   <li>The clickbox is only computed for objects that have at least one action (others can't be
 *       interacted with), which keeps the per-tick snapshot cheap.</li>
 * </ul>
 */
final class RuneLiteGameObject implements GameObject, RuneLiteEntity {

    private final TileObject obj;
    private final RuneLiteGameClient gameClient;
    private final int cachedId;
    private final String cachedName;
    private final Tile cachedTile;
    private final org.bbnors.api.model.Area cachedFootprint;
    private final List<String> cachedActions;
    private final Shape clickbox;
    private final Rectangle viewport;
    private volatile Rect screenBounds;
    private volatile boolean boundsComputed;

    RuneLiteGameObject(TileObject obj, Client client, RuneLiteGameClient gameClient, Rectangle viewport) {
        this.obj = obj;
        this.gameClient = gameClient;
        this.viewport = viewport;
        this.cachedId = obj.getId();

        WorldPoint wp = obj.getWorldLocation();
        this.cachedTile = wp != null ? new Tile(wp.getX(), wp.getY(), wp.getPlane()) : new Tile(0, 0, 0);
        this.cachedFootprint = footprintOf(obj, client, cachedTile);

        ObjectComposition comp = client.getObjectDefinition(obj.getId());
        ObjectComposition impostor = null;
        if (comp != null && comp.getImpostorIds() != null) {
            impostor = comp.getImpostor();
        }
        ObjectComposition eff = impostor != null ? impostor : comp;
        String name = eff != null ? eff.getName() : null;
        if ((name == null || name.equals("null")) && comp != null) name = comp.getName();
        this.cachedName = name != null && !name.equals("null") ? name : "Unknown";

        List<String> out = new ArrayList<>();
        if (eff != null && eff.getActions() != null) {
            for (String a : eff.getActions()) {
                if (a != null) out.add(a);
            }
        }
        this.cachedActions = Collections.unmodifiableList(out);
        this.clickbox = out.isEmpty() ? null : obj.getClickbox();
    }

    @Override
    public Object raw() {
        return obj;
    }

    @Override
    public int id() {
        return cachedId;
    }

    @Override
    public String name() {
        return cachedName;
    }

    @Override
    public Tile tile() {
        return cachedTile;
    }

    @Override
    public List<String> actions() {
        return cachedActions;
    }

    @Override
    public org.bbnors.api.model.Area footprint() {
        return cachedFootprint;
    }

    /**
     * Tiles covered: for a {@link net.runelite.api.GameObject} its scene min location and size
     * (a 2×2 tree covers four tiles; its world location is not necessarily its south-west
     * corner); walls, decorations and ground objects cover their own tile.
     */
    static org.bbnors.api.model.Area footprintOf(TileObject obj, Client client, Tile tile) {
        if (obj instanceof net.runelite.api.GameObject go) {
            net.runelite.api.Point min = go.getSceneMinLocation();
            net.runelite.api.WorldView wv = client.getTopLevelWorldView();
            int sx = Math.max(1, go.sizeX()), sy = Math.max(1, go.sizeY());
            if (min != null && wv != null) {
                int x = wv.getBaseX() + min.getX(), y = wv.getBaseY() + min.getY();
                return new org.bbnors.api.model.Area(x, y, x + sx - 1, y + sy - 1, tile.plane());
            }
        }
        return new org.bbnors.api.model.Area(tile.x(), tile.y(), tile.x(), tile.y(), tile.plane());
    }

    @Override
    public Rect screenBounds() {
        if (!boundsComputed) {
            screenBounds = ShapeUtil.innerRect(clickbox, viewport);
            boundsComputed = true;
        }
        return screenBounds;
    }

    /** Live: true while this exact object is still in the scene. */
    @Override
    public boolean valid() {
        return gameClient.latest(obj) != null;
    }
}
