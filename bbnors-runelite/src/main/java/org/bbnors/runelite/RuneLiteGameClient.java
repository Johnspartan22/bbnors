package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.ItemContainer;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.widgets.ComponentID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;

import org.bbnors.api.model.CollisionMap;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.InterfaceLayout;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.MenuModel;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.core.geom.Vec2;
import org.bbnors.engine.camera.CameraModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Adapts RuneLite's {@link Client} to bbnors's {@link GameClient} interface.
 *
 * <p><b>Learning notes:</b> This is the central piece of the official-client adapter. Every
 * method maps one RuneLite API call (or a small group of them) to the contract that bbnors
 * scripts expect. The key insight is that the {@code GameClient} interface was designed to be
 * thin — it asks for snapshots of game state and doesn't care how they're obtained.
 *
 * <p><b>Thread safety:</b> Most RuneLite client getters are safe to call from any thread for
 * reads, but values can change between calls. Some methods — notably
 * {@code client.getItemContainer()} and {@code client.getWidget()} — assert they must be called
 * on the client thread. To avoid {@code AssertionError} from the script daemon thread, container
 * and widget data is pre-fetched during {@link #snapshot()} (called from {@code onGameTick()} on
 * the client thread) and stored in volatile fields. The accessor methods return this cached data,
 * which is safe to read from any thread.
 *
 * <p><b>What's here vs what's missing:</b> This covers the core contract (entities, containers,
 * basic interface, collision, camera). Extensions like skills, prayer, and chat are future work
 * via {@link #extension(Class)}.
 */
public final class RuneLiteGameClient implements GameClient {

    private final Client client;
    private final ItemManager itemManager;
    private final RuneLiteMenuModel menuModel;
    private final RuneLiteCollisionMap collisionMap;
    private final RuneLiteInterfaceLayout interfaceLayout;
    private final CameraModel cameraModel;

    // ---- client-thread snapshot fields (written by snapshot(), read by any thread) ----
    private volatile List<Item> snapshotInventory = Collections.emptyList();
    private volatile List<Item> snapshotEquipment = Collections.emptyList();
    private volatile List<Item> snapshotBank = Collections.emptyList();
    private volatile boolean snapshotBankOpen = false;

    // Entity snapshots — built on the client thread so all wrappers eagerly cache
    // their data (tile, animation, screenBounds, etc.) without hitting assertions.
    private volatile Player snapshotLocalPlayer;
    private volatile List<Npc> snapshotNpcs = Collections.emptyList();
    private volatile List<Player> snapshotPlayers = Collections.emptyList();
    private volatile List<GameObject> snapshotObjects = Collections.emptyList();
    private volatile List<GroundItem> snapshotGroundItems = Collections.emptyList();

    public RuneLiteGameClient(Client client, ItemManager itemManager) {
        this.client = client;
        this.itemManager = itemManager;
        this.menuModel = new RuneLiteMenuModel(client);
        this.collisionMap = new RuneLiteCollisionMap(client);
        this.interfaceLayout = new RuneLiteInterfaceLayout(client);
        this.cameraModel = new RuneLiteCameraModel(client);
    }

    // ------------------------------------------------------------------ session

    /**
     * Learning: RuneLite's GameState enum has LOGGED_IN, LOADING, LOGIN_SCREEN, etc.
     * We only report true when the player is fully in the game world.
     */
    @Override
    public boolean loggedIn() {
        return client.getGameState() == GameState.LOGGED_IN;
    }

    /**
     * Learning: The tick counter increases by 1 every 600ms game tick. RuneLite exposes it
     * directly. bbnors uses this for per-tick caching in GameState and for tick-based waits.
     */
    @Override
    public int tick() {
        return client.getTickCount();
    }

    // ------------------------------------------------------------------ entities

    /**
     * Returns the local player snapshot built on the last game tick.
     * Safe to call from any thread — returns a fully-cached wrapper.
     */
    @Override
    public Player localPlayer() {
        return snapshotLocalPlayer;
    }

    /**
     * Returns the NPC list snapshot built on the last game tick.
     * Safe to call from any thread — all wrappers have pre-cached data.
     */
    @Override
    public List<Npc> npcs() {
        return snapshotNpcs;
    }

    /**
     * Returns the player list snapshot built on the last game tick.
     * Safe to call from any thread — all wrappers have pre-cached data.
     */
    @Override
    public List<Player> players() {
        return snapshotPlayers;
    }

    /**
     * Returns the game objects snapshot built on the last game tick.
     * Safe to call from any thread — all wrappers have pre-cached data.
     */
    @Override
    public List<GameObject> objects() {
        return snapshotObjects;
    }

    /**
     * Returns the ground items snapshot built on the last game tick.
     * Safe to call from any thread — all wrappers have pre-cached data.
     */
    @Override
    public List<GroundItem> groundItems() {
        return snapshotGroundItems;
    }

    // ------------------------------------------------------------------ client-thread snapshot

    /**
     * Pre-fetches all client-thread-only data. <b>Must be called on the client thread</b>
     * (e.g. from {@code onGameTick()}). The data is stored in volatile fields and served
     * to the script daemon thread by the accessor methods below.
     *
     * <p>This avoids the {@code AssertionError: must be called on client thread} that occurs
     * when RuneLite obfuscated methods ({@code getWorldLocation()}, {@code getItemContainer()},
     * {@code getConvexHull()}, etc.) are called from the script's daemon thread.
     *
     * <p>All entity wrapper classes (RuneLiteActor, RuneLiteNpc, RuneLitePlayer, etc.) eagerly
     * cache their data at construction time, so constructing them here on the client thread
     * is what makes the whole pattern safe.
     */
    @SuppressWarnings("deprecation")
    public void snapshot() {
        // ---- containers ----
        snapshotInventory = containerToItems(InventoryID.INVENTORY);
        snapshotEquipment = containerToItems(InventoryID.EQUIPMENT);

        Widget bankWidget = client.getWidget(ComponentID.BANK_CONTAINER);
        snapshotBankOpen = bankWidget != null && !bankWidget.isHidden();
        if (snapshotBankOpen) {
            snapshotBank = containerToItems(InventoryID.BANK);
        } else {
            snapshotBank = Collections.emptyList();
        }

        // ---- entities (constructors eagerly cache tile, animation, screenBounds, etc.) ----
        net.runelite.api.Player lp = client.getLocalPlayer();
        snapshotLocalPlayer = lp != null ? new RuneLitePlayer(lp, client) : null;

        WorldView wv = client.getTopLevelWorldView();
        if (wv != null) {
            // NPCs
            List<Npc> npcList = new ArrayList<>();
            for (net.runelite.api.NPC n : wv.npcs()) {
                if (n != null) {
                    try {
                        npcList.add(new RuneLiteNpc(n, client));
                    } catch (Exception ignored) {
                        // Skip NPCs that throw during data read (e.g. during loading)
                    }
                }
            }
            snapshotNpcs = npcList;

            // Players
            List<Player> playerList = new ArrayList<>();
            for (net.runelite.api.Player p : wv.players()) {
                if (p != null) {
                    try {
                        playerList.add(new RuneLitePlayer(p, client));
                    } catch (Exception ignored) {
                    }
                }
            }
            snapshotPlayers = playerList;

            // Game objects
            List<GameObject> objectList = new ArrayList<>();
            Scene scene = wv.getScene();
            if (scene != null) {
                Tile[][][] tiles = scene.getTiles();
                if (tiles != null) {
                    int plane = wv.getPlane();
                    if (plane >= 0 && plane < tiles.length && tiles[plane] != null) {
                        for (Tile[] row : tiles[plane]) {
                            if (row == null) continue;
                            for (Tile tile : row) {
                                if (tile == null) continue;
                                net.runelite.api.GameObject[] gameObjects = tile.getGameObjects();
                                if (gameObjects != null) {
                                    for (net.runelite.api.GameObject go : gameObjects) {
                                        if (go != null) {
                                            try {
                                                objectList.add(new RuneLiteGameObject(go, client));
                                            } catch (Exception ignored) {
                                            }
                                        }
                                    }
                                }
                                net.runelite.api.WallObject wall = tile.getWallObject();
                                if (wall != null) {
                                    try {
                                        objectList.add(new RuneLiteGameObject(wall, client));
                                    } catch (Exception ignored) {
                                    }
                                }
                                net.runelite.api.DecorativeObject deco = tile.getDecorativeObject();
                                if (deco != null) {
                                    try {
                                        objectList.add(new RuneLiteGameObject(deco, client));
                                    } catch (Exception ignored) {
                                    }
                                }
                                net.runelite.api.GroundObject ground = tile.getGroundObject();
                                if (ground != null) {
                                    try {
                                        objectList.add(new RuneLiteGameObject(ground, client));
                                    } catch (Exception ignored) {
                                    }
                                }
                            }
                        }
                    }
                }
            }
            snapshotObjects = objectList;

            // Ground items
            List<GroundItem> groundItemList = new ArrayList<>();
            if (scene != null) {
                Tile[][][] tiles = scene.getTiles();
                if (tiles != null) {
                    int plane = wv.getPlane();
                    if (plane >= 0 && plane < tiles.length && tiles[plane] != null) {
                        for (Tile[] row : tiles[plane]) {
                            if (row == null) continue;
                            for (Tile tile : row) {
                                if (tile == null) continue;
                                List<TileItem> items = tile.getGroundItems();
                                if (items != null) {
                                    for (TileItem ti : items) {
                                        if (ti != null) {
                                            try {
                                                groundItemList.add(
                                                        new RuneLiteGroundItem(ti, tile, client, itemManager));
                                            } catch (Exception ignored) {
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            snapshotGroundItems = groundItemList;
        } else {
            snapshotNpcs = Collections.emptyList();
            snapshotPlayers = Collections.emptyList();
            snapshotObjects = Collections.emptyList();
            snapshotGroundItems = Collections.emptyList();
        }
    }

    // ------------------------------------------------------------------ containers

    /**
     * Returns the inventory snapshot taken on the last game tick.
     * Safe to call from any thread.
     */
    @Override
    public List<Item> inventory() {
        return snapshotInventory;
    }

    @Override
    public int inventoryCapacity() {
        return 28;
    }

    /**
     * Returns the equipment snapshot taken on the last game tick.
     * Safe to call from any thread.
     */
    @Override
    public List<Item> equipment() {
        return snapshotEquipment;
    }

    /**
     * Returns whether the bank was open on the last game tick.
     * Safe to call from any thread.
     */
    @Override
    public boolean bankOpen() {
        return snapshotBankOpen;
    }

    /**
     * Returns the bank contents snapshot taken on the last game tick.
     * Safe to call from any thread.
     */
    @Override
    public List<Item> bank() {
        return snapshotBank;
    }

    // InventoryID enum is deprecated but its raw int values aren't published in the javadoc.
    // Using the enum via getItemContainer(InventoryID) still works; migrate to raw int IDs
    // (via getItemContainer(int)) once the values are confirmed.
    @SuppressWarnings("deprecation")
    private List<Item> containerToItems(InventoryID id) {
        ItemContainer container = client.getItemContainer(id);
        if (container == null) return Collections.emptyList();
        net.runelite.api.Item[] raw = container.getItems();
        if (raw == null) return Collections.emptyList();
        List<Item> out = new ArrayList<>();
        for (int slot = 0; slot < raw.length; slot++) {
            net.runelite.api.Item ri = raw[slot];
            if (ri != null && ri.getId() != -1 && ri.getId() != 0) {
                net.runelite.api.ItemComposition comp = itemManager.getItemComposition(ri.getId());
                String name = comp != null && comp.getName() != null ? comp.getName() : "Unknown";
                List<String> actions;
                if (comp != null && comp.getInventoryActions() != null) {
                    List<String> a = new ArrayList<>();
                    for (String act : comp.getInventoryActions()) {
                        if (act != null) a.add(act);
                    }
                    actions = a;
                } else {
                    actions = List.of();
                }
                out.add(new Item(ri.getId(), name, ri.getQuantity(), slot, actions));
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ interface

    /**
     * Learning: OSRS's interface system uses (group, child) pairs to identify widgets.
     * RuneLite exposes them directly. We wrap the RuneLite Widget into bbnors's Widget record.
     */
    @Override
    public Optional<org.bbnors.api.model.Widget> widget(int group, int child) {
        Widget w = client.getWidget(group, child);
        if (w == null || w.isHidden()) {
            return Optional.empty();
        }
        return Optional.of(new org.bbnors.api.model.Widget(
                group, child,
                w.getText() != null ? w.getText() : "",
                new org.bbnors.core.geom.Rect(
                        w.getCanvasLocation().getX(),
                        w.getCanvasLocation().getY(),
                        w.getWidth(),
                        w.getHeight()),
                !w.isHidden(),
                w.getActions() != null ? List.of(w.getActions()) : List.of()
        ));
    }

    @Override
    public MenuModel menu() {
        return menuModel;
    }

    @Override
    public InterfaceLayout layout() {
        return interfaceLayout;
    }

    // ------------------------------------------------------------------ world

    @Override
    public CollisionMap collision() {
        return collisionMap;
    }

    @Override
    public CameraModel camera() {
        return cameraModel;
    }

    /**
     * Learning: Converting a world tile to a screen pixel requires two steps in RuneLite:
     * 1. WorldPoint → LocalPoint (scene-relative coordinates) via WorldView
     * 2. LocalPoint → canvas point via Perspective.localToCanvas()
     * This is one of the trickiest parts of the adapter because OSRS uses a 3D projection.
     *
     * <p>LocalPoint.fromWorld(WorldView, WorldPoint) replaces the deprecated
     * fromWorld(Client, WorldPoint).
     */
    @Override
    public Vec2 tileToScreen(org.bbnors.api.model.Tile tile) {
        WorldView wv = client.getTopLevelWorldView();
        if (wv == null) return null;
        WorldPoint wp = new WorldPoint(tile.x(), tile.y(), tile.plane());
        LocalPoint lp = LocalPoint.fromWorld(wv, wp);
        if (lp == null) return null;
        net.runelite.api.Point canvas = net.runelite.api.Perspective.localToCanvas(
                client, lp, wv.getPlane());
        return canvas != null ? new Vec2(canvas.getX(), canvas.getY()) : null;
    }

    /**
     * Learning: Minimap projection is simpler than the viewport — it's a top-down rotated view.
     * RuneLite has Perspective.localToMinimap() for this.
     */
    @Override
    public Vec2 tileToMinimap(org.bbnors.api.model.Tile tile) {
        WorldView wv = client.getTopLevelWorldView();
        if (wv == null) return null;
        WorldPoint wp = new WorldPoint(tile.x(), tile.y(), tile.plane());
        LocalPoint lp = LocalPoint.fromWorld(wv, wp);
        if (lp == null) return null;
        net.runelite.api.Point mm = net.runelite.api.Perspective.localToMinimap(
                client, lp);
        return mm != null ? new Vec2(mm.getX(), mm.getY()) : null;
    }
}
