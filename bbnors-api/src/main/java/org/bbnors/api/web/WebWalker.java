package org.bbnors.api.web;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.game.GameState;
import org.bbnors.api.game.Interactions;
import org.bbnors.api.game.Walking;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.core.log.Log;
import org.bbnors.engine.InteractionEngine;

import java.io.IOException;
import java.io.Reader;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Long-distance walking over a {@link WebGraph}.
 *
 * <p>The client only loads a 104x104 tile region around the player, so local A* can't plan a
 * route from Lumbridge to Varrock. The web walker plans the whole trip on the web graph, then
 * repeatedly walks (with local A*) to the furthest web node that is loaded and reachable, uses
 * stairs/ladders when the route needs them, and re-plans after every leg. Arriving near the
 * destination, it finishes with a normal local walk.
 *
 * <pre>{@code
 *   c.walking().walkTo(Places.DRAYNOR_BANK);               // goes through the web automatically
 *   c.walking().web().nearestBank();                        // Optional<Place>
 *   c.walking().web().load(new FileReader("my.web"));       // replace the web with your own
 * }</pre>
 */
public final class WebWalker {

    private static final Log LOG = Log.get(WebWalker.class);

    /** Max straight-line distance of one leg (must stay inside the loaded region). */
    private static final int LEG_RANGE = 38;
    /** How far from the player we look for a web node to join at. */
    private static final int ENTRY_RADIUS = 60;

    private final GameState state;
    private final InteractionEngine engine;
    private final Interactions interactions;
    private final Walking walking;
    private volatile WebGraph graph;

    public WebWalker(GameState state, InteractionEngine engine, Interactions interactions, Walking walking) {
        this.state = state;
        this.engine = engine;
        this.interactions = interactions;
        this.walking = walking;
        this.graph = WebGraph.defaultWeb();
    }

    public WebGraph graph() {
        return graph;
    }

    /** Replaces the web (e.g. with one you recorded). */
    public void load(Reader webFile) throws IOException {
        graph = WebGraph.parse(webFile);
    }

    public void setGraph(WebGraph g) {
        graph = g;
    }

    /** Planned route from the player to {@code dest}, for debugging/painting. */
    public List<WebGraph.Step> route(Tile dest) {
        Tile me = state.playerTile();
        return me == null ? List.of() : graph.route(me, dest, ENTRY_RADIUS);
    }

    /** The bank in {@link Places#BANKS} with the cheapest web route from here. */
    public Optional<Place> nearestBank() {
        Tile me = state.playerTile();
        if (me == null) return Optional.empty();
        return Places.BANKS.stream()
                .filter(p -> Double.isFinite(cost(me, p.tile())))
                .min(Comparator.comparingDouble(p -> cost(me, p.tile())));
    }

    private double cost(Tile me, Tile t) {
        if (me.plane() == t.plane() && me.steps(t) <= 15) return me.distance(t);
        return graph.cost(me, t, ENTRY_RADIUS);
    }

    /**
     * Walks to {@code dest} over the web. Returns true on arrival (within {@code tolerance}).
     */
    public boolean walkTo(Tile dest, int tolerance, Duration timeout) {
        return interactions.actions().run("web", "WebWalker.walkTo", "Web walk to " + dest, null, true, () -> {
            interactions.actions().destination(dest, null);
            webAction = currentAction();
            try {
                return walkToImpl(dest, tolerance, timeout);
            } finally {
                webAction = null;
            }
        }, dest, tolerance, timeout);
    }

    private ActionTracker.Action webAction;

    private ActionTracker.Action currentAction() {
        return interactions.actions().current();
    }

    /** Publishes the remaining route as QUEUED steps (replaced every time the walker re-plans). */
    private void publishPlan(List<WebGraph.Step> route, int fromIndex) {
        if (webAction == null) return;
        List<String> labels = new java.util.ArrayList<>();
        for (int i = Math.max(0, fromIndex); i < route.size(); i++) {
            WebGraph.Step st = route.get(i);
            labels.add(st.via() != null ? st.via().action() + " " + st.via().object() + " -> " + st.tile()
                    : (i == route.size() - 1 ? "Arrive at " + st.tile() : "Walk via " + st.tile()));
        }
        interactions.actions().replan(webAction, "web", labels);
    }

