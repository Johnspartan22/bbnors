package org.bbnors.runelite;

import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.CollisionData;
import net.runelite.api.Constants;
import net.runelite.api.GameState;
import net.runelite.api.ItemContainer;
import net.runelite.api.Scene;
import net.runelite.api.Tile;
import net.runelite.api.TileItem;
import net.runelite.api.WorldView;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.CollisionMap;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.InterfaceLayout;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.KnownComponent;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.MenuModel;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.PlayerStats;
import org.bbnors.api.model.Skill;
import org.bbnors.core.geom.Vec2;
import org.bbnors.engine.camera.CameraModel;

import java.awt.Rectangle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Adapts RuneLite's {@link Client} to bbnors's {@link GameClient} interface.
 *
 * <h3>Threading model (read this first)</h3>
 * <ol>
 *   <li><b>World data</b> (entities, containers, collision, run energy) is captured once per game
 *       tick by {@link #snapshot()}, called from {@code onGameTick} on the client thread, and
 *       published through volatile fields. Scripts read the snapshot: consistent, and free.</li>
 *   <li><b>UI data</b> (menu, widgets, inventory/bank slot positions, minimap projection) must be
 *       current to the frame, so it is read on demand through {@link ClientThreadBridge}, which
 *       runs the read on the client thread and waits ~1 frame for it.</li>
 *   <li><b>Camera yaw/pitch</b> is refreshed every client frame by {@link #onClientTick()} so the
 *       camera controller can poll it in a tight loop without a round-trip.</li>
 * </ol>
 *
 * <h3>Entity identity / liveness</h3>
 * Every snapshot also builds an identity map from the raw RuneLite object (NPC, TileObject,
 * TileItem, Player) to its newest wrapper. That gives {@link #refresh(Entity)} (newest snapshot
 * of the same thing) and live {@code valid()} on every wrapper.
 *
 * <h3>Tick counter</h3>
 * {@link #tick()} returns the tick of the last <i>completed</i> snapshot, not
 * {@code client.getTickCount()}. The client increments its counter before {@code onGameTick}
 * fires; if the script read the new tick number before the snapshot was rebuilt, GameState
 * would cache the previous tick's lists for the whole new tick.
 */
public final class RuneLiteGameClient implements GameClient {

    private static final int VARP_RUN = 173;
    /** Poison/venom state (see {@link PlayerStats#poisonValue()}). */
    private static final int VARP_POISON = 102;
    /** Special attack energy x10 (0..1000). */
    private static final int VARP_SPECIAL = 300;
    /** Stamina effect active (Varbits.RUN_SLOWED_DEPLETION_ACTIVE). */
    private static final int VARBIT_STAMINA = 25;
    private static final int CHAT_LIMIT = 100;

    private final Client client;
    private final ItemManager itemManager;
    private final ClientThreadBridge bridge;
    private final RuneLiteMenuModel menuModel;
    private final RuneLiteCollisionMap collisionMap;
    private final RuneLiteInterfaceLayout interfaceLayout;
    private final RuneLiteCameraModel cameraModel;

    // ---- client-thread snapshot (built by snapshot(), published whole; read by any thread) ----
    /** One tick's world data. Replaced, never mutated: readers holding it see a single tick (Phase 4.1). */
    private volatile ClientSnapshot snap = ClientSnapshot.EMPTY;
    /** Loaded interface groups: rebuilt every tick and patched by WidgetLoaded/WidgetClosed in between. */
    private volatile Set<Integer> openGroups = Set.of();

    // ---- chat: written by onChatMessage (client thread), published as an immutable list ----
    private final ArrayDeque<ChatMessage> chatBuffer = new ArrayDeque<>();
    private long chatSeq;
    private volatile List<ChatMessage> chatSnapshot = List.of();

    /**
     * Item definitions by id, filled on first sight. Only touched inside {@link #snapshot()} (client
     * thread). Saves re-reading the composition and rebuilding the action list for every inventory,
     * equipment and bank item on every tick.
     */
    private final Map<Integer, ItemInfo> itemInfo = new HashMap<>();

    private record ItemInfo(String name, List<String> actions, boolean noted, boolean stackable) { }

    /** Collision flags and scene origin, copied each tick. */
    record SceneInfo(int baseX, int baseY, int plane, int[][][] flags) { }

    public RuneLiteGameClient(Client client, ItemManager itemManager, ClientThread clientThread) {
        this.client = client;
        this.itemManager = itemManager;
        this.bridge = new ClientThreadBridge(client, clientThread);
        this.menuModel = new RuneLiteMenuModel(client, bridge);
        this.collisionMap = new RuneLiteCollisionMap(this);
        this.interfaceLayout = new RuneLiteInterfaceLayout(client, bridge);
        this.cameraModel = new RuneLiteCameraModel();
    }

    ClientThreadBridge bridge() {
        return bridge;
    }

    SceneInfo sceneInfo() {
        return snap.scene();
    }

    /** The whole current snapshot: one tick's data, consistent with itself. */
    ClientSnapshot current() {
        return snap;
    }

    /** Newest wrapper for a raw RuneLite object, or null if it is no longer in the scene. */
    Entity latest(Object raw) {
        return snap.latest().get(raw);
    }

    // ------------------------------------------------------------------ session

    @Override
    public boolean loggedIn() {
        return client.getGameState() == GameState.LOGGED_IN;
    }

    @Override
    public int tick() {
        return snap.tick();
    }

    // ------------------------------------------------------------------ entities

    @Override
    public Player localPlayer() {
        return snap.localPlayer();
    }

    @Override
    public List<Npc> npcs() {
        return snap.npcs();
    }

    @Override
    public List<Player> players() {
        return snap.players();
    }

    @Override
    public List<GameObject> objects() {
        return snap.objects();
    }

    @Override
    public List<GroundItem> groundItems() {
        return snap.groundItems();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends Entity> T refresh(T e) {
        if (e instanceof RuneLiteEntity re) {
            Entity now = snap.latest().get(re.raw());
            if (now != null && now.getClass() == e.getClass()) {
                return (T) now;
            }
        }
        return e;
    }

    @Override
    public int idleTicks() {
        return snap.idleTicks();
    }

    @Override
    public int runEnergy() {
        return snap.runEnergy();
    }

    @Override
    public boolean runEnabled() {
        return snap.runEnabled();
    }

    @Override
    public org.bbnors.api.model.Tile walkDestination() {
        return snap.walkDestination();
    }

    @Override
    public boolean loaded(org.bbnors.api.model.Tile t) {
        SceneInfo s = snap.scene();
        if (s == null) return false;
        int sx = t.x() - s.baseX();
        int sy = t.y() - s.baseY();
        // Keep a small margin: the outermost tiles of the scene have unreliable collision data.
        return t.plane() >= 0 && t.plane() < s.flags().length
                && sx >= 2 && sy >= 2 && sx < Constants.SCENE_SIZE - 2 && sy < Constants.SCENE_SIZE - 2;
    }

    // ------------------------------------------------------------------ per-frame update

    /** Call from {@code onClientTick} (client thread, every frame). */
    public void onClientTick() {
        cameraModel.update(client.getCameraYaw(), client.getCameraPitch());
    }

    // ------------------------------------------------------------------ client-thread snapshot

    /**
     * Pre-fetches all client-thread-only world data. <b>Must be called on the client thread</b>
     * (from {@code onGameTick()}).
     */
    public void snapshot() {
        ClientSnapshot prev = snap;
        Rectangle viewport = new Rectangle(client.getViewportXOffset(), client.getViewportYOffset(),
                client.getViewportWidth(), client.getViewportHeight());
        Map<Object, Entity> live = new IdentityHashMap<>();
        // Everything is built into locals and published at the end in one write (Phase 4.1).

        // ---- containers ----
        List<Item> inventory = containerToItems(net.runelite.api.gameval.InventoryID.INV);
        List<Item> equipment = containerToItems(net.runelite.api.gameval.InventoryID.WORN);
        Widget bankWidget = client.getWidget(InterfaceID.Bankmain.UNIVERSE);
        boolean bankOpen = bankWidget != null && !bankWidget.isHidden();
        List<Item> bank = bankOpen ? containerToItems(net.runelite.api.gameval.InventoryID.BANK) : Collections.emptyList();

        // ---- run ----
        int runEnergy = client.getEnergy() / 100;
        boolean runEnabled = client.getVarpValue(VARP_RUN) == 1;

        // ---- local player ----
        net.runelite.api.Player lp = client.getLocalPlayer();
        RuneLitePlayer me = lp != null ? new RuneLitePlayer(lp, client, this, viewport) : null;

        // ---- stats (after run, which it includes) ----
        PlayerStats stats = readStats(lp, runEnergy, runEnabled);

        // ---- open interfaces (authoritative per-tick read; events patch it between ticks, so it is published on its own) ----
        openGroups = client.getGameState() == GameState.LOGGED_IN ? Set.copyOf(RuneLiteInterfaces.openGroups(client)) : Set.of();
        int idleTicks;
        if (me != null) {
            live.put(lp, me);
            idleTicks = me.idle() ? prev.idleTicks() + 1 : 0;
        } else {
            idleTicks = 0;
        }

        List<Npc> npcList = new ArrayList<>();
        List<Player> playerList = new ArrayList<>();
        List<GameObject> objectList = new ArrayList<>();
        List<GroundItem> groundItemList = new ArrayList<>();
        org.bbnors.api.model.Tile walkDestination = null;
        SceneInfo scene = prev.scene();
        WorldView wv = client.getTopLevelWorldView();
        if (wv != null) {
            // ---- walk destination flag ----
            LocalPoint dest = client.getLocalDestinationLocation();
            walkDestination = dest != null
                    ? new org.bbnors.api.model.Tile(wv.getBaseX() + dest.getSceneX(), wv.getBaseY() + dest.getSceneY(), wv.getPlane())
                    : null;

            // ---- collision (copied: the client mutates its arrays in place) ----
            CollisionData[] maps = wv.getCollisionMaps();
            int[][][] flags = new int[maps != null ? maps.length : 0][][];
            for (int p = 0; p < flags.length; p++) {
                int[][] src = maps[p] != null ? maps[p].getFlags() : null;
                if (src == null) {
                    flags[p] = new int[0][0];
                    continue;
                }
                flags[p] = new int[src.length][];
                for (int x = 0; x < src.length; x++) {
                    flags[p][x] = src[x].clone();
                }
            }
            scene = new SceneInfo(wv.getBaseX(), wv.getBaseY(), wv.getPlane(), flags);

            // ---- NPCs ----
            for (net.runelite.api.NPC n : wv.npcs()) {
                if (n == null) continue;
                try {
                    RuneLiteNpc w = new RuneLiteNpc(n, client, this, viewport);
                    npcList.add(w);
                    live.put(n, w);
                } catch (Exception ignored) {
                    // Skip NPCs that throw during data read (e.g. while loading)
                }
            }

            // ---- players ----
            for (net.runelite.api.Player p : wv.players()) {
                if (p == null) continue;
                try {
                    if (p == lp && me != null) {
                        playerList.add(me);
                    } else {
                        RuneLitePlayer w = new RuneLitePlayer(p, client, this, viewport);
                        playerList.add(w);
                        live.put(p, w);
                    }
                } catch (Exception ignored) {
                }
            }

            // ---- objects + ground items (current plane) ----
            Scene sc = wv.getScene();
            Tile[][][] tiles = sc != null ? sc.getTiles() : null;
            int plane = wv.getPlane();
            if (tiles != null && plane >= 0 && plane < tiles.length && tiles[plane] != null) {
                for (Tile[] row : tiles[plane]) {
                    if (row == null) continue;
                    for (Tile tile : row) {
                        if (tile == null) continue;
                        net.runelite.api.GameObject[] gos = tile.getGameObjects();
                        if (gos != null) {
                            for (net.runelite.api.GameObject go : gos) {
                                // Big objects (2x2 trees...) are listed on every tile they cover: keep one.
                                if (go != null && !live.containsKey(go)) addObject(go, viewport, objectList, live);
                            }
                        }
                        addObject(tile.getWallObject(), viewport, objectList, live);
                        addObject(tile.getDecorativeObject(), viewport, objectList, live);
                        addObject(tile.getGroundObject(), viewport, objectList, live);

                        List<TileItem> items = tile.getGroundItems();
                        if (items != null) {
                            for (TileItem ti : items) {
                                if (ti == null) continue;
                                try {
                                    RuneLiteGroundItem w = new RuneLiteGroundItem(ti, tile, client, itemManager, this, viewport);
                                    groundItemList.add(w);
                                    live.put(ti, w);
                                } catch (Exception ignored) {
                                }
                            }
                        }
                    }
                }
            }
        }

        // One volatile write: a reader sees all of this tick or none of it.
        snap = new ClientSnapshot(client.getTickCount(), inventory, equipment, bank, bankOpen, me, npcList, playerList,
                objectList, groundItemList, live, idleTicks, runEnergy, runEnabled, walkDestination, scene, stats);
    }

    private void addObject(net.runelite.api.TileObject o, Rectangle viewport, List<GameObject> out, Map<Object, Entity> live) {
        if (o == null) return;
        try {
            RuneLiteGameObject w = new RuneLiteGameObject(o, client, this, viewport);
            out.add(w);
            live.put(o, w);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ containers

    @Override
    public List<Item> inventory() {
        return snap.inventory();
    }

    @Override
    public int inventoryCapacity() {
        return 28;
    }

    @Override
    public List<Item> equipment() {
        return snap.equipment();
    }

    @Override
    public boolean bankOpen() {
        return snap.bankOpen();
    }

    @Override
    public List<Item> bank() {
        return snap.bank();
    }

    private List<Item> containerToItems(int id) {
        ItemContainer container = client.getItemContainer(id);
        if (container == null) return Collections.emptyList();
        net.runelite.api.Item[] raw = container.getItems();
        if (raw == null) return Collections.emptyList();
        List<Item> out = new ArrayList<>();
        for (int slot = 0; slot < raw.length; slot++) {
            net.runelite.api.Item ri = raw[slot];
            if (ri == null || ri.getId() == -1 || ri.getId() == 0) continue;
            ItemInfo info = itemInfo(ri.getId());
            out.add(new Item(ri.getId(), info.name(), ri.getQuantity(), slot, info.actions(), info.noted(), info.stackable()));
        }
        return Collections.unmodifiableList(out);
    }

    /** Cached item definition. Client thread only. Unresolved definitions are not cached. */
    private ItemInfo itemInfo(int id) {
        ItemInfo cached = itemInfo.get(id);
        if (cached != null) return cached;
        net.runelite.api.ItemComposition comp = itemManager.getItemComposition(id);
        if (comp == null || comp.getName() == null || comp.getName().equals("null")) {
            return new ItemInfo("Unknown", List.of(), false, false);
        }
        List<String> actions = new ArrayList<>();
        if (comp.getInventoryActions() != null) {
            for (String act : comp.getInventoryActions()) {
                if (act != null) actions.add(act);
            }
        }
        // getNote() is the note template id (799) for bank notes and -1 otherwise.
        ItemInfo info = new ItemInfo(comp.getName(), List.copyOf(actions), comp.getNote() != -1, comp.isStackable());
        itemInfo.put(id, info);
        return info;
    }

    // ------------------------------------------------------------------ stats

    @Override
    public PlayerStats stats() {
        return snap.stats();
    }

    /** Reads levels, XP and status varps. Client thread only (called from {@link #snapshot()}). */
    private PlayerStats readStats(net.runelite.api.Player lp, int runEnergy, boolean runEnabled) {
        if (client.getGameState() != GameState.LOGGED_IN || lp == null) {
            return PlayerStats.UNKNOWN;
        }
        PlayerStats.Builder b = PlayerStats.builder()
                .tick(client.getTickCount())
                .runEnergy(runEnergy)
                .runEnabled(runEnabled)
                .staminaActive(client.getVarbitValue(VARBIT_STAMINA) == 1)
                .specialPercent(client.getVarpValue(VARP_SPECIAL) / 10)
                .weight(client.getWeight())
                .world(client.getWorld())
                .poisonValue(client.getVarpValue(VARP_POISON))
                .combatLevel(lp.getCombatLevel());
        // Map by name so new or legacy RuneLite skills (e.g. OVERALL) never break the adapter.
        for (net.runelite.api.Skill rs : net.runelite.api.Skill.values()) {
            Optional<Skill> s = Skill.fromName(rs.name());
            if (s.isPresent()) {
                b.skill(s.get(), client.getRealSkillLevel(rs), client.getBoostedSkillLevel(rs), client.getSkillExperience(rs));
            }
        }
        return b.build();
    }

    // ------------------------------------------------------------------ chat (event-driven)

    @Override
    public List<ChatMessage> chatMessages() {
        return chatSnapshot;
    }

    // ------------------------------------------------------------------ interfaces (2026-12-02)

    @Override
    public Set<Integer> openInterfaces() {
        return openGroups;
    }

    /** Call from {@code @Subscribe onWidgetLoaded} (client thread). */
    public void onWidgetLoaded(net.runelite.api.events.WidgetLoaded e) {
        Set<Integer> s = new java.util.HashSet<>(openGroups);
        s.add(e.getGroupId());
        openGroups = Set.copyOf(s);
    }

    /** Call from {@code @Subscribe onWidgetClosed} (client thread). */
    public void onWidgetClosed(net.runelite.api.events.WidgetClosed e) {
        Set<Integer> s = new java.util.HashSet<>(openGroups);
        s.remove(e.getGroupId());
        openGroups = Set.copyOf(s);
    }

    @Override
    public Optional<InterfaceTree> interfaceTree(int group) {
        if (group < 0) return Optional.empty();
        return bridge.call(() -> Optional.ofNullable(RuneLiteInterfaces.tree(client, group, client.getTickCount())));
    }

    @Override
    public Optional<org.bbnors.api.model.WidgetNode> component(int packedId) {
        if (packedId < 0) return Optional.empty();
        return bridge.call(() -> Optional.ofNullable(RuneLiteInterfaces.component(client, packedId)));
    }

    /** Per-group structure report for the diagnostic (see {@link RuneLiteInterfaces#report}). */
    /** Client-thread read counters and the last problem, for the diagnostic (Phase 4.1). */
    public String bridgeStats() {
        return bridge.stats();
    }

    /** Makes every further client-thread read fail as UNAVAILABLE (call on plugin shutdown). */
    public void close() {
        bridge.close();
    }

    public String interfaceReport() {
        Set<Integer> groups = openGroups;
        BridgeRead<String> r = bridge.read(() -> RuneLiteInterfaces.report(client, groups, client.getTickCount()));
        return r.orDescribe("unavailable: " + r.problem() + "\n");   // text for people, not a game-state answer
    }

    @Override
    public int knownGroup(KnownInterface kind) {
        return RuneLiteInterfaces.group(kind);
    }

    @Override
    public int knownComponent(KnownComponent c) {
        return RuneLiteInterfaces.component(c);
    }

    /**
     * The item selected with "Use": the client's selected widget when it is an inventory item
     * (its index is the slot). A selected spell has no item id and reports empty.
     */
    @Override
    public Optional<Item> selectedItem() {
        return bridge.call(() -> {
            if (!client.isWidgetSelected()) return Optional.<Item>empty();
            Widget w = client.getSelectedWidget();
            if (w == null || w.getItemId() <= 0 || (w.getId() >>> 16) != InterfaceID.INVENTORY) return Optional.<Item>empty();
            int slot = w.getIndex();
            for (Item i : snap.inventory()) {
                if (i.slot() == slot && i.id() == w.getItemId()) return Optional.of(i);
            }
            ItemInfo info = itemInfo(w.getItemId());
            return Optional.of(new Item(w.getItemId(), info.name(), Math.max(1, w.getItemQuantity()), slot, info.actions(),
                    info.noted(), info.stackable()));
        });
    }

    @Override
    public boolean selectionActive() {
        return bridge.call(client::isWidgetSelected);
    }

    /** Call from {@code @Subscribe onChatMessage} (client thread). */
    public void onChatMessage(net.runelite.api.events.ChatMessage e) {
        ChatMessage m = new ChatMessage(++chatSeq, client.getTickCount(), chatType(e.getType()),
                clean(e.getName()), clean(e.getMessage()));
        chatBuffer.addLast(m);
        if (isExamineType(e.getType())) examineSeqs.add(m.seq());
        while (chatBuffer.size() > CHAT_LIMIT) examineSeqs.remove(chatBuffer.removeFirst().seq());
        chatSnapshot = List.copyOf(chatBuffer);
    }

    /** Seqs of buffered messages that answered an "Examine" (Phase 4.1). Written on the client thread. */
    private final java.util.Set<Long> examineSeqs = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static boolean isExamineType(ChatMessageType t) {
        return t != null && switch (t.name()) {
            case "ITEM_EXAMINE", "NPC_EXAMINE", "OBJECT_EXAMINE" -> true;
            default -> false;
        };
    }

    @Override
    public boolean marksExamineMessages() {
        return true;
    }

    @Override
    public boolean isExamineMessage(ChatMessage m) {
        return m != null && examineSeqs.contains(m.seq());
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", "").replace('\u00A0', ' ').trim();
    }

    /** Maps by constant name so renamed/added RuneLite message types can't break compilation. */
    static ChatMessage.Type chatType(ChatMessageType t) {
        if (t == null) return ChatMessage.Type.OTHER;
        return switch (t.name()) {
            // Responses to the player's own actions only. World/clan broadcasts and the login
            // welcome are not reactions to anything the script did, so they are OTHER: otherwise a
            // broadcast could make a failed action look "verified", or read as a refusal.
            case "GAMEMESSAGE", "ENGINE", "SPAM", "MESBOX",
                 "ITEM_EXAMINE", "NPC_EXAMINE", "OBJECT_EXAMINE" -> ChatMessage.Type.GAME;
            case "PUBLICCHAT", "MODCHAT", "AUTOTYPER", "MODAUTOTYPER" -> ChatMessage.Type.PUBLIC;
            case "PRIVATECHAT", "PRIVATECHATOUT", "MODPRIVATECHAT" -> ChatMessage.Type.PRIVATE;
            case "FRIENDSCHAT", "FRIENDSCHATNOTIFICATION", "CLAN_CHAT", "CLAN_MESSAGE", "CLAN_GUEST_CHAT",
                 "CLAN_GUEST_MESSAGE", "CLAN_GIM_CHAT", "CLAN_GIM_MESSAGE" -> ChatMessage.Type.CLAN;
            case "TRADE", "TRADEREQ", "TRADE_SENT" -> ChatMessage.Type.TRADE;
            default -> ChatMessage.Type.OTHER;
        };
    }

    // ------------------------------------------------------------------ interface (live, via the client thread)

    @Override
    public Optional<org.bbnors.api.model.Widget> widget(int group, int child) {
        return bridge.call(() -> {
            Widget w = client.getWidget(group, child);
            if (w == null || w.isHidden()) {
                return Optional.<org.bbnors.api.model.Widget>empty();
            }
            Rectangle b = w.getBounds();
            return Optional.of(new org.bbnors.api.model.Widget(
                    group, child,
                    w.getText() != null ? w.getText() : "",
                    new org.bbnors.core.geom.Rect(b.x, b.y, b.width, b.height),
                    true,
                    actions(w.getActions())));
        });
    }

    private static List<String> actions(String[] raw) {
        if (raw == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String a : raw) {
            if (a != null && !a.isEmpty()) out.add(a.replaceAll("<[^>]+>", ""));
        }
        return out;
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

    @Override
    public Vec2 tileToScreen(org.bbnors.api.model.Tile tile) {
        return bridge.call(() -> {
            WorldView wv = client.getTopLevelWorldView();
            if (wv == null) return null;
            LocalPoint lp = LocalPoint.fromWorld(wv, new WorldPoint(tile.x(), tile.y(), tile.plane()));
            if (lp == null) return null;
            net.runelite.api.Point canvas = net.runelite.api.Perspective.localToCanvas(client, lp, wv.getPlane());
            return canvas != null ? new Vec2(canvas.getX(), canvas.getY()) : null;
        });
    }

    @Override
    public List<Vec2> tilesToMinimap(List<org.bbnors.api.model.Tile> tiles) {
        return bridge.call(() -> {
            List<Vec2> out = new ArrayList<>(tiles.size());
            WorldView wv = client.getTopLevelWorldView();
            for (org.bbnors.api.model.Tile tile : tiles) {
                LocalPoint lp = wv == null ? null : LocalPoint.fromWorld(wv, new WorldPoint(tile.x(), tile.y(), tile.plane()));
                net.runelite.api.Point mm = lp == null ? null : net.runelite.api.Perspective.localToMinimap(client, lp);
                out.add(mm != null ? new Vec2(mm.getX(), mm.getY()) : null);
            }
            return out;
        });
    }

    @Override
    public Vec2 tileToMinimap(org.bbnors.api.model.Tile tile) {
        return bridge.call(() -> {
            WorldView wv = client.getTopLevelWorldView();
            if (wv == null) return null;
            LocalPoint lp = LocalPoint.fromWorld(wv, new WorldPoint(tile.x(), tile.y(), tile.plane()));
            if (lp == null) return null;
            net.runelite.api.Point mm = net.runelite.api.Perspective.localToMinimap(client, lp);
            return mm != null ? new Vec2(mm.getX(), mm.getY()) : null;
        });
    }
}
