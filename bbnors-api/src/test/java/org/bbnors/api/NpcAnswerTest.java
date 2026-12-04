package org.bbnors.api;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.game.NpcService;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Skill;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.engine.timing.TaskScheduler;
import org.junit.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Phase 4.1: an NPC interaction is VERIFIED only when the expected kind of interface answers it.
 * Any other interface is evidence at most (ACCEPTED when nothing was expected) and is named in the
 * reason. Simulated only.
 */
public class NpcAnswerTest {

    private static final long MS = 1_000_000L;

    /** Next to Phials (and two tiles from the shop keeper): the server answers on the next tick. */
    private static Simulation besidePhials(long seed) {
        Simulation sim = Simulation.create(seed);
        sim.game().setPlayerTile(new Tile(SimulatedGame.BASE_X + 35, SimulatedGame.BASE_Y + 7));
        return sim;
    }

    private static ActionResult step(NpcService.Result r) {
        return r.steps().get(0).result();
    }

    @Test
    public void anUnrelatedInterfaceDoesNotVerifyTalkTo() {
        Simulation sim = besidePhials(301);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();   // Phials never answers
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(1_200 * MS, 60_000 * MS, () -> sim.game().openTanning());
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15));
        t.cancel();
        ActionResult talk = step(r);
        assertEquals(talk.toString(), ActionResult.Status.NOT_VERIFIED, talk.status());
        assertTrue(talk.reason(), talk.reason().contains("no dialogue interface opened"));
        assertTrue(talk.reason(), talk.reason().contains("other interface(s) opened instead: [" + SimulatedGame.GROUP_TANNING + "]"));
    }

    @Test
    public void theExpectedDialogueVerifiesTalkTo() {
        Simulation sim = besidePhials(302);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15));
        ActionResult talk = step(r);
        assertTrue(talk.toString(), talk.verified());
        assertTrue(talk.detail(), talk.detail().contains("dialogue interface opened"));
    }

    @Test
    public void aDelayedAnswerAfterAWalkStillVerifies() {
        Simulation sim = Simulation.create(303);
        sim.game().setPlayerTile(new Tile(SimulatedGame.BASE_X + 28, SimulatedGame.BASE_Y + 9));   // ~7 tiles away
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(20));
        assertTrue(step(r).toString(), step(r).verified());
    }

    @Test
    public void anExpectedShopVerifiesTrade() {
        Simulation sim = besidePhials(304);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 10, false, true);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("shop").interact("Shop keeper", "Trade", NpcService.Expect.SHOP).run(Duration.ofSeconds(15));
        assertTrue(step(r).toString(), step(r).verified());
        assertTrue(step(r).detail(), step(r).detail().contains("shop interface opened"));
    }

    @Test
    public void withoutAnExpectationAnInterfaceIsEvidenceNotProof() {
        Simulation sim = besidePhials(305);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("shop").interact("Shop keeper", "Trade")
                .waitForInterface(KnownInterface.SHOP).run(Duration.ofSeconds(15));
        ActionResult trade = step(r);
        assertEquals(trade.toString(), ActionResult.Status.ACCEPTED, trade.status());
        assertTrue(trade.reason(), trade.reason().contains("evidence, not proof"));
        // ACCEPTED does not stop a flow: the next step still ran and confirmed the shop.
        assertEquals(2, r.steps().size());
        assertTrue(r.steps().get(1).result().verified());
    }

    @Test
    public void theWrongKindOfInterfaceIsNotProof() {
        Simulation sim = besidePhials(306);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("bank?").interact("Shop keeper", "Trade", NpcService.Expect.BANK).run(Duration.ofSeconds(15));
        ActionResult trade = step(r);
        assertEquals(trade.toString(), ActionResult.Status.NOT_VERIFIED, trade.status());
        assertTrue(trade.reason(), trade.reason().contains("other interface(s) opened instead: [" + SimulatedGame.GROUP_SHOP + "]"));
    }

    @Test
    public void aDialogueAlreadyOpenMustChangeToCount() {
        Simulation sim = besidePhials(307);
        ScriptContext ctx = sim.context();
        sim.game().showNpcDialogue("Phials", "Hello again.");
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15));
        assertTrue(step(r).toString(), step(r).verified());
    }

    @Test
    public void aDialogueAlreadyOpenThatNeverChangesIsNotProof() {
        Simulation sim = besidePhials(308);
        ScriptContext ctx = sim.context();
        sim.game().showNpcDialogue("Phials", "Hello again.");
        sim.game().ignoreNextServerResponse();
        sim.game().onLeftPress(1, () -> sim.game().showNpcDialogue("Phials", "Hello again."));   // the click closes it; put it back, same line
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15));
        assertEquals(step(r).toString(), ActionResult.Status.NOT_VERIFIED, step(r).status());
    }

    @Test
    public void aLevelUpBoxDuringTalkToIsNotTheAnswer() {
        Simulation sim = besidePhials(309);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(1_200 * MS, 60_000 * MS, () -> sim.game().showLevelUp(Skill.WOODCUTTING));
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15));
        t.cancel();
        assertEquals(step(r).toString(), ActionResult.Status.NOT_VERIFIED, step(r).status());
    }

    // ---------------------------------------------------------------- Phase 4.2

    @Test
    public void noExpectedCategoryIsSatisfiedByAnotherCategory() {
        // DIALOGUE, SHOP, BANK each against the tanning (production) interface; PRODUCTION against a dialogue.
        int seed = 320;
        for (NpcService.Expect e : List.of(NpcService.Expect.DIALOGUE, NpcService.Expect.SHOP, NpcService.Expect.BANK)) {
            Simulation sim = besidePhials(seed++);
            sim.game().ignoreNextServerResponse();
            TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(1_200 * MS, 60_000 * MS, () -> sim.game().openTanning());
            ActionResult r = step(sim.context().services().flow("talk").interact("Phials", "Talk-to", e).run(Duration.ofSeconds(15)));
            t.cancel();
            assertEquals(e + ": " + r, ActionResult.Status.NOT_VERIFIED, r.status());
            assertTrue(e + ": " + r.reason(), r.reason().contains("other interface(s) opened instead: [" + SimulatedGame.GROUP_TANNING + "]"));
        }
        Simulation sim = besidePhials(seed);
        sim.game().ignoreNextServerResponse();
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(1_200 * MS, 60_000 * MS,
                () -> sim.game().showNpcDialogue("Ellis", "Hello there."));
        ActionResult r = step(sim.context().services().flow("talk").interact("Phials", "Talk-to", NpcService.Expect.PRODUCTION).run(Duration.ofSeconds(15)));
        t.cancel();
        assertEquals("PRODUCTION vs a dialogue: " + r, ActionResult.Status.NOT_VERIFIED, r.status());
        assertTrue(r.reason(), r.reason().contains("no production interface opened"));
    }

    @Test
    public void anUnrelatedInventoryChangeDoesNotHideTheNpcsAnswer() {
        Simulation sim = besidePhials(331);
        ScriptContext ctx = sim.context();
        // Coins keep arriving while Phials answers: the answer (a dialogue) must still be seen.
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(300 * MS, 300 * MS,
                () -> sim.game().giveItem(SimulatedGame.COINS, "Coins", 1, false, true));
        ActionResult r = step(ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15)));
        t.cancel();
        assertTrue(r.toString(), r.verified());
        assertTrue(r.detail(), r.detail().contains("dialogue interface opened"));
    }

    @Test
    public void otherIsAnExplicitChoiceForAnyInterface() {
        Simulation sim = besidePhials(310);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("shop").interact("Shop keeper", "Trade", NpcService.Expect.OTHER).run(Duration.ofSeconds(15));
        assertTrue(step(r).toString(), step(r).verified());
    }
}
