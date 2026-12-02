package org.bbnors.api.actions;

import org.bbnors.api.model.Entity;
import org.bbnors.api.model.Tile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Records what the framework is doing: every API call (method, parameters, target, result,
 * duration, error), the steps it has planned but not started, the entity it is acting on and
 * where it is walking to.
 *
 * <p><b>This is the single source of truth</b> for the execution overlays, the target highlight
 * and the API log. Nothing there is guessed: an action appears when a manager actually starts
 * it, a planned step appears when a manager actually plans it (e.g. the web walker's remaining
 * route), and the highlighted target is the entity passed to the action being executed.
 *
 * <h3>Who calls it</h3>
 * The API managers ({@code Interactions}, {@code Inventory}, {@code Bank}, {@code Walking},
 * {@code WebWalker}) and the script base classes ({@code TreeScript} leaves, {@code TaskScript}
 * tasks). Scripts may add their own steps:
 * <pre>{@code
 *   ActionTracker a = ctx.actions();
 *   Action deposit = a.enqueue("script", "Deposit logs");      // shows as QUEUED
 *   ...
 *   a.run(deposit, () -> ctx.bank().depositAll("Logs"), true); // EXECUTING -> COMPLETED/FAILED
 *   a.target(chicken);                                         // highlight while the current step runs
 * }</pre>
 *
 * <h3>Threading</h3>
 * Mutations come from the script thread and are synchronized. After every mutation an immutable
 * {@link ActionSnapshot} is published through a volatile field; {@link #snapshot()} never blocks,
 * so overlays can read it every frame.
 *
 * <h3>Stopping</h3>
 * A gate (installed by {@code ScriptContext}) is checked whenever an action begins or starts
 * executing. Once the script has been asked to stop, the gate throws
 * {@link CancellationException}, so a stopped script cannot start new actions even if it
 * swallows exceptions. {@link #cancelAll(String)} marks everything still open as CANCELLED.
 */
public final class ActionTracker {

    /** Max finished actions kept for the API log. */
    public static final int HISTORY_LIMIT = 400;
    private static final int RECENT = 10;
    private static final long ERROR_SHOW_NANOS = 15_000_000_000L;

    /** A tracked action. Mutated only through the tracker. */
    public static final class Action {
        private final long id;
        private final long parentId;
        private final int depth;
        private final String category;
        private final String method;
        private final String label;
        private final List<String> params;
        private volatile ActionState state;
        private Entity target;
        private String targetName;
        private Tile destination;
        private String destinationName;
        private String result;
        private boolean verified;
        private String error;
        private String note;
        private final long requestedAt;
        private long endedAt;

        private Action(long id, long parentId, int depth, String category, String method, String label,
                       List<String> params, ActionState state, long now) {
            this.id = id;
            this.parentId = parentId;
            this.depth = depth;
            this.category = category;
            this.method = method;
            this.label = label;
            this.params = params;
            this.state = state;
            this.requestedAt = now;
        }

        public long id() {
            return id;
        }

        public ActionState state() {
            return state;
        }

        public String label() {
            return label;
        }

        public String method() {
            return method;
        }

        @Override
        public String toString() {
            return "#" + id + " " + state + " " + label;
        }
    }

    private final Deque<Action> stack = new ArrayDeque<>();      // executing / requested, outermost first
    private final List<Action> queued = new ArrayList<>();       // planned, in order
    private final Deque<ActionView> history = new ArrayDeque<>(); // finished, newest first
    private volatile ActionSnapshot snapshot = ActionSnapshot.EMPTY;
    private volatile LongSupplier clock = System::nanoTime;
    private volatile Runnable gate = () -> { };
    private volatile long lastChangeNanos = System.nanoTime();
    private long nextId = 1;
    private long version;
    private String lastError;
    private long lastErrorAt;

    // ------------------------------------------------------------------ configuration

    /** Clock used for durations (the engine clock, so simulations are deterministic). */
    public void setClock(LongSupplier nanos) {
        this.clock = Objects.requireNonNull(nanos);
    }

    /** Called before any action begins; throws {@link CancellationException} to refuse. */
    public void setGate(Runnable gate) {
        this.gate = gate == null ? () -> { } : gate;
    }

    // ------------------------------------------------------------------ low-level API

    /** Starts an action that runs right now (state REQUESTED; call {@link #executing} once work starts). */
    public Action begin(String category, String method, String label, Object... params) {
        gate.run();
        synchronized (this) {
            Action parent = stack.peekLast();
            Action a = new Action(nextId++, parent == null ? 0 : parent.id, stack.size(), category, method, label,
                    toText(params), ActionState.REQUESTED, clock.getAsLong());
            stack.addLast(a);
            publish();
            return a;
        }
    }

    /** Plans a step under the current action (or at top level). It shows as QUEUED until {@link #executing}. */
    public synchronized Action enqueue(String category, String label) {
        Action parent = stack.peekLast();
        Action a = new Action(nextId++, parent == null ? 0 : parent.id, stack.size(), category, label, label,
                List.of(), ActionState.QUEUED, clock.getAsLong());
        queued.add(a);
        publish();
        return a;
    }

    /**
     * Replaces the queued children of {@code parent} with a fresh plan (e.g. the web walker after
     * re-planning its route). Old planned steps that are not part of the new plan simply disappear
     * from the queue: they were never started.
     */
    public synchronized List<Action> replan(Action parent, String category, List<String> labels) {
        long pid = parent == null ? 0 : parent.id;
        queued.removeIf(q -> q.parentId == pid);
        List<Action> out = new ArrayList<>();
        int depth = parent == null ? 0 : parent.depth + 1;
        for (String l : labels) {
            Action a = new Action(nextId++, pid, depth, category, l, l, List.of(), ActionState.QUEUED, clock.getAsLong());
            queued.add(a);
            out.add(a);
        }
        publish();
        return out;
    }

    /** The open (active or queued) action with this id, or null. */
    public synchronized Action active(long id) {
        for (Action a : stack) if (a.id == id) return a;
        for (Action a : queued) if (a.id == id) return a;
        return null;
    }

    /** The innermost active action, or null. */
    public synchronized Action current() {
        return stack.peekLast();
    }

    /** Drops a planned step that will not be executed (plan changed). */
    public synchronized void remove(Action a) {
        if (a != null && queued.remove(a)) publish();
    }

    /** REQUESTED or QUEUED -> EXECUTING. A queued action becomes the current action. */
    public void executing(Action a) {
        if (a.state == ActionState.QUEUED) gate.run();
        synchronized (this) {
            if (a.state.terminal()) return;
            if (a.state == ActionState.QUEUED) {
                queued.remove(a);
                stack.addLast(a);
            }
            a.state = ActionState.EXECUTING;
            publish();
        }
    }

    public synchronized void complete(Action a, Object result, boolean verified) {
        if (a.state.terminal()) return;
        a.result = result == null ? null : String.valueOf(result);
        a.verified = verified;
        end(a, ActionState.COMPLETED);
    }

    public synchronized void fail(Action a, String error) {
        if (a.state.terminal()) return;
        a.error = error != null ? error : (a.note != null ? a.note : "failed");
        a.result = a.result == null ? "false" : a.result;
        lastError = a.label + ": " + a.error;
        lastErrorAt = clock.getAsLong();
        end(a, ActionState.FAILED);
    }

    public synchronized void cancel(Action a, String reason) {
        if (a.state.terminal()) return;
        a.error = reason;
        if (a.state == ActionState.QUEUED) {
            queued.remove(a);
            a.state = ActionState.CANCELLED;
            a.endedAt = clock.getAsLong();
            record(a);
            publish();
            return;
        }
        end(a, ActionState.CANCELLED);
    }

    /** Sets the entity the current action is acting on (drives the target highlight). */
    public synchronized void target(Entity e) {
        Action a = stack.peekLast();
        if (a == null) return;
        a.target = e;
        a.targetName = e == null ? null : e.name();
        publish();
    }

    /** Sets the target of a specific action. */
    public synchronized void target(Action a, Entity e) {
        if (a == null || a.state.terminal()) return;
        a.target = e;
        a.targetName = e == null ? null : e.name();
        publish();
    }

    /** Sets where the current action is walking to. */
    public synchronized void destination(Tile t, String name) {
        Action a = stack.peekLast();
        if (a == null) return;
        a.destination = t;
        a.destinationName = name;
        publish();
    }

    /** Records why the current action is about to fail (used when an API method returns false). */
    public synchronized void reason(String why) {
        Action a = stack.peekLast();
        if (a != null) a.note = why;
    }

    /** Records an intermediate result on the current action (e.g. "inventory 3 -> 0"). */
    public synchronized void result(String r) {
        Action a = stack.peekLast();
        if (a != null) a.result = r;
    }

    /** Marks every open action CANCELLED (script stopped / crashed). */
    public synchronized void cancelAll(String reason) {
        for (Action q : new ArrayList<>(queued)) {
            q.state = ActionState.CANCELLED;
            q.error = reason;
            q.endedAt = clock.getAsLong();
            record(q);
        }
        queued.clear();
        while (!stack.isEmpty()) {
            Action a = stack.peekLast();
            end(a, ActionState.CANCELLED, reason);
        }
        publish();
    }

    /** Forgets everything (new script session). */
    public synchronized void reset() {
        stack.clear();
        queued.clear();
        history.clear();
        lastError = null;
        publish();
    }

    // ------------------------------------------------------------------ high-level helpers

    /**
     * Runs a boolean API step as one tracked action. {@code true} -> COMPLETED (with
     * {@code verifiedOnSuccess}), {@code false} -> FAILED (reason from {@link #reason}),
     * {@link CancellationException} -> CANCELLED, other exceptions -> FAILED (rethrown).
     */
    public boolean run(String category, String method, String label, Entity target, boolean verifiedOnSuccess,
                       BooleanSupplier body, Object... params) {
        Action a = begin(category, method, label, params);
        if (target != null) target(a, target);
        executing(a);
        return finishBoolean(a, body, verifiedOnSuccess);
    }

    /**
     * Runs an API step that reports an {@link ActionResult} (added 2026-12-02). VERIFIED -&gt;
     * COMPLETED verified; ACCEPTED -&gt; COMPLETED unverified; anything else -&gt; FAILED with the
     * result's reason. The result's detail is recorded as the action's result text.
     */
    public ActionResult runResult(String category, String method, String label, Entity target,
                                  Supplier<ActionResult> body, Object... params) {
        Action a = begin(category, method, label, params);
        if (target != null) target(a, target);
        executing(a);
        try {
            ActionResult r = body.get();
            if (r == null) r = ActionResult.notAttempted("no result");
            synchronized (this) {
                if (!r.detail().isEmpty()) a.result = r.detail();
            }
            switch (r.status()) {
                case VERIFIED -> complete(a, r.detail().isEmpty() ? "verified" : r.detail(), true);
                case ACCEPTED -> complete(a, r.detail().isEmpty() ? "accepted (not verified)" : r.detail(), false);
                default -> fail(a, r.status() + ": " + r.reason());
            }
            return r;
        } catch (CancellationException e) {
            cancel(a, "stopped");
            throw e;
        } catch (RuntimeException | Error e) {
            fail(a, describe(e));
            throw e;
        }
    }

    /** Executes a previously {@link #enqueue enqueued} step. */
    public boolean run(Action queuedStep, BooleanSupplier body, boolean verifiedOnSuccess) {
        executing(queuedStep);
        return finishBoolean(queuedStep, body, verifiedOnSuccess);
    }

    /** Runs a step that returns a value; COMPLETED with the value as its (unverified) result. */
    public <T> T call(String category, String method, String label, Supplier<T> body, Object... params) {
        Action a = begin(category, method, label, params);
        executing(a);
        try {
            T v = body.get();
            complete(a, v, false);
            return v;
        } catch (CancellationException e) {
            cancel(a, "stopped");
            throw e;
        } catch (RuntimeException | Error e) {
            fail(a, describe(e));
            throw e;
        }
    }

    /** Runs a script step (tree leaf / task); its int result is the loop delay. */
    public int step(String label, java.util.function.IntSupplier body) {
        Action a = begin("step", "step", label);
        executing(a);
        try {
            int delay = body.getAsInt();
            complete(a, "next loop in " + delay + " ms", false);
            return delay;
        } catch (CancellationException e) {
            cancel(a, "stopped");
            throw e;
        } catch (RuntimeException | Error e) {
            fail(a, describe(e));
            throw e;
        }
    }

    private boolean finishBoolean(Action a, BooleanSupplier body, boolean verifiedOnSuccess) {
        try {
            boolean ok = body.getAsBoolean();
            if (ok) {
                complete(a, a.result != null ? a.result : "true", verifiedOnSuccess);
            } else {
                fail(a, null);
            }
            return ok;
        } catch (CancellationException e) {
            cancel(a, "stopped");
            throw e;
        } catch (RuntimeException | Error e) {
            fail(a, describe(e));
            throw e;
        }
    }

    // ------------------------------------------------------------------ reading

    /** Latest immutable state; never blocks. */
    public ActionSnapshot snapshot() {
        ActionSnapshot s = snapshot;
        if (s.lastError() != null && clock.getAsLong() - lastErrorAt > ERROR_SHOW_NANOS) {
            synchronized (this) {
                if (lastError != null && clock.getAsLong() - lastErrorAt > ERROR_SHOW_NANOS) {
                    lastError = null;
                    publish();
                }
                return snapshot;
            }
        }
        return s;
    }

    /** All finished actions still in memory, newest first. */
    public synchronized List<ActionView> history() {
        return List.copyOf(history);
    }

    /** Wall-clock time ({@link System#nanoTime()}) of the last change; used as a liveness heartbeat. */
    public long lastChangeNanos() {
        return lastChangeNanos;
    }

    public long version() {
        return snapshot.version();
    }

    // ------------------------------------------------------------------ internals

    private void end(Action a, ActionState terminal) {
        end(a, terminal, null);
    }

    private void end(Action a, ActionState terminal, String reason) {
        // Close any children still open above it first (e.g. an exception unwound several levels).
        while (!stack.isEmpty() && stack.peekLast() != a && stack.contains(a)) {
            Action child = stack.peekLast();
            child.state = ActionState.CANCELLED;
            child.error = reason != null ? reason : "parent ended";
            child.endedAt = clock.getAsLong();
            stack.removeLast();
            dropChildren(child, child.error);
            record(child);
        }
        stack.remove(a);
        if (reason != null && a.error == null) a.error = reason;
        a.state = terminal;
        a.endedAt = clock.getAsLong();
        dropChildren(a, "not reached (" + terminal.name().toLowerCase() + ")");
        record(a);
        publish();
    }

    /** Queued children of a finished action will never run: cancel them. */
    private void dropChildren(Action parent, String why) {
        for (Iterator<Action> it = queued.iterator(); it.hasNext(); ) {
            Action q = it.next();
            if (q.parentId == parent.id) {
                it.remove();
                q.state = ActionState.CANCELLED;
                q.error = why;
                q.endedAt = clock.getAsLong();
                record(q);
            }
        }
    }

    private void record(Action a) {
        history.addFirst(view(a, false));
        while (history.size() > HISTORY_LIMIT) history.removeLast();
        a.target = null; // never retain entities after an action ends
    }

    private ActionView view(Action a, boolean withTarget) {
        long end = a.state.terminal() ? a.endedAt : clock.getAsLong();
        return new ActionView(a.id, a.parentId, a.depth, a.category, a.method, a.label, a.params, a.state,
                a.targetName, withTarget ? a.target : null, a.destination, a.destinationName, a.result,
                a.verified, a.error, a.requestedAt / 1_000_000L, Math.max(0, (end - a.requestedAt) / 1_000_000L));
    }

    private void publish() {
        List<ActionView> act = new ArrayList<>(stack.size());
        Entity target = null;
        String targetName = null;
        Tile dest = null;
        String destName = null;
        for (Action a : stack) {
            act.add(view(a, true));
            if (a.target != null) {
                target = a.target;
                targetName = a.targetName;
            }
            if (a.destination != null) {
                dest = a.destination;
                destName = a.destinationName;
            }
        }
        List<ActionView> q = new ArrayList<>(queued.size());
        for (Action a : queued) q.add(view(a, false));
        List<ActionView> recent = new ArrayList<>(RECENT);
        for (ActionView v : history) {
            if (recent.size() >= RECENT) break;
            recent.add(v);
        }
        lastChangeNanos = System.nanoTime();
        snapshot = new ActionSnapshot(++version, Collections.unmodifiableList(act), Collections.unmodifiableList(q),
                Collections.unmodifiableList(recent), target, targetName, dest, destName, lastError);
    }

    private static List<String> toText(Object[] params) {
        if (params == null || params.length == 0) return List.of();
        return Arrays.stream(params).map(ActionTracker::text).toList();
    }

    private static String text(Object o) {
        if (o == null) return "null";
        if (o instanceof Entity e) return e.name() + "@" + e.tile();
        if (o instanceof String s) return '"' + s + '"';
        if (o instanceof Object[] arr) return Arrays.toString(arr);
        return String.valueOf(o);
    }

    static String describe(Throwable e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }
}
