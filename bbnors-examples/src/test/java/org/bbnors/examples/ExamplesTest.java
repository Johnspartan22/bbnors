package org.bbnors.examples;

import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptRunner;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The examples are also integration scenarios: they must work across several seeds. */
public class ExamplesTest {

    @Test
    public void examplesAreDiscoveredThroughServiceLoader() {
        org.bbnors.api.script.ScriptRegistry r = new org.bbnors.api.script.ScriptRegistry();
        assertEquals(15, r.discover(getClass().getClassLoader()));
        assertEquals(java.util.List.of("api-smoke", "chickens", "goblins", "interface-probe",
                "rimmington-clay", "rimmington-copper", "rimmington-gold", "rimmington-iron",
                "rimmington-power-copper", "rimmington-power-iron", "rimmington-power-tin", "rimmington-tin",
                "stats-probe", "web-recorder", "woodcutter"), r.ids());
        assertEquals(Miner.Mode.DEPOSIT_BOX, ((Miner) r.create("rimmington-iron")).mode());
        assertEquals(Miner.Mode.DROP, ((Miner) r.create("rimmington-power-iron")).mode());
        assertTrue(r.create("woodcutter") instanceof Woodcutter);
        assertEquals(java.util.List.of("Copper rocks"), ((Miner) r.create("rimmington-copper")).rockNames());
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

    // ---------------------------------------------------------------- reachability in the combat scripts and the miner

    /** Fences in every tile around {@code (bx, by)} (offsets from the sim's base). */
    private static void penIn(Simulation sim, int bx, int by) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx != 0 || dy != 0) sim.game().setBlocked(new Tile(SimulatedGame.BASE_X + bx + dx, SimulatedGame.BASE_Y + by + dy), true);
            }
        }
    }

    @Test
    public void chickenFighterIgnoresAPennedInChicken() {
        for (long seed : new long[]{1, 2}) {
            Simulation sim = Simulation.create(seed);
            penIn(sim, 9, 10);   // the chicken nearest the start tile, fenced in: it can't wander out either
            ScriptRunner r = sim.runner(new ChickenFighter());
            assertEquals(ScriptRunner.State.STOPPED, r.runInline(150));
            assertEquals(0, r.errors());
            assertTrue("seed " + seed + ": fought the free chickens and looted", sim.context().inventory().count("Feather") > 0);
            Npc penned = sim.context().npcs().name("Chicken").where(n -> n.index() == 0).first().orElseThrow();
            assertEquals("the penned chicken was never hit", 1.0, penned.health(), 0.0);
            // Before the fix it kept clicking the penned chicken: ~30 "I can't reach that!" in 150 loops.
            assertEquals("never clicked the penned chicken", 0, cantReach(sim));
        }
    }

    private static long cantReach(Simulation sim) {
        return sim.context().chat().messages().stream().filter(m -> m.text().contains("can't reach")).count();
    }

    private static final Tile MINE = new Tile(SimulatedGame.BASE_X + 14, SimulatedGame.BASE_Y + 6);

    /** Copper next to the start tile, tin nearer still; a pickaxe and an empty inventory. */
    private static Simulation mine(long seed) {
        Simulation sim = Simulation.create(seed);
        SimulatedGame g = sim.game();
        g.addRock("Tin rocks", new Tile(SimulatedGame.BASE_X + 9, SimulatedGame.BASE_Y + 7), 438, "Tin ore");
        g.addRock("Copper rocks", new Tile(SimulatedGame.BASE_X + 11, SimulatedGame.BASE_Y + 6), 436, "Copper ore");
        g.addRock("Copper rocks", new Tile(SimulatedGame.BASE_X + 14, SimulatedGame.BASE_Y + 5), 436, "Copper ore");
        g.addRock("Copper rocks", new Tile(SimulatedGame.BASE_X + 17, SimulatedGame.BASE_Y + 7), 436, "Copper ore");
        g.clearInventory();
        g.giveItem(SimulatedGame.BRONZE_PICKAXE, "Bronze pickaxe", 1, false, false);
        return sim;
    }

    private static Miner copperMiner() {
        return new Miner(org.bbnors.api.web.Place.spot("Sim mine", MINE.x(), MINE.y(), 0), null, "Copper rocks");
    }

    @Test
    public void minerMinesOnlyTheChosenRockAndBanksItKeepingThePickaxe() {
        for (long seed : new long[]{1, 2, 3}) {
            Simulation sim = mine(seed);
            ScriptRunner r = sim.runner(copperMiner());
            assertEquals(ScriptRunner.State.STOPPED, r.runInline(600));
            assertEquals("seed " + seed, 0, r.errors());
            List<Item> bank = sim.game().bank();
            int copper = bank.stream().filter(i -> i.name().equals("Copper ore")).mapToInt(Item::quantity).sum();
            assertTrue("seed " + seed + " banked a full load of copper: " + bank, copper >= 27);
            assertTrue("never mined tin: " + bank, bank.stream().noneMatch(i -> i.name().equals("Tin ore")));
            assertTrue("kept the pickaxe", sim.context().inventory().contains("Bronze pickaxe"));
        }
    }

    @Test
    public void minerSkipsARockTheGameSaysItCannotReach() {
        Simulation sim = mine(4);
        Tile refused = new Tile(SimulatedGame.BASE_X + 11, SimulatedGame.BASE_Y + 6);
        sim.game().refuseReach(refused);   // nearest copper, but the game says "I can't reach that!"
        ScriptRunner r = sim.runner(copperMiner());
        r.runInline(60);
        assertEquals(0, r.errors());
        GameObject rock = sim.context().objects().where(o -> o.tile().equals(refused)).first().orElseThrow();
        assertTrue("the refused rock is being skipped", sim.context().walking().isMarkedUnreachable(rock));
        assertTrue("mined the other copper rocks: " + sim.game().inventory(), sim.context().inventory().count("Copper ore") > 0);
    }

    @Test
    public void minerIgnoresAFencedInRock() {
        Simulation sim = mine(5);
        penIn(sim, 11, 6);   // nearest copper rock, fenced in
        ScriptRunner r = sim.runner(copperMiner());
        r.runInline(60);
        assertEquals(0, r.errors());
        assertTrue("mined the reachable copper rocks: " + sim.game().inventory(), sim.context().inventory().count("Copper ore") > 0);
        assertEquals("never clicked the fenced-in rock", 0, cantReach(sim));
    }

    @Test
    public void minerStopsWithoutAPickaxeAnywhere() {
        Simulation sim = mine(6);
        sim.game().clearInventory();   // none held, none in the bank
        ScriptRunner r = sim.runner(copperMiner());
        assertEquals(ScriptRunner.State.STOPPED, r.runInline(40));
        assertEquals(0, r.errors());
        assertEquals(0, sim.context().inventory().count("Copper ore"));
    }

    private static Miner copperMiner(Miner.Mode mode) {
        return new Miner(mode, org.bbnors.api.web.Place.spot("Sim mine", MINE.x(), MINE.y(), 0), null, "Copper rocks");
    }

    private static int bankCount(Simulation sim, String name) {
        return sim.game().bank().stream().filter(i -> i.name().equals(name)).mapToInt(Item::quantity).sum();
    }

    @Test
    public void depositBoxMinerStoresFullLoadsInTheDepositBox() {
        for (long seed : new long[]{1, 2}) {
            Simulation sim = mine(seed);
            // A deposit box much nearer the rocks than the bank booth.
            sim.game().addDepositBox(new Tile(SimulatedGame.BASE_X + 15, SimulatedGame.BASE_Y + 3));
            ScriptRunner r = sim.runner(copperMiner(Miner.Mode.DEPOSIT_BOX));
            r.runInline(600);
            assertEquals("seed " + seed, 0, r.errors());
            assertTrue("seed " + seed + " stored a full load: " + sim.game().bank(), bankCount(sim, "Copper ore") >= 27);
            assertTrue("kept the pickaxe", sim.context().inventory().contains("Bronze pickaxe"));
            assertFalse("deposit box closed again", sim.context().depositBox().isOpen());
        }
    }

    @Test
    public void powerMinerDropsTheOreAndKeepsMining() {
        Simulation sim = mine(7);
        Miner m = copperMiner(Miner.Mode.DROP);
        ScriptRunner r = sim.runner(m);
        r.runInline(700);
        assertEquals(0, r.errors());
        assertTrue("mined more than one inventory: " + m.oresMined(), m.oresMined() > 27);
        assertEquals("nothing banked", 0, bankCount(sim, "Copper ore"));
        assertTrue("kept the pickaxe", sim.context().inventory().contains("Bronze pickaxe"));
        assertTrue("ore on the ground", sim.context().groundItems().name("Copper ore").exists());
    }

    @Test
    public void aBrokenPickaxeIsSwappedForOneFromTheBank() {
        for (Miner.Mode mode : Miner.Mode.values()) {
            Simulation sim = mine(8);
            sim.game().clearInventory();
            sim.game().giveItem(468, "Broken pickaxe (bronze)", 1, false, false);
            sim.game().addToBank(SimulatedGame.BRONZE_PICKAXE, "Bronze pickaxe", 1);
            ScriptRunner r = sim.runner(copperMiner(mode));
            r.runInline(80);
            assertEquals(mode + "", 0, r.errors());
            assertTrue(mode + ": wielding the new pickaxe " + sim.context().equipment().items(),
                    sim.context().equipment().isEquipped("Bronze pickaxe"));
            assertFalse(mode + ": the broken one is gone from the inventory", sim.context().inventory().contains("Broken pickaxe (bronze)"));
            assertEquals(mode + ": the broken one went into the bank", 1, bankCount(sim, "Broken pickaxe (bronze)"));
            assertTrue(mode + ": mining again", sim.context().inventory().count("Copper ore") > 0);
        }
    }

    @Test
    public void aPickaxeAboveYourMiningLevelIsSwappedForOneYouCanUse() {
        Simulation sim = mine(9);
        sim.game().clearInventory();
        sim.game().giveItem(1275, "Rune pickaxe", 1, false, false);   // needs Mining 41; the sim account is level 1
        sim.game().addToBank(SimulatedGame.BRONZE_PICKAXE, "Bronze pickaxe", 1);
        ScriptRunner r = sim.runner(copperMiner(Miner.Mode.DROP));
        r.runInline(80);
        assertEquals(0, r.errors());
        assertTrue(sim.context().equipment().isEquipped("Bronze pickaxe"));
        assertEquals("rune pickaxe banked, not dropped", 1, bankCount(sim, "Rune pickaxe"));
        assertTrue(sim.context().inventory().count("Copper ore") > 0);
    }

    @Test
    public void rimmingtonMineIsOnTheWalkingWebFromDraynorBank() {
        org.bbnors.api.web.WebGraph web = org.bbnors.api.web.WebGraph.defaultWeb();
        assertTrue("deposit box on the web",
                !web.route(RimmingtonMiner.MINE.tile(), org.bbnors.api.web.Places.PORT_SARIM_DEPOSIT_BOX.tile(), 10).isEmpty());
        assertTrue("there and back",
                !web.route(org.bbnors.api.web.Places.DRAYNOR_BANK.tile(), RimmingtonMiner.MINE.tile(), 10).isEmpty()
                        && !web.route(RimmingtonMiner.MINE.tile(), org.bbnors.api.web.Places.DRAYNOR_BANK.tile(), 10).isEmpty());
    }
}
