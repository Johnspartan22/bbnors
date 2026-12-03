package org.bbnors.api.game;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;
import java.util.concurrent.CancellationException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The shared "did the game react?" judgement and interrupt handling (Phase 3). Simulated only. */
public class GameReactionTest {

    @Test
    public void chatFromOtherPlayersIsNotAReaction() {
        Simulation sim = Simulation.create(1);
        ScriptContext ctx = sim.context();
        GameReaction r = GameReaction.capture(ctx.game());
        sim.game().addChatMessage(ChatMessage.Type.PUBLIC, "Zezima", "buying gf");
        sim.game().addChatMessage(ChatMessage.Type.CLAN, "Someone", "you need to see this");
        assertEquals(GameReaction.Kind.NONE, r.now().kind());   // not even the refusal-looking clan line
        sim.game().addGameMessage("You light the fire.");
        assertEquals(GameReaction.Kind.MESSAGE, r.now().kind());
    }

    @Test
    public void refusalsWinOverOtherReactions() {
        Simulation sim = Simulation.create(2);
        GameReaction r = GameReaction.capture(sim.context().game());
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 1, false, false);    // inventory changed...
        sim.game().addGameMessage("You need a Firemaking level of 15 to burn these logs.");
        GameReaction.Observed o = r.now();
        assertTrue(o.refused());                                                // ...but the game said no
        assertEquals("game: You need a Firemaking level of 15 to burn these logs.", o.detail());
        assertTrue(GameReaction.isRefusal("Nothing interesting happens."));
        assertFalse(GameReaction.isRefusal("You get some logs."));
    }

    @Test
    public void anAnimationAlreadyRunningDoesNotCount() {
        Simulation sim = Simulation.create(3);
        sim.game().setPlayerAnimation(879);
        GameReaction r = GameReaction.capture(sim.context().game());
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
        sim.game().setPlayerAnimation(1248);   // a different animation starts: that is a reaction
        assertEquals(GameReaction.Kind.ANIMATION, r.now().kind());
    }

    @Test
    public void closingAnInterfaceIsNotAReaction() {
        Simulation sim = Simulation.create(4);
        sim.game().openTanning();
        ScriptContext ctx = sim.context();
        GameReaction r = GameReaction.capture(ctx.game());
        ctx.interfaces().click(ctx.interfaces().query(SimulatedGame.GROUP_TANNING).action("Close").first().orElseThrow(), "Close");
        assertFalse(ctx.interfaces().isOpen(SimulatedGame.GROUP_TANNING));
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
    }

    @Test
    public void noReactionTimesOutWithinTheWalkCap() {
        Simulation sim = Simulation.create(5);
        ScriptContext ctx = sim.context();
        GameReaction r = GameReaction.capture(ctx.game());
        long t0 = ctx.engine().clock().nanos();
        GameReaction.Waited w = r.await(ctx.engine(), Duration.ofMillis(900), Duration.ofSeconds(3));
        long ms = (ctx.engine().clock().nanos() - t0) / 1_000_000;
        assertFalse(w.observed().reacted());
        assertTrue("waited " + ms + " ms", ms >= 900 && ms < 3_000);
        assertEquals(0, w.walkedMs());
        assertFalse(w.stillWalking());
        assertEquals("no reaction (inventory, interface, game message or animation) within 900 ms",
                w.noReactionReason(Duration.ofMillis(900), Duration.ofSeconds(3)));
    }

    // ------------------------------------------------------------------ walk cap (Phase 3 review)

    @Test
    public void walkCapStopsAWaitWhileStillWalkingAndSaysSo() {
        Simulation sim = Simulation.create(7);
        ScriptContext ctx = sim.context();
        org.bbnors.api.model.Tile far = ctx.player().tile().translate(10, 0);
        GameReaction r = GameReaction.capture(ctx.game());
        assertTrue(ctx.walking().step(far));          // starts a walk, returns at once
        GameReaction.Waited w = r.await(ctx.engine(), Duration.ofMillis(600), Duration.ofMillis(1500));
        assertFalse(w.observed().reacted());
        assertTrue("still walking at the cap", w.stillWalking());
        assertTrue("walked " + w.walkedMs(), w.walkedMs() > 0);
        assertTrue("waited " + w.waitedMs(), w.waitedMs() >= 1500 && w.waitedMs() < 2_400);
        String why = w.noReactionReason(Duration.ofMillis(600), Duration.ofMillis(1500));
        assertTrue(why, why.startsWith("player still walking when the 1500 ms walk cap ran out")
                && why.contains("may still happen, check before retrying"));
    }

    @Test
    public void afterAWalkTheReactionWindowRestartsInFull() {
        Simulation sim = Simulation.create(8);
        ScriptContext ctx = sim.context();
        org.bbnors.api.model.Tile near = ctx.player().tile().translate(3, 0);
        GameReaction r = GameReaction.capture(ctx.game());
        assertTrue(ctx.walking().step(near));
        GameReaction.Waited w = r.await(ctx.engine(), Duration.ofMillis(1000), Duration.ofSeconds(10));
        assertFalse(w.stillWalking());
        assertTrue("walked " + w.walkedMs(), w.walkedMs() >= 600);
        // A full 1000 ms window after the walk ended, not 1000 ms from the click. Walking is sampled
        // every poll (50 ms), so walkedMs can overstate the walk by up to one poll.
        long poll = Awaits.POLL.toMillis();
        assertTrue("waited " + w.waitedMs() + " walked " + w.walkedMs(), w.waitedMs() >= w.walkedMs() + 1000 - poll);
        assertTrue("waited " + w.waitedMs(), w.waitedMs() > 1000 + 500);
        String why = w.noReactionReason(Duration.ofMillis(1000), Duration.ofSeconds(10));
        assertTrue(why, why.contains("within 1000 ms after the player stopped walking (walked "));
    }


    @Test
    public void aStopRequestCancelsWaitsInsteadOfReportingFailure() {
        ScriptContext ctx = Simulation.create(6).context();
        Thread.currentThread().interrupt();   // what ScriptRunner.stop() does to the script thread
        try {
            ctx.waitFor(ctx.conditions().itemPresent("Dragon bones"), Duration.ofSeconds(5));
            fail("expected CancellationException");
        } catch (CancellationException expected) {
            assertTrue(expected.getMessage().contains("Dragon bones"));
        } finally {
            Thread.interrupted();
        }
        Thread.currentThread().interrupt();
        try {
            Awaits.until(ctx.engine(), () -> false, Duration.ofSeconds(5));
            fail("expected CancellationException");
        } catch (CancellationException expected) {
            // ok
        } finally {
            Thread.interrupted();
        }
    }
}
