package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.engine.timing.TaskScheduler;
import org.junit.Test;

import java.time.Duration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Regression tests from the Phase 4 pre-review (2026-12-03). Each test reproduces a defect found
 * in a734f52: evidence that has nothing to do with the action must not make it look verified,
 * and production must not stop watching (or be counted wrong) because of unrelated events.
 */
public class ReviewRegressionTest {

    private static final long MS = 1_000_000L;

    private static Simulation fletching(long seed, int logs) {
        Simulation sim = Simulation.create(seed);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", logs, false, false);
        return sim;
    }

    /** Unrelated server messages every {@code periodMs} (pet, ring, timer... none mention the items used). */
    private static TaskScheduler.Task noise(Simulation sim, long periodMs) {
        String[] lines = {"You have a funny feeling like you're being followed.", "Your ring of recoil has shattered.",
                "A strange feeling washes over you."};
        int[] i = {0};
        return sim.clock().scheduler().scheduleAtFixedRate(periodMs * MS, periodMs * MS,
                () -> sim.game().addGameMessage(lines[i[0]++ % lines.length]));
    }

    // ------------------------------------------------------------------ R1: unrelated GAME messages

    @Test
    public void unrelatedGameMessagesDoNotVerifyAUseTheGameIgnored() {
        Simulation sim = fletching(101, 1);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();      // the click is taken, the game never answers
        TaskScheduler.Task n = noise(sim, 400);
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        n.cancel();
        assertFalse("an unrelated message verified it: " + r, r.verified());
        assertTrue(r.reason(), r.reason().startsWith("no reaction"));
        assertTrue("ignored evidence is reported: " + r.reason(), r.reason().contains("ignored"));
    }

    @Test
    public void unrelatedMessageBeforeTheRealResponseIsNotTheEvidence() {
        Simulation sim = fletching(102, 1);
        ScriptContext ctx = sim.context();
        TaskScheduler.Task n = noise(sim, 100);
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        n.cancel();
        assertTrue(r.toString(), r.verified());
        assertTrue("verified by the Make-X menu, not by noise: " + r.detail(), r.detail().contains("interface opened"));
    }

    @Test
    public void aMessageNamingTheItemsStillCounts() {
        Simulation sim = fletching(103, 1);
        ScriptContext ctx = sim.context();
        GameReaction r = GameReaction.capture(ctx.game(), GameReaction.Subject.of(java.util.List.of("Tinderbox", "Logs"), java.util.Set.of()));
        sim.game().addGameMessage("A strange feeling washes over you.");
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
        sim.game().addGameMessage("The fire catches and the logs begin to burn.");
        assertEquals(GameReaction.Kind.MESSAGE, r.now().kind());
    }

