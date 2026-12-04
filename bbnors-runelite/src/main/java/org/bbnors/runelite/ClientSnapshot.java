package org.bbnors.runelite;

import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.PlayerStats;
import org.bbnors.api.model.Tile;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Everything {@link RuneLiteGameClient#snapshot()} reads on one game tick, published as a whole
 * through a single volatile reference (Phase 4.1). A reader that holds one {@code ClientSnapshot}
 * sees one tick's data: never tick N's inventory with tick N-1's NPCs.
 *
 * <p>Built on the client thread from fresh lists that nothing else holds; the lists and the map
 * are unmodifiable views and the scene's collision arrays are never written after publication.
 * Open interfaces and chat are <b>not</b> here: they are updated by client events between ticks
 * and published separately.
 *
 * @param tick        client tick the snapshot was taken on; -1 before the first snapshot
 * @param latest      raw RuneLite object -> its wrapper on this tick (liveness, refresh)
 * @param idleTicks   consecutive ticks the local player has been idle
 * @param runEnergy   0-100, -1 unknown
 */
record ClientSnapshot(int tick, List<Item> inventory, List<Item> equipment, List<Item> bank, boolean bankOpen,
                      Player localPlayer, List<Npc> npcs, List<Player> players, List<GameObject> objects,
                      List<GroundItem> groundItems, Map<Object, Entity> latest, int idleTicks, int runEnergy,
                      boolean runEnabled, Tile walkDestination, RuneLiteGameClient.SceneInfo scene, PlayerStats stats) {

    /** Before the first tick: nothing is known. */
    static final ClientSnapshot EMPTY = new ClientSnapshot(-1, List.of(), List.of(), List.of(), false, null, List.of(), List.of(),
            List.of(), List.of(), Map.of(), 0, -1, false, null, null, PlayerStats.UNKNOWN);

    ClientSnapshot {
        inventory = view(inventory);
        equipment = view(equipment);
        bank = view(bank);
        npcs = view(npcs);
        players = view(players);
        objects = view(objects);
        groundItems = view(groundItems);
        latest = latest == null ? Map.of() : Collections.unmodifiableMap(latest);
        stats = stats == null ? PlayerStats.UNKNOWN : stats;
    }

    /** Unmodifiable view, no copy: the caller hands over a list nobody else keeps. */
    private static <T> List<T> view(List<T> l) {
        return l == null ? List.of() : Collections.unmodifiableList(l);
    }

    /** True once a real tick has been snapshotted. */
    boolean available() {
        return tick >= 0;
    }
}
