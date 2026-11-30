package org.bbnors.api.game;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.Area;
import org.bbnors.api.model.CollisionMap;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.path.GridPathFinder;
import org.bbnors.api.web.Place;
import org.bbnors.api.web.WebWalker;
import org.bbnors.core.geom.Rect;
import org.bbnors.core.geom.Vec2;
import org.bbnors.core.log.Log;
import org.bbnors.core.random.Rng;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Walking: local minimap walking along A* paths, plus long-distance walking over the
 * {@link WebWalker} ("web walking") when the destination is outside the loaded map region.
 *
 * <pre>{@code
 *   c.walking().walkTo(Places.VARROCK_WEST_BANK);        // anywhere -> Varrock west bank
 *   c.walking().walkTo(new Tile(3222, 3218), 2, Duration.ofMinutes(3));
 *   c.walking().walkTo(Area.around(new Tile(3230, 3294), 4));
 * }</pre>
 *
 * <p><b>How local walking works:</b> {@link #step(Tile)} plans a path, picks a tile near the far
 * end of it that is still comfortably inside the minimap, and clicks it. {@link #walkLocal}
 * repeats steps until arrival, re-clicking when close to the last clicked tile or when the player
 * stopped. Paths are recomputed every step. If no path exists (closed door/gate), the nearest
 * door or gate on the way is opened and the path retried.
 *
 * <p><b>Run:</b> run is switched on automatically when energy is above a random threshold
 * (re-rolled each time, 30-70%), if the backend exposes run energy.
 */
public final class Walking {

    private static final Log LOG = Log.get(Walking.class);

    /** Tiles from the player beyond which we prefer the web over a single local path. */
    private static final int LOCAL_RANGE = 45;

    private final GameState state;
    private final InteractionEngine engine;
    private final Interactions interactions;
    private final GridPathFinder finder = new GridPathFinder();
    private final Rng rng;
    private final WebWalker web;
    private volatile Tile lastClicked;
    private volatile boolean autoRun = true;
    private int runThreshold;

    /** @param rng private random stream (split from the script's, so simulations stay deterministic) */
    public Walking(GameState state, InteractionEngine engine, Interactions interactions, Rng rng) {
        this.state = state;
        this.engine = engine;
        this.interactions = interactions;
        this.rng = rng;
        this.runThreshold = 30 + rng.nextInt(40);
        this.web = new WebWalker(state, engine, interactions, this);
    }

    private ActionTracker actions() {
        return interactions.actions();
    }

    /** The long-distance web walker (route planning, places, nearest bank). */
    public WebWalker web() {
        return web;
    }

    /** Turn automatic run toggling on/off (default on). */
    public void setAutoRun(boolean on) {
        autoRun = on;
    }

    // ---------------------------------------------------------------- planning

    /**
     * Path from the player to {@code dest} (excluding the player tile); empty if unreachable in
     * the loaded region. If {@code dest} itself is not walkable (a tree, booth, or just an
     * inaccurate coordinate), the path ends on the nearest reachable walkable tile next to it
     * (searching up to 3 tiles out).
     */
    public synchronized List<Tile> path(Tile dest) {
        Tile me = state.playerTile();
        if (me == null || dest.plane() != me.plane()) return List.of();
        CollisionMap map = state.client().collision();
        if (map.walkable(dest.x(), dest.y(), dest.plane())) {
            List<Tile> p = finder.find(map, me, dest);
            if (!p.isEmpty() || me.equals(dest)) return p;
        }
        for (int r = 1; r <= 3; r++) {
            final int rr = r;
            List<Tile> p = finder.find(map, me, dest, t -> t.steps(dest) <= rr && !t.equals(dest)
                    && map.walkable(t.x(), t.y(), t.plane()));
            if (!p.isEmpty()) return p;
        }
        return List.of();
    }

    /** True if {@code dest} can be reached with local pathfinding from where we stand. */
    public boolean reachable(Tile dest) {
        Tile me = state.playerTile();
        if (me == null) return false;
        if (me.equals(dest)) return true;
        return state.client().loaded(dest) && !path(dest).isEmpty();
    }

    // ---------------------------------------------------------------- one click

    /** One walking click towards {@code dest} (must be in the loaded region). False if no path / nothing clickable. */
    public boolean step(Tile dest) {
        return actions().run("walk", "Walking.step", "Minimap click towards " + dest, null, false, () -> {
            actions().destination(dest, null);
            return stepImpl(dest);
        }, dest);
    }

    private boolean stepImpl(Tile dest) {
        List<Tile> path = path(dest);
        if (path.isEmpty()) {
            return false;
        }
        Rect mm = state.client().layout().minimap();
        if (mm == null) {
            return false;
        }
        Vec2 c = mm.center();
        double safeRadius = Math.min(mm.width(), mm.height()) / 2 - 12;
        // One batched projection (on RuneLite every projection is a client-thread round trip).
        List<Vec2> pts = state.client().tilesToMinimap(path);
        int furthest = -1;
        for (int i = path.size() - 1; i >= 0; i--) {
            Vec2 p = pts.get(i);
            if (p != null && p.distance(c) <= safeRadius) {
                furthest = i;
                break;
            }
        }
        if (furthest < 0) {
            return false;
        }
        // Humans don't always click the very edge: pick somewhere in the last ~25% of the reachable part,
        // but always the destination itself if it is on the minimap.
        int idx = furthest;
        if (furthest < path.size() - 1 && furthest > 6) {
            idx = furthest - rng.nextInt(Math.max(1, furthest / 4));
        }
        Tile chosen = path.get(idx);
        Vec2 pt = pts.get(idx);
        if (pt == null) {
            return false;
        }
        lastClicked = chosen;
        interactions.leftClick(() -> Rect.centered(pt, 3, 3));
        return true;
    }

    // ---------------------------------------------------------------- walk

    /** Walks to a named place (uses the web if it is far away). */
    public boolean walkTo(Place place) {
        return walkTo(place.tile(), place.tolerance(), Duration.ofMinutes(6), place.name());
    }

    /** Walks into an area (to its centre, accepting any tile inside). */
    public boolean walkTo(Area area) {
        Tile me = state.playerTile();
        if (me != null && area.contains(me)) return true;
        Tile c = area.center();
        int tol = Math.max(0, Math.min(Math.abs(area.maxX() - area.minX()), Math.abs(area.maxY() - area.minY())) / 2);
        return walkTo(c, tol, Duration.ofMinutes(6), "area " + area);
    }

    public boolean walkTo(Tile dest) {
        return walkTo(dest, 1, Duration.ofMinutes(4));
    }

    /**
     * Walks until within {@code tolerance} steps of {@code dest} or the timeout passes. Uses local
     * pathfinding when the destination is loaded and reachable, otherwise the web walker.
     */
    public boolean walkTo(Tile dest, int tolerance, Duration timeout) {
        return walkTo(dest, tolerance, timeout, null);
    }

    private boolean walkTo(Tile dest, int tolerance, Duration timeout, String name) {
        String label = "Walk to " + (name != null ? name : dest.toString());
        return actions().run("walk", "Walking.walkTo", label, null, true, () -> {
            actions().destination(dest, name);
            boolean ok = walkToImpl(dest, tolerance, timeout);
            Tile me = state.playerTile();
            actions().result("at " + me);
            if (!ok) actions().reason("did not arrive within " + tolerance + " tiles of " + dest);
            return ok;
        }, dest, tolerance, timeout);
    }

    private boolean walkToImpl(Tile dest, int tolerance, Duration timeout) {
        Tile me = state.playerTile();
        if (me == null) return false;
        if (me.plane() == dest.plane() && me.steps(dest) <= tolerance) return true;
        boolean local = me.plane() == dest.plane() && me.steps(dest) <= LOCAL_RANGE
                && state.client().loaded(dest) && !path(dest).isEmpty();
        if (local) {
            return walkLocal(dest, tolerance, timeout);
        }
        return web.walkTo(dest, tolerance, timeout);
    }

    /**
     * Local walk only (no web): walks along A* paths inside the loaded region. Opens doors/gates
     * that block the path. Used by the web walker for each leg.
     */
    public boolean walkLocal(Tile dest, int tolerance, Duration timeout) {
        return actions().run("walk", "Walking.walkLocal", "Local walk to " + dest, null, true, () -> {
            actions().destination(dest, null);
            return walkLocalImpl(dest, tolerance, timeout);
        }, dest, tolerance, timeout);
    }

    private boolean walkLocalImpl(Tile dest, int tolerance, Duration timeout) {
        long deadline = engine.clock().nanos() + timeout.toNanos();
        int noPath = 0;
        int noProgress = 0;
        Tile lastPos = null;
        while (engine.clock().nanos() < deadline) {
            Tile me = state.playerTile();
            if (me == null) {
                sleepMs(300);
                continue;
            }
            if (me.plane() == dest.plane() && me.steps(dest) <= tolerance) {
                return true;
            }
            maybeEnableRun();
            if (!stepImpl(dest)) {
                // No path: something closed in the way, or the minimap projection failed this frame.
                if (++noPath > 3) {
                    LOG.debug(() -> "no local path to " + dest);
                    return false;
                }
                if (!openDoorTowards(dest)) {
                    sleepMs(400);
                }
                continue;
            }
            noPath = 0;
            Tile target = lastClicked;
            // The click is processed on the next tick: wait for movement to start before judging
            // "stopped moving", otherwise we would re-click every few hundred ms.
            engine.waitUntil(() -> {
                Player p = state.localPlayer();
                Tile t = state.playerTile();
                return (p != null && p.moving()) || state.client().walkDestination() != null
                        || (t != null && t.plane() == dest.plane() && t.steps(dest) <= tolerance);
            }).timeout(Duration.ofMillis(1500)).poll(Duration.ofMillis(60)).await();
            // Wait until we are near the clicked tile (time to click again), arrived, or stopped moving.
            engine.waitUntil(() -> {
                Tile t = state.playerTile();
                Player p = state.localPlayer();
                return t != null && (t.steps(target) <= 3 || (t.plane() == dest.plane() && t.steps(dest) <= tolerance)
                        || (p != null && !p.moving() && state.client().walkDestination() == null));
            }).timeout(Duration.ofSeconds(20)).poll(Duration.ofMillis(100)).stableFor(2).await();

            Tile now = state.playerTile();
            if (now != null && now.equals(lastPos)) {
                if (++noProgress >= 3) {
                    // Clicking but not moving: probably a door we can't see in the collision map.
                    noProgress = 0;
                    if (!openDoorTowards(dest)) {
                        LOG.debug(() -> "stuck at " + now + " walking to " + dest);
                        return false;
                    }
                }
            } else {
                noProgress = 0;
            }
            lastPos = now;
        }
        return false;
    }

    // ---------------------------------------------------------------- doors & run

    /**
     * Opens the closed door / gate within 10 tiles that is most "on the way" to {@code dest}.
     * Returns true if one was opened.
     */
    public boolean openDoorTowards(Tile dest) {
        return actions().run("walk", "Walking.openDoorTowards", "Open door/gate towards " + dest, null, true,
                () -> openDoorImpl(dest), dest);
    }

    private boolean openDoorImpl(Tile dest) {
        Tile me = state.playerTile();
        if (me == null) return false;
        Optional<GameObject> door = state.objects()
                .where(o -> o.hasAction("Open") && isDoorLike(o.name()))
                .within(10)
                .list().stream()
                .min((a, b) -> Double.compare(detour(me, a.tile(), dest), detour(me, b.tile(), dest)));
        if (door.isEmpty() || detour(me, door.get().tile(), dest) > me.distance(dest) + 8) {
            actions().reason("no closed door or gate on the way");
            return false;
        }
        GameObject d = door.get();
        actions().target(d);
        LOG.debug(() -> "opening " + d.name() + " at " + d.tile());
        if (!interactions.interact(d, "Open")) return false;
        // An opened door is a new object; the closed one disappears from the scene.
        return engine.waitUntil(() -> !state.client().refresh(d).valid())
                .timeout(Duration.ofSeconds(4))
                .resetWhile(() -> {
                    Player p = state.localPlayer();
                    return p != null && p.moving();
                }).poll(Duration.ofMillis(100)).test();
    }

    private static boolean isDoorLike(String name) {
        String n = name.toLowerCase();
        return n.contains("door") || n.contains("gate");
    }

    private static double detour(Tile from, Tile via, Tile to) {
        return from.distance(via) + via.distance(to);
    }

    /** Clicks the run orb when run is off and energy is above the current random threshold. */
    public void maybeEnableRun() {
        if (!autoRun) return;
        int energy = state.client().runEnergy();
        if (energy < 0 || state.client().runEnabled() || energy < runThreshold) return;
        Rect orb = state.client().layout().runOrb();
        if (orb == null) return;
        actions().run("walk", "Walking.enableRun", "Turn run on (" + energy + "% energy)", null, true, () -> {
            interactions.leftClick(() -> orb.inset(Math.min(4, orb.minSide() / 4)));
            runThreshold = 30 + rng.nextInt(40);
            boolean on = engine.waitUntil(() -> state.client().runEnabled()).timeout(Duration.ofSeconds(1)).test();
            if (!on) actions().reason("run did not switch on");
            return on;
        }, energy);
    }

    private void sleepMs(long ms) {
        try {
            engine.clock().sleepNanos(ms * 1_000_000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("interrupted");
        }
    }
}
