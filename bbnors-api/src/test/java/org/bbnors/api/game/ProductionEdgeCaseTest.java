package org.bbnors.api.game;

import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.engine.timing.TaskScheduler;
import org.junit.Test;

import java.time.Duration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Phase 4.1: production outcomes stay conservative. COMPLETED needs the requested work to have
 * happened (not an unrelated item appearing, not production merely stopping); everything else is
 * reported for what it is. Simulated only (fletching arrow shafts: 1 log -> 15 shafts per action).
 */
public class ProductionEdgeCaseTest {

    private static final long MS = 1_000_000L;

    private static Simulation fletching(long seed, int logs) {
        Simulation sim = Simulation.create(seed);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", logs, false, false);
        return sim;
    }

    private static ProductionResult produce(Simulation sim, int quantity) {
        ScriptContext ctx = sim.context();
        assertTrue(ctx.inventory().useOnItem("Knife", "Logs").verified());
        assertTrue(ctx.production().waitOpen(Duration.ofSeconds(2)).met());
        return ctx.production().produce("Arrow shafts", quantity, "Arrow shaft", Duration.ofSeconds(60));
    }

    /** Runs {@code r} once, as soon as the inventory holds at least {@code shafts} arrow shafts. */
    private static TaskScheduler.Task whenShafts(Simulation sim, int shafts, Runnable r) {
        boolean[] done = {false};
        return sim.clock().scheduler().scheduleAtFixedRate(50 * MS, 50 * MS, () -> {
            if (!done[0] && count(sim, SimulatedGame.ARROW_SHAFT) >= shafts) {
                done[0] = true;
                r.run();
            }
        });
    }

    private static int count(Simulation sim, int id) {
        return sim.game().inventory().stream().filter(i -> i.id() == id).mapToInt(i -> i.quantity()).sum();
    }

    private static int logsLeft(Simulation sim) {
        return count(sim, SimulatedGame.LOGS);
    }

    @Test
    public void variableYieldsDoNotCompleteEarly() {
        Simulation sim = fletching(401, 6);
        sim.game().setProductionYields(15, 30, 15, 15);   // the 2nd action yields double
        ProductionResult r = produce(sim, 3);
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals("all three actions happened before COMPLETED", 3, 6 - logsLeft(sim));
        assertEquals(60, r.produced());
    }

    @Test
    public void anUnrelatedGainOfTheProductIsNotCounted() {
        Simulation sim = fletching(402, 6);
        // After the first action, 15 more shafts arrive from elsewhere (a pickup, a trade...).
        TaskScheduler.Task t = whenShafts(sim, 15, () -> sim.clock().scheduler().schedule(300 * MS,
                () -> sim.game().giveItem(SimulatedGame.ARROW_SHAFT, "Arrow shaft", 15, false, true)));
        ProductionResult r = produce(sim, 3);
        t.cancel();
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals("three real actions, not two plus a gift", 3, 6 - logsLeft(sim));
        assertEquals("the gift is not production", 45, r.produced());
    }

    @Test
    public void allModeThatStopsWithMaterialsLeftIsNotCompleted() {
        Simulation sim = fletching(403, 6);
        TaskScheduler.Task t = whenShafts(sim, 30, () -> sim.game().interruptProduction());
        ProductionResult r = produce(sim, Production.ALL);
        t.cancel();
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(30, r.produced());
        assertTrue(r.reason(), r.reason().contains("materials left: Logs 4"));
    }

    @Test
    public void allModeThatUsesUpTheMaterialsIsCompleted() {
        Simulation sim = fletching(404, 3);
        ProductionResult r = produce(sim, Production.ALL);
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals(45, r.produced());
        assertEquals(0, logsLeft(sim));
    }

    @Test
    public void stoppingWhileUnderAttackIsAnInterruption() {
        Simulation sim = fletching(405, 6);
        TaskScheduler.Task t = whenShafts(sim, 15, () -> {
            sim.game().setPlayerHealthBar(0.7);   // being hit
            sim.game().interruptProduction();
        });
        ProductionResult r = produce(sim, 5);
        t.cancel();
        assertEquals(r.toString(), ProductionResult.Outcome.INTERRUPTED, r.outcome());
        assertTrue(r.reason(), r.reason().contains("health bar"));
        assertEquals(15, r.produced());
    }

    @Test
    public void failedActionsAreReportedNotHidden() {
        Simulation sim = fletching(406, 4);
        sim.game().failNextProductions(1);   // the first log is ruined
        ProductionResult r = produce(sim, 4);
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(45, r.produced());
        assertTrue(r.reason(), r.reason().contains("1 action(s) used materials without producing Arrow shaft"));
    }

    @Test
    public void startedButNothingProduced() {
        Simulation sim = fletching(407, 2);
        sim.game().failNextProductions(2);
        ProductionResult r = produce(sim, 2);
        assertEquals(r.toString(), ProductionResult.Outcome.NOTHING_PRODUCED, r.outcome());
        assertTrue(r.reason(), r.reason().contains("2 action(s) used materials without producing Arrow shaft"));
    }

    @Test
    public void stoppingShortOfTheQuantityIsPartial() {
        Simulation sim = fletching(408, 2);
        ProductionResult r = produce(sim, 5);
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(30, r.produced());
        assertTrue(r.reason(), r.reason().contains("2 of 5 actions"));
    }

    @Test
    public void twoActionsSeenAsOneStepDoNotOverstateCompletion() {
        // Only 2 logs, but the 2nd step shows 30 shafts: by item count (45 = 3 x 15) the run looks
        // complete, yet only 2 actions happened. An inferred yield needs one step per action.
        Simulation sim = fletching(410, 2);
        sim.game().setProductionYields(15, 30);
        ProductionResult r = produce(sim, 3);
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(45, r.produced());
    }

    @Test
    public void makeAllInterruptedByCombatIsNotCompleted() {
        Simulation sim = fletching(411, 6);
        TaskScheduler.Task t = whenShafts(sim, 15, () -> {
            sim.game().setPlayerHealthBar(0.6);
            sim.game().interruptProduction();
        });
        ProductionResult r = produce(sim, Production.ALL);
        t.cancel();
        assertEquals(r.toString(), ProductionResult.Outcome.INTERRUPTED, r.outcome());
        assertEquals(15, r.produced());
    }

    @Test
    public void aKnownYieldStillCompletesInOneStep() {
        Simulation sim = Simulation.create(409);
        sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 5, false, false);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 50, false, true);
        sim.game().openTanning();
        ProductionResult r = sim.context().production().produce("Soft leather", 5, "Leather", 1, Duration.ofSeconds(15));
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals(5, r.produced());
    }
}