    @Test
    public void unrelatedMessagesDuringTheWalkToAnNpcDoNotVerifyTheUse() {
        Simulation sim = Simulation.create(110);
        sim.game().setPlayerTile(new org.bbnors.api.model.Tile(SimulatedGame.BASE_X + 28, SimulatedGame.BASE_Y + 8));   // ~7 tiles away
        sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 1, false, false);
        ScriptContext ctx = sim.context();
        org.bbnors.api.model.Npc phials = ctx.npcs().name("Phials").nearest().orElseThrow();
        TaskScheduler.Task n = noise(sim, 300);
        ActionResult r = ctx.inventory().useOnNpc("Cowhide", phials);   // unnoted: Phials has nothing to say
        n.cancel();
        assertFalse(r.toString(), r.verified());
        assertEquals("the game's own answer, not the noise", "game: Nothing interesting happens.", r.reason());
    }

    @Test
    public void npcAnswerIsJudgedByTheInterfaceNotByNoise() {
        Simulation sim = Simulation.create(111);
        sim.game().setPlayerTile(new org.bbnors.api.model.Tile(SimulatedGame.BASE_X + 35, SimulatedGame.BASE_Y + 8));
        ScriptContext ctx = sim.context();
        TaskScheduler.Task n = noise(sim, 150);
        NpcService.Result r = ctx.services().flow("talk").interact("Phials", "Talk-to").run(Duration.ofSeconds(15));
        n.cancel();
        ActionResult talk = r.steps().get(0).result();   // the flow itself wants an inventory change; only the step matters here
        assertTrue(talk.toString(), talk.verified());
        assertTrue(talk.toString(), talk.detail().contains("interface opened"));
    }

    // ------------------------------------------------------------------ R2: unrelated inventory change

    @Test
    public void unrelatedInventoryChangeDoesNotVerifyAUse() {
        Simulation sim = fletching(104, 1);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        // e.g. a coin pouch, or the yield of an earlier action landing late
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(500 * MS, 500 * MS,
                () -> sim.game().giveItem(SimulatedGame.COINS, "Coins", 1, false, true));
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        t.cancel();
        assertFalse("an unrelated inventory change verified it: " + r, r.verified());
    }

    // ------------------------------------------------------------------ R3: level-up box from an earlier action

    @Test
    public void levelUpBoxFromAnEarlierActionIsNotAReaction() {
        Simulation sim = fletching(105, 1);
        GameReaction any = GameReaction.capture(sim.context().game());
        GameReaction use = GameReaction.capture(sim.context().game(), GameReaction.Subject.of(java.util.List.of("Knife", "Logs"), java.util.Set.of()));
        sim.game().showLevelUp(Skill.WOODCUTTING);   // box + "Congratulations, you've just advanced..." message
        // NPC "answered" checks look for INTERFACE: the level-up box is not one
        assertTrue(any.now().kind() != GameReaction.Kind.INTERFACE);
        assertTrue("production still sees it as an interruption", any.newGroups().contains(SimulatedGame.GROUP_LEVEL_UP));
        // a use-on sees nothing at all: box excluded, message does not name the items
        assertEquals(GameReaction.Kind.NONE, use.now().kind());
    }

    // ------------------------------------------------------------------ R4: block animation while being hit

    @Test
    public void blockAnimationWhileBeingHitDoesNotVerifyAUse() {
        Simulation sim = fletching(106, 1);
        GameReaction r = GameReaction.capture(sim.context().game(), GameReaction.Subject.of(java.util.List.of("Knife", "Logs"), java.util.Set.of()));
        sim.game().setPlayerHealthBar(0.9);
        sim.game().setPlayerAnimation(424);   // block
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
    }

    // ------------------------------------------------------------------ R5: production

    @Test
    public void unrelatedRefusalLookingMessageMidRunDoesNotEndProduction() {
        Simulation sim = fletching(107, 6);
        ScriptContext ctx = sim.context();
        assertTrue(ctx.inventory().useOnItem("Knife", "Logs").verified());
        assertTrue(ctx.production().waitOpen(Duration.ofSeconds(2)).met());
        boolean[] sent = {false};
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(100 * MS, 100 * MS, () -> {
            if (!sent[0] && sim.game().inventory().stream().anyMatch(i -> i.name().equals("Arrow shaft"))) {
                sent[0] = true;   // after the first item: a message from something else entirely
                sim.game().addGameMessage("You need to wait another 2 minutes before you can claim your reward.");
            }
        });
        ProductionResult r = ctx.production().produce("Arrow shafts", 5, "Arrow shaft", Duration.ofSeconds(60));
        t.cancel();
        assertTrue("the message was injected", sent[0]);
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals(75, r.produced());
    }

    @Test
    public void allAtOnceProductionWithAKnownYieldIsCompleted() {
        Simulation sim = Simulation.create(108);
        sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 5, false, false);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 50, false, true);
        sim.game().openTanning();
        ScriptContext ctx = sim.context();
        ProductionResult r = ctx.production().produce("Soft leather", 5, "Leather", 1, Duration.ofSeconds(15));
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals(5, r.produced());
        assertEquals(5, r.actions());
    }

    @Test
    public void allAtOnceProductionWithAnInferredYieldSaysTheYieldIsUnconfirmed() {
        Simulation sim = Simulation.create(109);
        sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 5, false, false);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 50, false, true);
        sim.game().openTanning();
        ScriptContext ctx = sim.context();
        ProductionResult r = ctx.production().produce("Soft leather", 5, "Leather", Duration.ofSeconds(15));
        assertEquals(5, r.produced());
        // Inferred from one +5 step, so "1 action of 5" cannot be told from "5 actions of 1":
        // never claimed COMPLETED, and the reason says why and what to do.
        assertEquals(r.toString(), ProductionResult.Outcome.PARTIAL, r.outcome());
        assertTrue(r.reason(), r.reason().contains("unconfirmed"));
    }
}