    private boolean walkToImpl(Tile dest, int tolerance, Duration timeout) {
        long deadline = engine.clock().nanos() + timeout.toNanos();
        int failures = 0;
        while (engine.clock().nanos() < deadline) {
            Tile me = state.playerTile();
            if (me == null) {
                sleepMs(300);
                continue;
            }
            if (me.plane() == dest.plane() && me.steps(dest) <= tolerance) {
                return true;
            }
            long left = deadline - engine.clock().nanos();

            // Final approach: destination loaded and reachable right now.
            if (me.plane() == dest.plane() && me.steps(dest) <= LEG_RANGE && walking.reachable(dest)) {
                if (webAction != null) interactions.actions().replan(webAction, "web", List.of());
                if (walking.walkLocal(dest, tolerance, Duration.ofNanos(left))) return true;
                if (++failures > 4) return false;
                continue;
            }

            List<WebGraph.Step> route = graph.route(me, dest, ENTRY_RADIUS);
            if (route.isEmpty()) {
                LOG.warn("no web route from " + me + " to " + dest + " (is the start or destination far from every web road?)");
                interactions.actions().reason("no web route from " + me + " (start or destination too far from every web road)");
                return false;
            }

            // Steps up to (not including) the first transport can be walked; pick the furthest reachable one.
            int limit = route.size() - 1;
            for (int i = 0; i < route.size(); i++) {
                if (route.get(i).via() != null) {
                    limit = i - 1;
                    break;
                }
            }
            WebGraph.Step nextTransport = limit + 1 < route.size() ? route.get(limit + 1) : null;

            // Standing at a transport's start: use it.
            if (nextTransport != null && nextTransport.via() != null
                    && (limit < 0 || me.steps(route.get(limit).tile()) <= 2 || me.steps(nextTransport.via().from()) <= 2)) {
                publishPlan(route, limit + 2);
                if (useTransport(nextTransport.via())) {
                    failures = 0;
                } else if (++failures > 4) {
                    return false;
                }
                continue;
            }

            Tile legTarget = null;
            int legIndex = -1;
            // Pass 0: furthest reachable node within a comfortable leg; pass 1: any loaded node
            // (needed when the nearest web road is further away than one leg).
            for (int pass = 0; pass < 2 && legTarget == null; pass++) {
                int checks = 0;
                for (int i = limit; i >= 0 && checks < 6; i--) {
                    Tile t = route.get(i).tile();
                    if (t.plane() != me.plane() || !state.client().loaded(t)) continue;
                    if (pass == 0 && me.distance(t) > LEG_RANGE) continue;
                    checks++;
                    if (walking.reachable(t)) {
                        legTarget = t;
                        legIndex = i;
                        break;
                    }
                }
            }
            if (legTarget == null) {
                // Nothing reachable: probably a closed door/gate. Try the first node on the route.
                Tile first = route.get(0).tile();
                if (walking.openDoorTowards(first)) continue;
                LOG.warn("web: no reachable node near " + me + " (route starts at " + first + ")");
                if (++failures > 4) return false;
                sleepMs(600);
                continue;
            }
            if (me.steps(legTarget) <= 3 && !legTarget.equals(dest)) {
                // Already at the furthest reachable node and nothing further is reachable.
                if (walking.openDoorTowards(dest)) continue;
                LOG.warn("web: stuck at " + me + " - nothing further along the route is reachable");
                if (++failures > 4) return false;
                sleepMs(600);
                continue;
            }
            boolean isTransportStart = nextTransport != null && limit >= 0 && legTarget.equals(route.get(limit).tile());
            Tile leg = legTarget;
            publishPlan(route, legIndex + 1);
            LOG.debug(() -> "web leg -> " + leg + " (" + route.size() + " steps left)");
            if (walking.walkLocal(leg, isTransportStart ? 1 : 3, Duration.ofSeconds(45))) {
                failures = 0;
            } else if (++failures > 4) {
                return false;
            }
        }
        return false;
    }

    /** Uses a staircase/ladder/gate and waits until the player has moved through it. */
    public boolean useTransport(WebGraph.Transport t) {
        return interactions.actions().run("web", "WebWalker.useTransport", t.action() + " " + t.object(), null, true,
                () -> useTransportImpl(t), t.from(), t.to());
    }

    private boolean useTransportImpl(WebGraph.Transport t) {
        Tile me = state.playerTile();
        if (me == null) return false;
        if (me.steps(t.from()) > 6) {
            walking.walkLocal(t.from(), 1, Duration.ofSeconds(30));
        }
        Optional<GameObject> obj = state.objects()
                .name(t.object())
                .where(o -> o.tile().plane() == t.from().plane() && o.tile().steps(t.from()) <= 5)
                .list().stream()
                .filter(o -> o.hasAction(t.action()))
                .min(Comparator.comparingDouble(o -> o.tile().distance(t.from())));
        if (obj.isEmpty()) {
            // A gate/door that is already open has no "Open" action: just walk through.
            if (t.to().plane() == t.from().plane() && walking.reachable(t.to())) {
                return walking.walkLocal(t.to(), 1, Duration.ofSeconds(20));
            }
            LOG.warn("web: no '" + t.object() + "' with '" + t.action() + "' near " + t.from());
            interactions.actions().reason("no '" + t.object() + "' with '" + t.action() + "' near " + t.from());
            return false;
        }
        interactions.actions().target(obj.get());
        Tile before = state.playerTile();
        if (!interactions.interact(obj.get(), t.action())) return false;
        int plane = before.plane();
        return engine.waitUntil(() -> {
                    Tile now = state.playerTile();
                    return now != null && (now.plane() != plane && now.plane() == t.to().plane()
                            || (t.to().plane() == plane && now.steps(t.to()) <= 2));
                })
                .timeout(Duration.ofSeconds(5))
                .resetWhile(() -> {
                    Player p = state.localPlayer();
                    return p != null && p.moving();
                })
                .poll(Duration.ofMillis(100)).test();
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
