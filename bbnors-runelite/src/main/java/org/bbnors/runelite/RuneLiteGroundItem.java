package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.TileItem;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.game.ItemManager;

import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;

import java.util.List;

/**
 * Adapts a RuneLite {@link TileItem} to bbnors's {@link GroundItem}.
 *
 * <p><b>Learning notes:</b> Ground items in OSRS are items lying on tiles. They can be
 * visible to everyone or only to the player who dropped them, depending on how long ago
 * they were dropped. RuneLite gives us the TileItem (ID, quantity) and the Tile it sits on.
 * We look up the item name from the cache via ItemManager.
 *
 * <p><b>Thread safety:</b> All data is eagerly cached at construction time. Must only be
 * constructed on the client thread (during {@link RuneLiteGameClient#snapshot()}).
 */
final class RuneLiteGroundItem implements GroundItem {

    private final int cachedId;
    private final String cachedName;
    private final Tile cachedTile;
    private final Rect cachedScreenBounds;
    private final int cachedQuantity;
    private final boolean cachedValid;

    RuneLiteGroundItem(TileItem item, net.runelite.api.Tile tile, Client client, ItemManager itemManager) {
        this.cachedId = item.getId();
        this.cachedQuantity = item.getQuantity();

        // name from cache
        ItemComposition comp = itemManager.getItemComposition(item.getId());
        this.cachedName = comp != null && comp.getName() != null ? comp.getName() : "Unknown";

        // tile — tile.getWorldLocation() may assert client thread
        WorldPoint wp = tile.getWorldLocation();
        this.cachedTile = wp != null ? new Tile(wp.getX(), wp.getY(), wp.getPlane()) : new Tile(0, 0, 0);

        // screen bounds — eagerly compute from tile position
        net.runelite.api.coords.LocalPoint lp = tile.getLocalLocation();
        if (lp != null) {
            int plane = wp != null ? wp.getPlane() : client.getPlane();
            net.runelite.api.Point canvas = net.runelite.api.Perspective.localToCanvas(
                    client, lp, plane);
            if (canvas != null) {
                this.cachedScreenBounds = new org.bbnors.core.geom.Rect(
                        canvas.getX() - 8, canvas.getY() - 6, 16, 12);
            } else {
                this.cachedScreenBounds = null;
            }
        } else {
            this.cachedScreenBounds = null;
        }

        // valid — check if the item is still on this tile
        List<TileItem> items = tile.getGroundItems();
        this.cachedValid = items != null && items.contains(item);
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

    @Override
    public boolean valid() {
        return cachedValid;
    }
}
