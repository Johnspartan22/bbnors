package org.bbnors.api.model;

import org.bbnors.core.geom.Vec2;
import org.bbnors.engine.camera.CameraModel;

import java.util.List;
import java.util.Optional;

/**
 * The adapter SPI: everything $bbnors needs to read from a game client. Implement this once per
 * client/server base (see {@code org.bbnors.api.sim.SimulatedGame} for a complete reference
 * implementation) and every manager, query and script works unchanged.
 *
 * <p>Methods are called from script and engine threads; implementations must be thread-safe.
 * Lists may be snapshots. The {@link org.bbnors.api.game.GameState} wrapper caches entity lists
 * per game tick, so adapters do not need their own caching.
 *
 * <p>Live reads that cannot be answered (the client did not respond, the read failed, the client
 * is shutting down) throw {@link ClientUnavailableException} rather than returning {@code false},
 * {@code null} or an empty value that would look like a real answer (Phase 4.1; the RuneLite
 * adapter does this for its client-thread reads).
 */
public interface GameClient {

    boolean loggedIn();

    /** Monotonic game tick counter (used for per-tick caching and tick waits). */
    int tick();

    Player localPlayer();

    List<Npc> npcs();

    List<Player> players();

    List<GameObject> objects();

    List<GroundItem> groundItems();

    /** Inventory items (only occupied slots). */
    List<Item> inventory();

    int inventoryCapacity();

    /** Equipped items; {@link Item#slot()} is the equipment slot index. */
    List<Item> equipment();

    boolean bankOpen();

    /** Bank contents (only meaningful while open). */
    List<Item> bank();

    Optional<Widget> widget(int group, int child);

    MenuModel menu();

    InterfaceLayout layout();

    CollisionMap collision();

    CameraModel camera();

    /** Screen position of a tile's centre, or {@code null} if not in the viewport. */
    Vec2 tileToScreen(Tile tile);

    /** Minimap position of a tile, or {@code null} if outside the minimap. */
    Vec2 tileToMinimap(Tile tile);

    // ------------------------------------------------------------------ added 2026-11-29 (all optional)

    /**
     * Returns the newest snapshot of the same in-game entity, or {@code e} itself if the backend
     * keeps live objects (the simulator) or the entity is gone. Use it when holding on to an
     * entity across ticks and you need its current position / screen bounds / animation.
     */
    default <T extends Entity> T refresh(T e) {
        return e;
    }

    /**
     * How many consecutive game ticks the local player has been idle (no animation, not moving).
     * 0 means the player is busy right now. Debounces the gaps between combat swings and between
     * chopping animations: "idle for 3+ ticks" is a reliable "finished" signal.
     */
    default int idleTicks() {
        // Backends without per-tick tracking (the simulator) report "idle" as "idle for a long time".
        Player p = localPlayer();
        return p != null && p.idle() ? 100 : 0;
    }

    /** Run energy 0..100, or -1 if unknown. */
    default int runEnergy() {
        return -1;
    }

    /** Whether run mode is switched on. */
    default boolean runEnabled() {
        return false;
    }

    /** Tile the player is currently walking to (the red flag), or {@code null}. */
    default Tile walkDestination() {
        return null;
    }

    /** Whether {@code t} is inside the currently loaded map region (local pathfinding works there). */
    default boolean loaded(Tile t) {
        return true;
    }

    /** Minimap positions of many tiles at once (null entries for tiles off the minimap). Backends that pay per call should override. */
    default List<Vec2> tilesToMinimap(List<Tile> tiles) {
        List<Vec2> out = new java.util.ArrayList<>(tiles.size());
        for (Tile t : tiles) out.add(tileToMinimap(t));
        return out;
    }

    // ------------------------------------------------------------------ added 2026-12-01 (all optional)

    /**
     * Local player's levels, HP, prayer, run, special, world and poison status, as of the last
     * game tick. Backends without stats return {@link PlayerStats#UNKNOWN}.
     */
    default PlayerStats stats() {
        return PlayerStats.UNKNOWN;
    }

