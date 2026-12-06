package org.bbnors.api.game;

import org.bbnors.api.model.CollisionMap;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.core.random.Rng;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Targets and doors are chosen by walking distance, not straight-line distance: a tree behind a
 * fence is not "nearest", "I can't reach that!" is recognised, and only a door that actually
 * stands between the player and the destination is opened (never a trapdoor or an unrelated door).
 * Simulated (the sim's fence runs along y = 14 with a gap at x = 18..20; trees are north of it).
 */
public class ReachabilityTest {

    private static Tile at(int x, int y) {
        return new Tile(SimulatedGame.BASE_X + x, SimulatedGame.BASE_Y + y);
    }

    /** The sim's fence stops at x = 29 in a 40-wide world: extend it, so the gap is the only way north. */
    private static void closeFenceEnd(Simulation sim) {
        for (int x = 30; x < 40; x++) sim.game().setBlocked(at(x, 14), true);
    }

    /** Fences in the tree at (14, 20) on all eight sides. */
    private static void penTree(Simulation sim) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx != 0 || dy != 0) sim.game().setBlocked(at(14 + dx, 20 + dy), true);
            }
        }
    }

    private static GameObject treeAt(ScriptContext ctx, int x, int y) {
        return ctx.objects().name("Tree").where(t -> t.tile().equals(at(x, y))).first().orElseThrow();
    }

    // ---------------------------------------------------------------- choosing targets

    @Test
    public void aFencedTreeIsNotTheNearestReachableOne() {
        Simulation sim = Simulation.create(601);
        penTree(sim);
        sim.game().setPlayerTile(at(11, 20));
        ScriptContext ctx = sim.context();
        GameObject straightLineNearest = ctx.objects().name("Tree").nearest().orElseThrow();
        assertEquals("the trap: the fenced tree is closest in a straight line", at(14, 20), straightLineNearest.tile());
        assertEquals(-1, ctx.walking().reachDistance(straightLineNearest));
        assertFalse(ctx.walking().canReach(straightLineNearest));
        Optional<GameObject> pick = ctx.walking().nearestReachable(ctx.objects().name("Tree"));
        assertTrue(pick.isPresent());
        assertFalse("the fenced tree is skipped", pick.get().tile().equals(at(14, 20)));
        assertTrue(ctx.walking().canReach(pick.get()));
    }

    @Test
    public void walkingDistanceNotStraightLineDecidesTheNearest() {
        // South of the fence at x = 14: the tree at (14, 20) is 6 tiles away in a straight line,
        // but the way round goes through the gap at x = 18..20.
        Simulation sim = Simulation.create(602);
        sim.game().setPlayerTile(at(14, 12));
        ScriptContext ctx = sim.context();
        GameObject t1420 = treeAt(ctx, 14, 20);
        GameObject t2119 = treeAt(ctx, 21, 19);
        int d1420 = ctx.walking().reachDistance(t1420);
        int d2119 = ctx.walking().reachDistance(t2119);
        assertTrue(d1420 > 0 && d2119 > 0);
        assertTrue("walking round the fence makes (14,20) further than the straight line (" + d1420 + ")", d1420 > 6);
        GameObject pick = ctx.walking().nearestReachable(ctx.objects().name("Tree")).orElseThrow();
        assertEquals(Math.min(d1420, d2119), Math.min(ctx.walking().reachDistance(pick), Math.min(d1420, d2119)));
        assertTrue("picked by walking distance", ctx.walking().reachDistance(pick) <= Math.min(d1420, d2119));
    }

    @Test
    public void unreachableTargetsCanBeSkippedForAWhile() {
        Simulation sim = Simulation.create(603);
        sim.game().setPlayerTile(at(11, 20));
        ScriptContext ctx = sim.context();
        GameObject first = ctx.walking().nearestReachable(ctx.objects().name("Tree")).orElseThrow();
        ctx.walking().markUnreachable(first, Duration.ofSeconds(30));
        assertTrue(ctx.walking().isMarkedUnreachable(first));
        GameObject second = ctx.walking().nearestReachable(ctx.objects().name("Tree")).orElseThrow();
        assertFalse("the marked tree is skipped", second.tile().equals(first.tile()));
        ctx.sleep(31_000);
        assertFalse("the mark expires", ctx.walking().isMarkedUnreachable(first));
        assertEquals(first.tile(), ctx.walking().nearestReachable(ctx.objects().name("Tree")).orElseThrow().tile());
    }

    @Test
    public void theGamesCantReachMessageIsRecognised() {
        Simulation sim = Simulation.create(604);
        penTree(sim);
        sim.game().setPlayerTile(at(11, 20));
        ScriptContext ctx = sim.context();
        long mark = ctx.chat().mark();
        assertTrue(ctx.interact(treeAt(ctx, 14, 20), "Chop down"));
        assertTrue(ctx.waitUntil(() -> ctx.walking().unreachableSince(mark)).timeout(Duration.ofSeconds(3)).await().satisfied());
        assertFalse("not before the mark", ctx.walking().unreachableSince(ctx.chat().mark()));
    }

    // ---------------------------------------------------------------- doors and gates

    @Test
    public void theGateThatBlocksTheWayIsOpenedNotANearbyTrapdoor() {
        Simulation sim = Simulation.create(605);
        closeFenceEnd(sim);
        // Close the fence gap with a gate in the middle.
        sim.game().setBlocked(at(18, 14), true);
        sim.game().setBlocked(at(20, 14), true);
        sim.game().addDoor("Gate", at(19, 14));
        // Decoys: a trapdoor right by the straight line to the destination, and a door that
        // blocks nothing (standing in the open).
        sim.game().addDecoyDoor("Trapdoor", at(15, 13));
        sim.game().addDoor("Door", at(10, 11));
        sim.game().setPlayerTile(at(14, 10));
        ScriptContext ctx = sim.context();
        Tile dest = at(13, 19);
        assertTrue(ctx.walking().walkTo(dest, 1, Duration.ofSeconds(60)));
        assertEquals(List.of("Gate@19,14"), sim.game().doorsOpened());
        assertTrue(ctx.player().tile().steps(dest) <= 1);
    }

    @Test
    public void noDoorIsOpenedWhenTheWayIsAlreadyClear() {
        Simulation sim = Simulation.create(606);
        closeFenceEnd(sim);
        sim.game().addDecoyDoor("Trapdoor", at(15, 13));
        sim.game().addDoor("Door", at(16, 12));
        sim.game().setPlayerTile(at(14, 10));
        ScriptContext ctx = sim.context();
        assertFalse(ctx.walking().openDoorTowards(at(13, 19)));
        assertTrue(sim.game().doorsOpened().isEmpty());
        assertTrue(ctx.walking().walkTo(at(13, 19), 1, Duration.ofSeconds(60)));
        assertTrue("walked round through the open gap", sim.game().doorsOpened().isEmpty());
    }

    // ---------------------------------------------------------------- walls (live client collision)

    @Test
    public void aWallBetweenTheStandingTileAndTheObjectMeansItCannotBeReachedFromThere() {
        // Open ground; a tree at (5, 5). Walls (fence edges, not blocked tiles) on its west, south
        // and east edges: only the tile north of it can reach it.
        Tile tree = new Tile(5, 5);
        boolean[] wallNorth = {false};
        CollisionMap map = new CollisionMap() {
            @Override public boolean walkable(int x, int y, int plane) {
                return !(x == 5 && y == 5) && x >= 0 && y >= 0 && x < 20 && y < 20;
            }

            @Override public boolean wallBetween(int x, int y, int plane, int dx, int dy) {
                Tile a = new Tile(x, y), b = new Tile(x + dx, y + dy);
                boolean touchesTree = a.equals(tree) || b.equals(tree);
                Tile other = a.equals(tree) ? b : a;
                return touchesTree && (other.y() != 6 || wallNorth[0]);
            }
        };
        Walking w = walkingOn(map, new Tile(5, 2));
        GameObject obj = object(tree);
        int d = w.reachDistance(obj);
        assertTrue("must go round to the north side: " + d, d >= 4);
        wallNorth[0] = true;
        assertEquals("walled in on every side", -1, w.reachDistance(obj));
    }

    private static GameObject object(Tile t) {
        return (GameObject) Proxy.newProxyInstance(GameObject.class.getClassLoader(), new Class<?>[]{GameObject.class}, (p, m, a) -> switch (m.getName()) {
            case "tile" -> t;
            case "name" -> "Tree";
            case "footprint" -> new org.bbnors.api.model.Area(t.x(), t.y(), t.x(), t.y(), t.plane());
            case "actions" -> List.of("Chop down");
            case "valid" -> true;
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> null;
        });
    }

    /** A Walking over a scripted client: player at {@code me}, collision {@code map}. */
    private static Walking walkingOn(CollisionMap map, Tile me) {
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (p, m, a) -> switch (m.getName()) {
            case "tile" -> me;
            case "animation" -> -1;
            case "moving" -> false;
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> null;
        });
        GameClient client = (GameClient) Proxy.newProxyInstance(GameClient.class.getClassLoader(), new Class<?>[]{GameClient.class}, (p, m, a) -> switch (m.getName()) {
            case "collision" -> map;
            case "localPlayer" -> player;
            case "tick" -> 1;
            case "loaded" -> true;
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            default -> m.getReturnType() == boolean.class ? false : m.getReturnType() == int.class ? 0
                    : List.class.isAssignableFrom(m.getReturnType()) ? List.of() : null;
        });
        Simulation sim = Simulation.create(1);   // only for an engine; the client above is what Walking reads
        GameState state = new GameState(client);
        return new Walking(state, sim.context().engine(), sim.context().interactions(), new Rng(1));
    }
}
