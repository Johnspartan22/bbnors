package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.engine.timing.TaskScheduler;
import org.junit.Test;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Phase 4.1: examine returns the game's examine answer, not whatever game message came first.
 * Verified only on clients that mark examine answers; otherwise the text is unconfirmed (ACCEPTED).
 * Simulated only.
 */
public class ExamineTest {

    private static final long MS = 1_000_000L;

    private static Simulation withLogs(long seed) {
        Simulation sim = Simulation.create(seed);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 1, false, false);
        return sim;
    }

    @Test
    public void theExamineAnswerIsVerified() {
        Simulation sim = withLogs(501);
        ActionResult r = sim.context().inventory().examine("Logs");
        assertTrue(r.toString(), r.verified());
        assertEquals("Logs cut from a tree.", r.detail());
    }

    @Test
    public void anUnrelatedMessageArrivingFirstIsNotTheExamineText() {
        Simulation sim = withLogs(502);
        ScriptContext ctx = sim.context();
        // On the click's own tick, before the server's answer: a message from something else.
        sim.game().onLeftPress(1, () -> sim.game().addGameMessage("Your ring of recoil has shattered."));
        ActionResult r = ctx.inventory().examine("Logs");
        assertTrue(r.toString(), r.verified());
        assertEquals("Logs cut from a tree.", r.detail());
        assertEquals(Optional.of("Logs cut from a tree."), withText(sim));
    }

    private static Optional<String> withText(Simulation sim) {
        sim.game().onLeftPress(1, () -> sim.game().addGameMessage("A strange feeling washes over you."));
        return sim.context().inventory().examineText("Logs");
    }

    @Test
    public void noAnswerIsNotVerifiedEvenWithOtherMessagesAround() {
        Simulation sim = withLogs(503);
        ScriptContext ctx = sim.context();
        sim.game().ignoreNextServerResponse();
        TaskScheduler.Task t = sim.clock().scheduler().scheduleAtFixedRate(700 * MS, 600 * MS,
                () -> sim.game().addGameMessage("You have a funny feeling like you're being followed."));
        ActionResult r = ctx.inventory().examine("Logs");
        t.cancel();
        assertEquals(r.toString(), ActionResult.Status.NOT_VERIFIED, r.status());
        assertTrue(r.reason(), r.reason().contains("skipped other game messages"));
    }

    @Test
    public void aClientThatCannotMarkExamineAnswersGivesUnconfirmedText() {
        Simulation sim = withLogs(504);
        sim.game().setMarksExamineMessages(false);
        ScriptContext ctx = sim.context();
        ActionResult r = ctx.inventory().examine("Logs");
        assertEquals(r.toString(), ActionResult.Status.ACCEPTED, r.status());
        assertEquals("Logs cut from a tree.", r.detail());
        assertTrue(r.reason(), r.reason().contains("may be unrelated"));
        assertEquals("unconfirmed text is not handed out as the examine text", Optional.empty(),
                ctx.inventory().examineText("Logs"));
    }
}
