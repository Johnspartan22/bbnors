package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.ObjectComposition;
import net.runelite.api.TileObject;
import net.runelite.api.coords.WorldPoint;

import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;

import java.awt.Shape;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Adapts a RuneLite {@link TileObject} to bbnors's {@link GameObject}.
 *
 * <p><b>Learning notes:</b> OSRS has four types of scene objects, all implementing TileObject:
 * <ul>
 *   <li>{@code GameObject} — standard objects: trees, rocks, bank booths, furnaces</li>
 *   <li>{@code WallObject} — walls and doors</li>
 *   <li>{@code DecorativeObject} — wall decorations (torches, curtains)</li>
 *   <li>{@code GroundObject} — floor decorations (flowers, floor tiles)</li>
 * </ul>
 * Their definition data (name, actions) comes from an ObjectComposition loaded from the game
 * cache. Some objects transform based on game state (e.g., a tree becoming a stump or a door
 * opening), handled by getImpostor().
 *
 * <p><b>Thread safety:</b> All data is eagerly cached at construction time. Must only be
 * constructed on the client thread (during {@link RuneLiteGameClient#snapshot()}).
 */
final class RuneLiteGameObject implements GameObject {

    private final int cachedId;
    private final String cachedName;
    private final Tile cachedTile;
    private final List<String> cachedActions;
    private final Rect cachedScreenBounds;

    RuneLiteGameObject(TileObject obj, Client client) {
        this.cachedId = obj.getId();

        // tile — obj.getWorldLocation() may assert client thread
        WorldPoint wp = obj.getWorldLocation();
        this.cachedTile = wp != null ? new Tile(wp.getX(), wp.getY(), wp.getPlane()) : new Tile(0, 0, 0);

        // name & actions from composition
        ObjectComposition comp = client.getObjectDefinition(obj.getId());
        if (comp != null) {
            ObjectComposition impostor = comp.getImpostor();
            // name
            String resolvedName = null;
            if (impostor != null) {
                String iName = impostor.getName();
                if (iName != null && !iName.equals("null")) resolvedName = iName;
            }
            if (resolvedName == null) {
                String cName = comp.getName();
                if (cName != null && !cName.equals("null")) resolvedName = cName;
            }
            this.cachedName = resolvedName != null ? resolvedName : "Unknown";

            // actions
            String[] raw = impostor != null ? impostor.getActions() : comp.getActions();
            if (raw != null) {
                List<String> out = new ArrayList<>();
                for (String a : raw) {
                    if (a != null) out.add(a);
                }
                this.cachedActions = Collections.unmodifiableList(out);
            } else {
                this.cachedActions = Collections.emptyList();
            }
        } else {
            this.cachedName = "Unknown";
            this.cachedActions = Collections.emptyList();
        }

        // screen bounds — obj.getClickbox() may assert client thread
        Shape clickbox = obj.getClickbox();
        if (clickbox != null) {
            java.awt.Rectangle r = clickbox.getBounds();
            this.cachedScreenBounds = new Rect(r.x, r.y, r.width, r.height);
        } else {
            this.cachedScreenBounds = null;
        }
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
    public Rect screenBounds() {
        return cachedScreenBounds;
    }

    @Override
    public boolean valid() {
        return true; // Scene objects persist while loaded
    }
}
