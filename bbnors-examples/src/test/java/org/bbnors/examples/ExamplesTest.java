package org.bbnors.examples;

import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptRunner;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The examples are also integration scenarios: they must work across several seeds. */
public class ExamplesTest {

    @Test
    public void examplesAreDiscoveredThroughServiceLoader() {
        org.bbnors.api.script.ScriptRegistry r = new org.bbnors.api.script.ScriptRegistry();
        assertEquals(7, r.discover(getClass().getClassLoader()));
        assertEquals(java.util.List.of("api-smoke", "chickens", "goblins", "interface-probe", "stats-probe", "web-recorder", "woodcutter"), r.ids());
        assertTrue(r.create("woodcutter") instanceof Woodcutter);
    }

    @Test
    public void woodcutterSkipsATreeTheGameSaysItCannotReach() {
        Simulation sim = Simulation.create(11);
        Tile refused = new Tile(SimulatedGame.BASE_X + 14, SimulatedGame.BASE_Y + 20);
        sim.game().refuseReach(refused);   // nearest by every measure, but the game says "I can't reach that!"
        sim.game().setPlayerTile(new Tile(SimulatedGame.BASE_X + 12, SimulatedGame.BASE_Y + 20));
        ScriptRunner r = sim.runner(new Woodcutter());
        r.runInline(60);
        assertEquals(0, r.errors());
        GameObject tree = sim.context().objects().name("Tree").where(t -> t.tile().equals(refused)).first().orElseThrow();
        assertTrue("the refused tree is being skipped", sim.context().walking().isMarkedUnreachable(tree));
        assertTrue("it chopped other trees instead: " + sim.game().inventory(),
                sim.game().inventory().stream().anyMatch(i -> i.name().equals("Logs")) || sim.game().itemsBanked() > 0);
    }

    @Test
    public void woodcutterIgnoresAFencedInTree() {
        Simulation sim = Simulation.create(12);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx != 0 || dy != 0) sim.game().setBlocked(new Tile(SimulatedGame.BASE_X + 14 + dx, SimulatedGame.BASE_Y + 20 + dy), true);
            }
        }
        sim.game().setPlayerTile(new Tile(SimulatedGame.BASE_X + 11, SimulatedGame.BASE_Y + 20));
        ScriptRunner r = sim.runner(new Woodcutter());
        r.runInline(60);
        assertEquals(0, r.errors());
        assertTrue("it chopped reachable trees: " + sim.game().inventory(),
                sim.game().inventory().stream().anyMatch(i -> i.name().equals("Logs")) || sim.game().itemsBanked() > 0);
    }

    @Test
    public void woodcutterBanksAcrossSeeds() {
        for (long seed : new long[]{1, 2, 3}) {
            Simulation sim = Simulation.create(seed);
            ScriptRunner r = sim.runner(new Woodcutter());
            assertEquals(ScriptRunner.State.STOPPED, r.runInline(500));
            assertEquals("seed " + seed, 0, r.errors());
            assertTrue("seed " + seed + " banked " + sim.game().itemsBanked(), sim.game().itemsBanked() >= 27);
        }
    }

    @Test
    public void shippedExampleConfigurationLoadsWithoutProblems() throws Exception {
        java.nio.file.Path cfgFile = java.nio.file.Path.of("../config/bbnors.example.properties");
        org.bbnors.core.config.Config cfg = org.bbnors.core.config.Config.load(Simulation.schema(), cfgFile);
        assertTrue(cfg.problems().toString(), cfg.problems().isEmpty());
        java.util.Properties p = new java.util.Properties();
        try (var r = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of("../config/profiles.example.properties"))) {
            p.load(r);
        }
        org.bbnors.motion.MovementProfiles profiles = new org.bbnors.motion.MovementProfiles();
        assertTrue(profiles.load(p).isEmpty());
        assertEquals(5, profiles.get("interface").bezierDegree());
        assertTrue(new org.bbnors.engine.timing.TimingProfiles().load(p).isEmpty());
    }

    @Test
    public void chickenFighterHitsMovingTargetsAndLoots() {
        for (long seed : new long[]{1, 2}) {
            Simulation sim = Simulation.create(seed);
            ScriptRunner r = sim.runner(new ChickenFighter());
            assertEquals(ScriptRunner.State.STOPPED, r.runInline(150));
            assertEquals(0, r.errors());
            assertTrue("seed " + seed + " looted feathers", sim.context().inventory().count("Feather") > 0);
        }
    }

    @Test
    public void apiSmokeRunsCleanlyInTheSimulator() {
        Simulation sim = Simulation.create(11);
        ScriptRunner r = sim.runner(new ApiSmoke());
        assertEquals(ScriptRunner.State.STOPPED, r.runInline(20));
        assertTrue(sim.context().chat().lastGame().orElseThrow().contains("woodcutter's axe"));   // examine text arrived
        assertTrue(sim.context().inventory().selected().isEmpty());                              // deselected again
    }

    @Test
    public void interfaceProbeIsReadOnlyAndRunsCleanly() {
        Simulation sim = Simulation.create(12);
        sim.game().openTanning();
        ScriptRunner r = sim.runner(new InterfaceProbe());
        r.runInline(3);
        assertEquals(0, r.errors());
        assertEquals(0, sim.game().misclicks());
        assertTrue(sim.context().interfaces().isOpen(org.bbnors.api.model.KnownInterface.TANNING));   // it never clicked
    }
}
