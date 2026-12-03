package org.bbnors.api;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionState;
import org.bbnors.api.actions.ActionView;
import org.bbnors.api.game.Dialogue;
import org.bbnors.api.game.NpcService;
import org.bbnors.api.game.ProductionResult;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;

import static org.bbnors.api.InterfacesAndDialogueTest.nearServices;
import static org.bbnors.api.InterfacesAndDialogueTest.npc;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Phase 3 corrections: each test pins one previously wrong outcome. Simulated only. */
public class ReliabilityTest {

    private static Simulation fletching(long seed, int logs) {
        Simulation sim = Simulation.create(seed);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", logs, false, false);
        return sim;
    }

    private static void openMakeX(ScriptContext ctx) {
        assertTrue(ctx.inventory().useOnItem("Knife", "Logs").verified());
        assertTrue(ctx.production().waitOpen(Duration.ofSeconds(2)).met());
    }

    // ------------------------------------------------------------------ production (D4, D5)

    @Test
    public void refusalThatClosesTheMenuIsNotSuccess() {
        Simulation sim = fletching(1, 2);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ActionResult r = ctx.production().make("Shortbow (u)", 1);   // needs Fletching 5
        assertFalse(r.toString(), r.verified());
        assertTrue(r.reason(), r.reason().contains("You need a Fletching level of 5"));
        assertEquals(2, ctx.inventory().count("Logs"));
    }

    @Test
    public void producedItemsAreCountedPerActionNotPerItem() {
        Simulation sim = fletching(2, 5);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ProductionResult r = ctx.production().produce("Arrow shafts", 2, "Arrow shaft", Duration.ofSeconds(30));
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals(30, r.produced());
        assertEquals(15, r.perAction());
        assertEquals(2, r.actions());
        // Before Phase 3, a quantity of 2 was compared with items and "completed" after the first 15.
    }

    @Test
    public void partialProductionIsNotReportedAsComplete() {
        Simulation sim = fletching(3, 3);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ProductionResult r = ctx.production().produce("Arrow shafts", 5, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(45, r.produced());
        assertEquals(3, r.actions());
        assertTrue(r.reason(), r.reason().contains("3 of 5 actions"));

        Simulation again = fletching(4, 3);
        ScriptContext c2 = again.context();
        openMakeX(c2);
        ActionResult viaMakeAndWait = c2.production().makeAndWait("Arrow shafts", 5, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(ActionResult.Status.NOT_VERIFIED, viaMakeAndWait.status());
        assertTrue(viaMakeAndWait.reason(), viaMakeAndWait.reason().startsWith("PARTIAL"));
    }

    @Test
    public void levelUpInterruptsProduction() {
        Simulation sim = fletching(5, 5);
        sim.game().setSkill(Skill.FLETCHING, 80, 1);   // 3 xp short of level 2; one log gives 5
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ProductionResult r = ctx.production().produce("Arrow shafts", 5, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(r.toString(), ProductionResult.Outcome.INTERRUPTED, r.outcome());
        assertEquals(15, r.produced());
        assertTrue(r.reason(), r.reason().contains("LEVEL_UP"));
        assertEquals(Dialogue.Type.LEVEL_UP, ctx.dialogue().type());
        assertTrue(ctx.dialogue().continueDialogue().verified());   // dismiss, as a script would
    }

    @Test
    public void timeoutAndNothingStartedAreDistinguished() {
        Simulation sim = fletching(6, 20);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ProductionResult t = ctx.production().produce("Arrow shafts", 20, "Arrow shaft", Duration.ofSeconds(3));
        assertEquals(t.toString(), ProductionResult.Outcome.TIMED_OUT, t.outcome());
        assertTrue(t.produced() > 0);

        Simulation none = fletching(7, 1);
        ScriptContext c2 = none.context();
        ProductionResult n = c2.production().produce("Arrow shafts", 1, "Arrow shaft", Duration.ofSeconds(3));
        assertEquals(ProductionResult.Outcome.NOT_STARTED, n.outcome());
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, n.start().status());
    }

    // ------------------------------------------------------------------ dialogue (D9, D10, D8)

    @Test
    public void droppedKeystrokeIsNotSubmitted() {
        Simulation sim = fletching(8, 5);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ctx.interfaces().query(KnownInterface.MAKE_X).label("X").first()
                .ifPresent(x -> assertTrue(ctx.interfaces().click(x, null).accepted()));
        sim.game().dropKeystrokes(1);
        ActionResult r = ctx.dialogue().enterAmount(25);
        assertEquals(ActionResult.Status.NOT_VERIFIED, r.status());
        assertTrue(r.reason(), r.reason().contains("input shows '5', expected '25': not submitted"));
        assertTrue(ctx.dialogue().isInputOpen());   // left open for the caller to decide
    }

    @Test
    public void optionSelectionClicksTheRowWhoseTextMatched() {
        Simulation sim = nearServices(9);
        ScriptContext ctx = sim.context();
        assertTrue(ctx.interact(npc(ctx, "Tanner"), "Talk-to"));
        ctx.dialogue().waitForOpen(Duration.ofSeconds(8));
        ctx.dialogue().continueUntilOptions(Duration.ofSeconds(5));
        ActionResult r = ctx.dialogue().select("weak stuff");
        assertTrue(r.toString(), r.verified());
        assertEquals("Leather is rather weak stuff.", ctx.dialogue().text());   // the player said the chosen line
    }

    @Test
    public void stoppingDuringADialogueActionCancelsItInTheTracker() {
        Simulation sim = Simulation.create(10);
        ScriptContext ctx = sim.context();
        sim.game().showNpcDialogue("Hans", "Hello.");
        Thread.currentThread().interrupt();   // ScriptRunner.stop() interrupts the script thread
        try {
            ctx.dialogue().continueDialogue();
            fail("expected CancellationException");
        } catch (CancellationException expected) {
            // stopped, not "failed"
        } finally {
            Thread.interrupted();
        }
        List<ActionView> recent = ctx.actions().snapshot().recent();
        ActionView last = recent.get(recent.size() - 1);
        assertEquals("Dialogue.continueDialogue", last.method());
        assertEquals(ActionState.CANCELLED, last.state());
    }

    // ------------------------------------------------------------------ inventory (D6, stale slots)

    @Test
    public void staleSlotIsNotClicked() {
        Simulation sim = fletching(11, 1);
        ScriptContext ctx = sim.context();
        Item knife = ctx.inventory().first("Knife").orElseThrow();
        Item stale = new Item(SimulatedGame.LOGS, "Logs", 1, knife.slot(), List.of("Use"));   // wrong item for that slot now
        ActionResult r = ctx.inventory().select(stale);
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, r.status());
        assertTrue(r.reason(), r.reason().contains("no longer in slot"));
        assertFalse(ctx.inventory().hasSelection());
    }

    @Test
    public void useOnWithNoEffectClearsTheSelection() {
        Simulation sim = fletching(12, 1);
        ScriptContext ctx = sim.context();
        ActionResult r = ctx.inventory().useOnItem("Bronze axe", "Knife");
        assertFalse(r.toString(), r.verified());
        assertEquals("game: Nothing interesting happens.", r.reason());
        assertFalse(ctx.inventory().hasSelection());
    }

    // ------------------------------------------------------------------ NPC services (D12)

    @Test
    public void partialExchangeIsReportedEarlyAndAsPartial() {
        Simulation sim = nearServices(13);
        sim.game().clearInventory();
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 100, false, true);
        sim.game().giveItem(SimulatedGame.IRON_ORE_NOTED, "Iron ore", 20, true, true);
        for (int i = 0; i < 23; i++) sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 1, false, false);
        ScriptContext ctx = sim.context();
        assertEquals(3, ctx.inventory().emptySlots());

