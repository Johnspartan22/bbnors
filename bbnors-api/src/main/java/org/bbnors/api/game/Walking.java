package org.bbnors.api.game;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.Area;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.CollisionMap;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.path.GridPathFinder;
import org.bbnors.api.query.EntityQuery;
import org.bbnors.api.web.Place;
import org.bbnors.api.web.WebWalker;
import org.bbnors.core.geom.Rect;
import org.bbnors.core.geom.Vec2;
import org.bbnors.core.log.Log;
import org.bbnors.core.random.Rng;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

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

    // ---------------------------------------------------------------- reaching targets

    /** Fragments of the game's "you can't get there" answers (lower case). */
    public static final List<String> UNREACHABLE_MESSAGES = List.of("can't reach that", "cannot reach that", "i can't reach");

    private static final int FLOOD_RADIUS = 50;
    private static final int[] DX8 = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DY8 = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final int[][] ORTHO = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** name@x,y,plane -> clock nanos until which the target is skipped. */
    private final Map<String, Long> unreachableUntil = new ConcurrentHashMap<>();

    /** Walking distance in steps from the player to every tile it can reach (within {@link #FLOOD_RADIUS}). */
    private record Flood(int ox, int oy, int plane, int width, int[] dist) {
        int at(int x, int y) {
            int ix = x - ox, iy = y - oy;
            if (ix < 0 || iy < 0 || ix >= width || iy >= width) return -1;
            return dist[ix * width + iy];
        }
    }

    private Flood flood(Tile me) {
        CollisionMap map = state.client().collision();
        int w = 2 * FLOOD_RADIUS + 1;
        int[] dist = new int[w * w];
        java.util.Arrays.fill(dist, -1);
        int ox = me.x() - FLOOD_RADIUS, oy = me.y() - FLOOD_RADIUS;
        int[] queue = new int[w * w];
        int head = 0, tail = 0;
        int start = FLOOD_RADIUS * w + FLOOD_RADIUS;
        dist[start] = 0;
        queue[tail++] = start;
        while (head < tail) {
            int cell = queue[head++];
            int cx = cell / w, cy = cell % w;
            for (int d = 0; d < 8; d++) {
                int nx = cx + DX8[d], ny = cy + DY8[d];
                if (nx < 0 || ny < 0 || nx >= w || ny >= w) continue;
                int n = nx * w + ny;
                if (dist[n] != -1) continue;
                if (!map.canMove(ox + cx, oy + cy, me.plane(), DX8[d], DY8[d])) continue;
                dist[n] = dist[cell] + 1;
                queue[tail++] = n;
            }
        }
        return new Flood(ox, oy, me.plane(), w, dist);
    }

    /** Tiles the player can stand on to interact with {@code e}: next to it, with no wall in between. */
    private List<Tile> interactTiles(Entity e, CollisionMap map) {
        List<Tile> out = new ArrayList<>();
        if (e instanceof GameObject o) {
            Area fp = o.footprint();
            for (int x = fp.minX(); x <= fp.maxX(); x++) {
                for (int y = fp.minY(); y <= fp.maxY(); y++) {
                    for (int[] d : ORTHO) {
                        Tile n = new Tile(x - d[0], y - d[1], fp.plane());   // the neighbour, facing (x, y)
                        if (fp.contains(n)) continue;
                        if (!map.wallBetween(n.x(), n.y(), n.plane(), d[0], d[1])) out.add(n);
                    }
                }
            }
            return out;
        }
        Tile t = e.tile();
        if (e instanceof GroundItem && map.walkable(t.x(), t.y(), t.plane())) out.add(t);
        for (int[] d : ORTHO) {
            Tile n = new Tile(t.x() - d[0], t.y() - d[1], t.plane());
            if (!map.wallBetween(n.x(), n.y(), n.plane(), d[0], d[1])) out.add(n);
        }
        return out;
    }

    private int reachDistance(Entity e, Flood f) {
        if (e == null || e.tile() == null || e.tile().plane() != f.plane()) return -1;
        int best = -1;
        for (Tile t : interactTiles(e, state.client().collision())) {
            int d = f.at(t.x(), t.y());
            if (d >= 0 && (best < 0 || d < best)) best = d;
        }
        return best;
    }

    /**
     * Walking distance in steps from the player to a tile from which {@code e} can be used: next
     * to it (an object's whole footprint counts) with no wall, fence or closed door in between.
     * 0 = already there; -1 = not reachable from here without opening something (or not loaded).
     * Unlike {@code tile().distance(...)}, a tree just behind a fence is far, or unreachable.
     */
    public synchronized int reachDistance(Entity e) {
        Tile me = state.playerTile();
        if (me == null || e == null) return -1;
        return reachDistance(e, flood(me));
    }

    /** {@link #reachDistance(Entity)} is not -1. */
    public boolean canReach(Entity e) {
        return reachDistance(e) >= 0;
    }

    /**
     * The match of {@code query} with the shortest <i>walking</i> distance that can be reached
     * without opening anything, skipping targets marked with {@link #markUnreachable}. Ties go to
     * the closer one in a straight line. Empty if none can be reached.
     */
    public synchronized <T extends Entity> Optional<T> nearestReachable(EntityQuery<T> query) {
        Tile me = state.playerTile();
        if (me == null) return Optional.empty();
        Flood f = flood(me);
        T best = null;
        int bestDist = Integer.MAX_VALUE;
        for (T e : query.list()) {
            if (isMarkedUnreachable(e)) continue;
            int d = reachDistance(e, f);
            if (d < 0) continue;
            if (d < bestDist || (d == bestDist && me.distance(e.tile()) < me.distance(best.tile()))) {
                best = e;
                bestDist = d;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Skip {@code e} in {@link #nearestReachable} for {@code duration} (e.g. after "I can't reach that!").
     * Objects and ground items are remembered by name and tile; NPCs by their NPC index, so the
     * mark follows a monster as it wanders.
     */
    public void markUnreachable(Entity e, Duration duration) {
        if (e == null) return;
        unreachableUntil.put(targetKey(e), engine.clock().nanos() + duration.toNanos());
        LOG.debug(() -> "skipping " + e.name() + " at " + e.tile() + " for " + duration.toSeconds() + " s");
    }

    /** True while {@code e} is marked unreachable. */
    public boolean isMarkedUnreachable(Entity e) {
        if (e == null) return false;
        Long until = unreachableUntil.get(targetKey(e));
        if (until == null) return false;
        if (engine.clock().nanos() >= until) {
            unreachableUntil.remove(targetKey(e));
            return false;
        }
        return true;
    }

    /** Forgets every {@link #markUnreachable} mark. */
    public void clearUnreachable() {
        unreachableUntil.clear();
    }

    private static String targetKey(Entity e) {
        // NPCs wander: key them by their slot in the NPC table so the mark follows them.
        if (e instanceof Npc n && n.index() >= 0) return e.name() + "#npc" + n.index();
        Tile t = e instanceof GameObject o ? new Tile(o.footprint().minX(), o.footprint().minY(), o.footprint().plane()) : e.tile();
        return e.name() + "@" + t.x() + "," + t.y() + "," + t.plane();
    }

    /**
     * True if the game said it can't reach something ("I can't reach that!") after
     * {@code chatMark} (from {@code ctx.chat().mark()}, taken before the click).
     */
    public boolean unreachableSince(long chatMark) {
        for (ChatMessage m : state.client().chatMessages()) {
            if (m.seq() <= chatMark || m.type() != ChatMessage.Type.GAME) continue;
            String t = m.text().toLowerCase(Locale.ROOT);
            for (String hint : UNREACHABLE_MESSAGES) if (t.contains(hint)) return true;
        }
        return false;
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

    /** Whole words only: "Door", "Large door", "Gate"; not "Trapdoor" (that goes down a level). */
    private static final Pattern DOOR_NAME = Pattern.compile("\\b(door|doors|gate|gates)\\b");

    /**
     * Opens the door or gate that actually stands between the player and {@code dest}: one the
     * player can walk to, with tiles behind it the player cannot reach now, from which {@code dest}
     * can be reached. Scored by walking distance on both sides, not by straight-line distance, so
     * a nearby trapdoor or an unrelated door is never chosen. If no single door leads all the way
     * (two in a row), the one whose far side gets closest to {@code dest} is opened, if that is
     * closer than where the player stands.
     */
    private boolean openDoorImpl(Tile dest) {
        GameObject d = chooseDoor(dest);
        if (d == null) return false;
        actions().target(d);
        LOG.debug(() -> "opening " + d.name() + " at " + d.tile() + " towards " + dest);
        if (!interactions.interact(d, "Open")) return false;
        // An opened door is a new object; the closed one disappears from the scene.
        return engine.waitUntil(() -> !state.client().refresh(d).valid())
                .timeout(Duration.ofSeconds(4))
                .resetWhile(() -> {
                    Player p = state.localPlayer();
                    return p != null && p.moving();
                }).poll(Duration.ofMillis(100)).test();
    }

    /** The door to open towards {@code dest} (see {@link #openDoorImpl}), or null with a reason recorded. */
    private synchronized GameObject chooseDoor(Tile dest) {
        Tile me = state.playerTile();
        if (me == null) return null;
        CollisionMap map = state.client().collision();
        Flood f = flood(me);
        if (dest.plane() == me.plane() && reachableNear(f, dest, map)) {
            actions().reason("no door needed: " + dest + " can be reached from here");
            return null;
        }
        GameObject best = null;
        double bestScore = Double.MAX_VALUE;
        GameObject partial = null;
        double partialGap = me.distance(dest);
        for (GameObject d : state.objects().where(o -> o.hasAction("Open") && isDoorLike(o.name())).within(15).list()) {
            Tile t = d.tile();
            List<Tile> around = new ArrayList<>(List.of(t));
            for (int[] o : ORTHO) around.add(t.translate(o[0], o[1]));
            int near = -1;
            List<Tile> beyond = new ArrayList<>();
            for (Tile a : around) {
                int dist = f.at(a.x(), a.y());
                if (dist >= 0) {
                    if (near < 0 || dist < near) near = dist;
                } else if (map.walkable(a.x(), a.y(), a.plane())) {
                    beyond.add(a);
                }
            }
            if (near < 0 || beyond.isEmpty()) continue;   // can't get to it, or it separates nothing
            for (Tile b : beyond) {
                List<Tile> rest = b.equals(dest) ? List.of() : pathFrom(map, b, dest);
                if (!b.equals(dest) && rest.isEmpty()) {
                    if (b.distance(dest) < partialGap) {
                        partialGap = b.distance(dest);
                        partial = d;
                    }
                    continue;
                }
                double score = near + 1 + rest.size();
                if (score < bestScore) {
                    bestScore = score;
                    best = d;
                }
            }
        }
        GameObject door = best != null ? best : partial;
        if (door == null) actions().reason("no door or gate between here and " + dest);
        return door;
    }

    /** {@code dest}, or a walkable tile next to it if it is blocked (a tree), is in the flood. */
    private static boolean reachableNear(Flood f, Tile dest, CollisionMap map) {
        if (f.at(dest.x(), dest.y()) >= 0) return true;
        if (map.walkable(dest.x(), dest.y(), dest.plane())) return false;
        for (int[] o : ORTHO) if (f.at(dest.x() + o[0], dest.y() + o[1]) >= 0) return true;
        return false;
    }

    /** Path from {@code from} to {@code dest} (or next to it, if it is blocked). */
    private List<Tile> pathFrom(CollisionMap map, Tile from, Tile dest) {
        if (map.walkable(dest.x(), dest.y(), dest.plane())) return finder.find(map, from, dest);
        return finder.findAdjacent(map, from, dest);
    }

    private static boolean isDoorLike(String name) {
        return name != null && DOOR_NAME.matcher(name.toLowerCase(Locale.ROOT)).find();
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
