package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.engine.timing.TaskScheduler;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Phase 4.1: use-on evidence vs proof, and stale evidence. A use-on is VERIFIED only by proof
 * (the items used changed, or an interface opened) that appears after the click's own tick.
 * Evidence without proof (a message naming the items, an animation) is ACCEPTED. Simulated only.
 */
public class EvidenceModelTest {

    private static final long MS = 1_000_000L;

    private static Simulation fletching(long seed) {
        Simulation sim = Simulation.create(seed);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 2, false, false);
        return sim;
    }

    private static TaskScheduler.Task once(Simulation sim, long atMs, Runnable r) {
        return sim.clock().scheduler().schedule(atMs * MS, r);
    }

    // ---------------------------------------------------------------- evidence that is not proof

    @Test
    public void aMessageNamingTheItemsWithoutProofIsAcceptedNotVerified() {
        Simulation sim = fletching(201);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        // Names the logs, is not a refusal, and says nothing about this use succeeding.
        // Repeats, so some copies land after the click (copies before it are part of the baseline).
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(900 * MS, 700 * MS,
                () -> sim.game().addGameMessage("The logs in your bank have been counted."));
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        t.cancel();
        assertFalse("a message is evidence, not proof: " + r, r.verified());
        assertEquals(r.toString(), ActionResult.Status.ACCEPTED, r.status());
        assertTrue(r.reason(), r.reason().contains("nothing proved the result"));
    }

    @Test
    public void anAnimationWithoutProofIsAcceptedNotVerified() {
        Simulation sim = fletching(202);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        boolean[] on = {false};
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(900 * MS, 700 * MS,
                () -> sim.game().setPlayerAnimation((on[0] = !on[0]) ? 866 : -1));   // e.g. an emote, on and off
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        t.cancel();
        assertEquals(r.toString(), ActionResult.Status.ACCEPTED, r.status());
    }

    @Test
    public void evidenceFirstThenProofIsVerifiedByTheProof() {
        Simulation sim = fletching(203);
        GameReaction r = GameReaction.capture(sim.context().game(), GameReaction.Subject.of(List.of("Tinderbox", "Logs"), Set.of(1)));
        sim.game().addGameMessage("You attempt to light the logs.");
        assertEquals(GameReaction.Kind.MESSAGE, r.now().kind());
        assertFalse(r.now().proof());
        sim.game().clearInventory();   // the items are consumed: proof
        assertEquals(GameReaction.Kind.INVENTORY, r.now().kind());
        assertTrue(r.now().proof());
    }

    @Test
    public void proofStillVerifiesAfterAnEarlierMessage() {
        Simulation sim = fletching(204);
        ScriptContext ctx = sim.context();
        sim.game().addGameMessage("Your logs are ready.");   // before the action: not counted at all
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        assertTrue(r.toString(), r.verified());
        assertTrue(r.detail(), r.detail().contains("interface opened"));
    }

    // ---------------------------------------------------------------- word matching

    @Test
    public void subjectWordsMatchWholeWordsSingularOrPlural() {
        GameReaction.Subject s = GameReaction.Subject.of(List.of("Oak logs", "Knife"), Set.of());
        assertTrue(s.mentionedIn("The oak tree is gone."));
        assertTrue(s.mentionedIn("You carve the log."));
        assertTrue(s.mentionedIn("Two knifes."));   // regular plurals only: "knives" is not matched (documented)
        assertFalse("not inside other words", s.mentionedIn("Check the catalogue."));
        assertFalse(s.mentionedIn("A dialogue opens."));
        assertFalse(s.mentionedIn("You cloak yourself."));
    }

    @Test
    public void anUnrelatedMessageContainingTheItemNameInsideAWordDoesNotCount() {
        Simulation sim = fletching(205);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(900 * MS, 700 * MS,
                () -> sim.game().addGameMessage("New items have been added to the catalogue."));
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        t.cancel();
        assertEquals(r.toString(), ActionResult.Status.NOT_VERIFIED, r.status());
        assertTrue(r.reason(), r.reason().contains("unrelated game message"));
    }

    // ---------------------------------------------------------------- stale evidence

    @Test
    public void anEarlierActionsAnswerOnTheClicksOwnTickIsStale() {
        Simulation sim = fletching(206);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        // Press 1 selects the knife; press 2 is the use. On that very tick an earlier action's
        // answer lands: more logs and a message naming them. The server cannot have answered
        // the use on its own tick, so none of this may verify it.
        sim.game().onLeftPress(2, () -> {
            sim.game().giveItem(SimulatedGame.LOGS, "Logs", 1, false, false);
            sim.game().addGameMessage("You get some logs.");
        });
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        assertFalse("stale evidence verified it: " + r, r.verified());
        assertEquals(r.toString(), ActionResult.Status.NOT_VERIFIED, r.status());
        assertTrue(r.reason(), r.reason().contains("stale change on the click's own tick"));
    }

    @Test
    public void aRealAnswerOnTheNextTickStillCounts() {
        Simulation sim = fletching(207);
        ScriptContext ctx = sim.context();
        sim.game().onLeftPress(2, () -> sim.game().addGameMessage("You have a funny feeling like you're being followed."));
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        assertTrue(r.toString(), r.verified());
        assertTrue(r.detail(), r.detail().contains("interface opened"));
    }

    // ---------------------------------------------------------------- level-up box

    @Test
    public void levelUpBoxAlreadyOpenIsNotAReactionAndDoesNotBlockTheRealOne() {
        Simulation sim = fletching(208);
        ScriptContext ctx = sim.context();
        sim.game().showLevelUp(Skill.WOODCUTTING);
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        assertTrue(r.toString(), r.verified());
        assertFalse(r.detail(), r.detail().contains("[" + SimulatedGame.GROUP_LEVEL_UP + "]"));
    }

    @Test
    public void levelUpBoxAlreadyOpenWithNoAnswerIsNotVerified() {
        Simulation sim = fletching(209);
        ScriptContext ctx = sim.context();
        sim.game().showLevelUp(Skill.WOODCUTTING);
        sim.game().ignoreNextServerResponse();
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        assertEquals(r.toString(), ActionResult.Status.NOT_VERIFIED, r.status());
    }

    @Test
    public void levelUpBoxAppearingDuringTheUseIsNotAReaction() {
        Simulation sim = fletching(210);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        TaskScheduler.Task t = once(sim, 2_500, () -> sim.game().showLevelUp(Skill.WOODCUTTING));
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        t.cancel();
        assertEquals(r.toString(), ActionResult.Status.NOT_VERIFIED, r.status());
    }
}