        long t0 = ctx.engine().clock().nanos();
        NpcService.Result r = ctx.services().flow("Unnote 5 with room for 3")
                .useItemOn("Iron ore", true, "Phials")
                .selectOption("Exchange 5")
                .expectGain("Iron ore", false, 5)
                .run(Duration.ofSeconds(30));
        long ms = (ctx.engine().clock().nanos() - t0) / 1_000_000;
        assertFalse(r.success());
        assertTrue(r.toString(), r.partial());
        assertEquals(3, r.delta().change("Iron ore", false));
        assertTrue(r.reason(), r.reason().startsWith("partial: expected [+5 Iron ore]"));
        assertTrue("took " + ms + " ms, should stop well before the 30 s timeout", ms < 15_000);
    }

    @Test
    public void refusalPhrasesAreShared() {
        assertEquals(org.bbnors.api.game.Chat.REFUSAL_HINTS, NpcService.FAILURE_MESSAGES);
        assertTrue(NpcService.FAILURE_MESSAGES.contains("nothing interesting happens"));
    }

    // ------------------------------------------------------------------ Phase 3 review: production outcomes

    @Test
    public void hugeQuantityDoesNotOverflowIntoCompleted() {
        Simulation sim = fletching(14, 2);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        // 200,000,000 x 15 overflows an int (it used to wrap negative and count as "completed").
        ProductionResult r = ctx.production().produce("Arrow shafts", 200_000_000, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(30, r.produced());
    }

    @Test
    public void runThatStoppedBeforeTheTimeoutIsNotCalledTimedOut() {
        Simulation sim = fletching(15, 1);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        // One log: done after ~1 tick, then idle. The timeout ends before the 6-tick stall check would.
        ProductionResult r = ctx.production().produce("Arrow shafts", 5, "Arrow shaft", Duration.ofMillis(3500));
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertEquals(15, r.produced());
        assertTrue(r.reason(), r.reason().contains("idle when the 3500 ms timeout ran out"));
    }

    @Test
    public void wrongProducedItemNameIsExplained() {
        Simulation sim = fletching(16, 2);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ProductionResult r = ctx.production().produce("Arrow shafts", 2, "Arrow shafts", Duration.ofSeconds(20));   // item is "Arrow shaft"
        assertEquals(r.toString(), ProductionResult.Outcome.NOTHING_PRODUCED, r.outcome());
        assertEquals(0, r.produced());
        assertTrue(r.reason(), r.reason().contains("no 'Arrow shafts' appeared: check the produced item's name"));
    }

    @Test
    public void everyOutcomeIsDistinctAndRefusalsAreFlagged() {
        assertEquals(6, ProductionResult.Outcome.values().length);
        Simulation sim = fletching(17, 2);
        ScriptContext ctx = sim.context();
        openMakeX(ctx);
        ProductionResult refused = ctx.production().produce("Shortbow (u)", 1, "Shortbow (u)", Duration.ofSeconds(10));
        assertEquals(refused.toString(), ProductionResult.Outcome.NOT_STARTED, refused.outcome());
        assertTrue(refused.refused());
        assertTrue(refused.reason(), refused.reason().contains("You need a Fletching level of 5"));
        assertEquals(0, refused.produced());
        assertEquals(0, refused.actions());
    }
}
