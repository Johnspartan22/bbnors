package org.bbnors.api;

import org.bbnors.api.actions.ActionSnapshot;
import org.bbnors.api.actions.ActionState;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.actions.ActionView;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ActionTrackerTest {

    private final AtomicLong now = new AtomicLong();

    private ActionTracker tracker() {
        ActionTracker t = new ActionTracker();
        t.setClock(now::get);
        return t;
    }

    private static Entity entity(String name) {
        return new Entity() {
            public int id() { return 1; }
            public String name() { return name; }
            public Tile tile() { return new Tile(1, 2); }
            public List<String> actions() { return List.of("Attack"); }
            public Rect screenBounds() { return null; }
            public boolean valid() { return true; }
        };
    }

    @Test
    public void requestedExecutingCompletedWithResultAndDuration() {
        ActionTracker t = tracker();
        ActionTracker.Action a = t.begin("bank", "Bank.withdraw", "Withdraw 5 Logs", "Logs", 5);
        assertEquals(ActionState.REQUESTED, t.snapshot().current().state());
        t.executing(a);
        assertEquals(ActionState.EXECUTING, t.snapshot().current().state());
        now.addAndGet(250_000_000L);
        t.complete(a, "Logs 0 -> 5", true);
        ActionSnapshot s = t.snapshot();
        assertTrue(s.active().isEmpty());
        ActionView v = s.recent().get(0);
        assertEquals(ActionState.COMPLETED, v.state());
        assertTrue(v.verified());
        assertEquals("Logs 0 -> 5", v.result());
        assertEquals(List.of("\"Logs\"", "5"), v.params());
        assertEquals(250, v.durationMs());
    }

    @Test
    public void runReportsFalseAsFailedWithReasonAndNotVerifiedClicks() {
        ActionTracker t = tracker();
        boolean ok = t.run("inventory", "Inventory.interact", "Eat Lobster", null, false, () -> {
            t.reason("no 'Lobster' in inventory");
            return false;
        });
        assertFalse(ok);
        ActionView v = t.history().get(0);
        assertEquals(ActionState.FAILED, v.state());
        assertEquals("no 'Lobster' in inventory", v.error());
        assertTrue(t.snapshot().lastError().contains("no 'Lobster'"));

        t.run("interact", "Interactions.interact", "Attack Chicken", null, false, () -> true);
        ActionView click = t.history().get(0);
        assertEquals(ActionState.COMPLETED, click.state());
        assertFalse("a delivered click is not a verified effect", click.verified());
    }

    @Test
    public void exceptionsFailAndCancellationCancels() {
        ActionTracker t = tracker();
        try {
            t.run("x", "m", "boom", null, true, () -> { throw new IllegalStateException("bad"); });
            fail();
        } catch (IllegalStateException expected) {
            // rethrown
        }
        assertEquals(ActionState.FAILED, t.history().get(0).state());
        assertTrue(t.history().get(0).error().contains("bad"));
        try {
            t.run("x", "m", "stopped", null, true, () -> { throw new CancellationException(); });
            fail();
        } catch (CancellationException expected) {
            // rethrown
        }
        assertEquals(ActionState.CANCELLED, t.history().get(0).state());
    }

    @Test
    public void queuedStepsRunInOrderAndUnreachedOnesAreCancelledWithTheirParent() {
        ActionTracker t = tracker();
        ActionTracker.Action trip = t.begin("bank", "Bank.openNearest", "Open nearest bank");
        t.executing(trip);
        ActionTracker.Action walk = t.enqueue("walk", "Walk to Draynor bank");
        ActionTracker.Action open = t.enqueue("bank", "Open bank");
        assertEquals(List.of("Walk to Draynor bank", "Open bank"), t.snapshot().queued().stream().map(ActionView::label).toList());

        assertFalse(t.run(walk, () -> false, true)); // walking failed
        assertEquals(1, t.snapshot().queued().size());
        t.fail(trip, "could not reach the bank");
        assertTrue("parent ended: planned step removed from queue", t.snapshot().queued().isEmpty());
        ActionView openView = t.history().stream().filter(v -> v.id() == open.id()).findFirst().orElseThrow();
        assertEquals(ActionState.CANCELLED, openView.state());
    }

    @Test
    public void replanReplacesOnlyThatParentsQueue() {
        ActionTracker t = tracker();
        ActionTracker.Action web = t.begin("web", "WebWalker.walkTo", "Web walk");
        t.executing(web);
        t.replan(web, "web", List.of("Walk via A", "Walk via B", "Arrive at C"));
        assertEquals(3, t.snapshot().queued().size());
        t.replan(web, "web", List.of("Walk via B", "Arrive at C"));
        assertEquals(List.of("Walk via B", "Arrive at C"), t.snapshot().queued().stream().map(ActionView::label).toList());
        t.complete(web, "arrived", true);
        assertTrue(t.snapshot().queued().isEmpty());
    }

    @Test
    public void targetAndDestinationFollowTheInnermostActionAndAreDroppedWhenItEnds() {
        ActionTracker t = tracker();
        Entity chicken = entity("Chicken");
        ActionTracker.Action step = t.begin("step", "step", "fight");
        t.executing(step);
        t.target(chicken);
        assertEquals(chicken, t.snapshot().target());
        ActionTracker.Action walk = t.begin("walk", "Walking.walkTo", "Walk");
        t.executing(walk);
        t.destination(new Tile(5, 5), "Pen");
        assertEquals("Pen", t.snapshot().destinationName());
        assertEquals("outer target still shown while inner action runs", chicken, t.snapshot().target());
        t.complete(walk, null, true);
        assertNull(t.snapshot().destination());
        t.complete(step, null, false);
        assertNull("target removed when the action completes", t.snapshot().target());
        assertNull("history never keeps entity references", t.history().get(0).target());
        assertEquals("Chicken", t.history().get(0).targetName());
    }

    @Test
    public void gateBlocksNewActionsAfterStopAndCancelAllClosesEverything() {
        ActionTracker t = tracker();
        boolean[] stopped = {false};
        t.setGate(() -> {
            if (stopped[0]) throw new CancellationException("stopped");
        });
        ActionTracker.Action a = t.begin("step", "step", "outer");
        t.executing(a);
        t.enqueue("bank", "later");
        stopped[0] = true;
        try {
            t.begin("interact", "Interactions.interact", "Attack");
            fail("stopped script must not start actions");
        } catch (CancellationException expected) {
            // ok
        }
        t.cancelAll("script stopped");
        ActionSnapshot s = t.snapshot();
        assertTrue(s.active().isEmpty());
        assertTrue(s.queued().isEmpty());
        assertTrue(t.history().stream().allMatch(v -> v.state() == ActionState.CANCELLED));
    }

    @Test
    public void exceptionUnwindingSeveralLevelsClosesChildren() {
        ActionTracker t = tracker();
        ActionTracker.Action outer = t.begin("a", "a", "outer");
        t.executing(outer);
        ActionTracker.Action inner = t.begin("b", "b", "inner");
        t.executing(inner);
        t.fail(outer, "boom"); // inner never ended itself
        assertTrue(t.snapshot().active().isEmpty());
        assertEquals(ActionState.CANCELLED, t.history().stream().filter(v -> v.id() == inner.id()).findFirst().orElseThrow().state());
    }

    @Test
    public void historyIsBoundedAndErrorsExpire() {
        ActionTracker t = tracker();
        for (int i = 0; i < ActionTracker.HISTORY_LIMIT + 50; i++) {
            t.run("x", "m", "n" + i, null, true, () -> true);
        }
        assertEquals(ActionTracker.HISTORY_LIMIT, t.history().size());
        t.run("x", "m", "bad", null, true, () -> false);
        assertTrue(t.snapshot().lastError() != null);
        now.addAndGet(20_000_000_000L);
        assertNull(t.snapshot().lastError());
    }
}
