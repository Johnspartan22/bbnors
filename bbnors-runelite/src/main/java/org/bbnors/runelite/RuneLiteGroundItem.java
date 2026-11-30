package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.TileItem;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.game.ItemManager;

import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;

import java.awt.Rectangle;
import java.util.List;

/**
 * Adapts a RuneLite {@link TileItem}. Constructed on the client thread only.
 *
 * <p>{@link #valid()} is live: false once the item is picked up (by anyone) or despawns, so
 * {@code waitUntil(() -> !item.valid())} returns as soon as the pickup happens instead of running
 * into its timeout.
 */
final class RuneLiteGroundItem implements GroundItem, RuneLiteEntity {

    private final TileItem item;
    private final RuneLiteGameClient gameClient;
    private final int cachedId;
    private final String cachedName;
    private final Tile cachedTile;
    private final Rect cachedScreenBounds;
    private final int cachedQuantity;

    RuneLiteGroundItem(TileItem item, net.runelite.api.Tile tile, Client client, ItemManager itemManager,
                       RuneLiteGameClient gameClient, Rectangle viewport) {
        this.item = item;
        this.gameClient = gameClient;
        this.cachedId = item.getId();
        this.cachedQuantity = item.getQuantity();

        ItemComposition comp = itemManager.getItemComposition(item.getId());
        this.cachedName = comp != null && comp.getName() != null ? comp.getName() : "Unknown";

        WorldPoint wp = tile.getWorldLocation();
        this.cachedTile = wp != null ? new Tile(wp.getX(), wp.getY(), wp.getPlane()) : new Tile(0, 0, 0);

        Rect bounds = null;
        LocalPoint lp = tile.getLocalLocation();
        if (lp != null) {
            int plane = wp != null ? wp.getPlane() : 0;
            net.runelite.api.Point canvas = net.runelite.api.Perspective.localToCanvas(client, lp, plane);
            if (canvas != null && (viewport == null || viewport.contains(canvas.getX(), canvas.getY()))) {
                // Items are drawn on the floor around the tile centre: a small target there.
                bounds = new Rect(canvas.getX() - 6, canvas.getY() - 5, 12, 10);
            }
        }
        this.cachedScreenBounds = bounds;
    }

    @Override
    public Object raw() {
        return item;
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
        return List.of("Take", "Examine");
    }

    @Override
    public Rect screenBounds() {
        return cachedScreenBounds;
    }

    @Override
    public int quantity() {
        return cachedQuantity;
    }

    /** Live: true while the item is still on the ground. */
    @Override
    public boolean valid() {
        return gameClient.latest(item) != null;
    }
}