    /**
     * Recent chatbox messages, oldest first, bounded (the RuneLite adapter keeps the last 100).
     * Must be a thread-safe snapshot. Backends without chat return an empty list.
     */
    default List<ChatMessage> chatMessages() {
        return List.of();
    }

    /**
     * Whether this client can tell examine responses apart from other game messages
     * ({@link #isExamineMessage}). Examine text arrives as {@link ChatMessage.Type#GAME}; without
     * this, an unrelated game message cannot be ruled out, so {@code Inventory.examine} reports
     * its text as unverified. Added in Phase 4.1; default {@code false}.
     */
    default boolean marksExamineMessages() {
        return false;
    }

    /**
     * True if {@code m} is the game's answer to an "Examine" (RuneLite: ITEM_EXAMINE, NPC_EXAMINE,
     * OBJECT_EXAMINE). Only meaningful when {@link #marksExamineMessages()}; default {@code false}.
     */
    default boolean isExamineMessage(ChatMessage m) {
        return false;
    }

    // ------------------------------------------------------------------ added 2026-12-02 (all optional)

    /**
     * Group ids of every interface currently loaded (top level and nested, e.g. the chatbox, the
     * inventory, an open bank or dialogue). Must be cheap: the dialogue and production managers
     * call it inside wait loops. Backends without interface data return an empty set.
     */
    default java.util.Set<Integer> openInterfaces() {
        return java.util.Set.of();
    }

    /**
     * Every component of interface {@code group}, read in one pass (on the client thread for
     * RuneLite). Empty if the group is not loaded or the backend cannot read trees.
     */
    default Optional<InterfaceTree> interfaceTree(int group) {
        return Optional.empty();
    }

    /**
     * One component (with its children) by packed id, read on its own. Cheaper than
     * {@link #interfaceTree} for big interfaces such as the chatbox; backends should override.
     * Empty if its interface is not open.
     */
    default Optional<WidgetNode> component(int packedId) {
        if (packedId < 0) return Optional.empty();
        return interfaceTree(packedId >>> 16).flatMap(t -> t.byId(packedId));
    }

    /** Group id this backend uses for {@code kind}, or -1 if it has no such interface. */
    default int knownGroup(KnownInterface kind) {
        return -1;
    }

    /** Packed component id ({@code group << 16 | child}) for {@code component}, or -1. */
    default int knownComponent(KnownComponent component) {
        return -1;
    }

    /**
     * The inventory item currently selected with "Use" (the cursor shows "Use X -> ..."), read
     * live. {@link Item#slot()} is its inventory slot. Empty if nothing (or a spell) is selected.
     */
    default Optional<Item> selectedItem() {
        return Optional.empty();
    }

    /** True while an item <i>or</i> a spell is selected (the next click will "use" it). */
    default boolean selectionActive() {
        return selectedItem().isPresent();
    }

    /**
     * Extension point for backend-specific capabilities (skills, varbits, chat, prayers, ...)
     * that are not part of the core contract. Backends return an implementation of
     * {@code type} if they support it; generic code checks before use:
     * <pre>{@code
     *   client.extension(Skills.class).ifPresent(s -> log.info("WC level " + s.level("woodcutting")));
     * }</pre>
     * This keeps the core interface small and stable while letting each backend grow.
     */
    default <T> Optional<T> extension(Class<T> type) {
        return Optional.empty();
    }

    /**
     * Camera yaw at which {@code to} is straight ahead when standing on {@code from}. The default
     * uses the OSRS-style convention (0 = north, 2048 units per revolution, increasing
     * counter-clockwise); override if your client differs.
     */
    default int yawFacing(Tile from, Tile to) {
        double theta = Math.atan2(to.x() - from.x(), to.y() - from.y());
        return Math.floorMod((int) Math.round(theta * camera().yawRange() / (2 * Math.PI)), camera().yawRange());
    }
}
