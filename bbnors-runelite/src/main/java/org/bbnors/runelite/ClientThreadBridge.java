package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.client.callback.ClientThread;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Runs a piece of code on RuneLite's client thread and hands the result back to the caller.
 *
 * <p><b>Why this exists:</b> scripts run on their own daemon thread, but many RuneLite methods
 * ({@code getWidget}, {@code getMenuEntries}, {@code Perspective.localToMinimap}, ...) assert that
 * they are called on the client thread. The entity snapshot taken in {@code onGameTick} covers
 * world data, but UI geometry (inventory slots, bank slots, the open menu, the minimap) has to be
 * read <i>right now</i>, not as of the last tick. So we queue the read onto the client thread
 * with {@link ClientThread#invoke(Runnable)} and wait for it. The client thread drains its
 * queue every client frame (~20 ms), so a call costs about one frame.
 *
 * <p>Before this class, those calls were made directly from the script thread and threw
 * {@code AssertionError: must be called on client thread} — which ScriptRunner treats as fatal.
 * That is why inventory clicks (bury bones), banking and minimap walking failed while combat
 * (which only uses snapshot data) worked. The adapter diagnostic did not show it because it runs
 * inside {@code onGameTick}, on the client thread.
 *
 * <p>If called on the client thread it runs inline (no deadlock).
 *
 * <p><b>No confident fallbacks</b> (Phase 4.1). A read that gets no answer used to return a
 * default ({@code false}, {@code null}, an empty list), which callers could not tell from a real
 * answer: a frozen client looked like "nothing selected" or "menu closed". Now every read returns
 * a {@link BridgeRead}, and the {@code GameClient} methods throw
 * {@link org.bbnors.api.model.ClientUnavailableException} when there is no answer. Reads are
 * counted; {@link #stats()} is printed by the adapter diagnostic.
 */
final class ClientThreadBridge {

    static final long TIMEOUT_MS = 1500;

    private final java.util.function.BooleanSupplier onClientThread;
    private final java.util.function.Consumer<Runnable> invoker;
    private final long timeoutMs;
    private volatile boolean closed;
    /** Reads queued on the client thread whose callers are still waiting; failed at once by {@link #close()}. */
    private final java.util.Set<CompletableFuture<?>> waiting = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Completes a waiting read when the bridge closes; reported as UNAVAILABLE. */
    private static final class BridgeClosed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BridgeClosed() {
            super("bridge closed (plugin stopping)", null, false, false);
        }
    }

    // Observability (Phase 4.1): every read is counted, and the last problem is kept for the diagnostic.
    private final java.util.concurrent.atomic.AtomicLong okReads = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong timeouts = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong failures = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong unavailable = new java.util.concurrent.atomic.AtomicLong();
    private volatile String lastProblem = "";

    ClientThreadBridge(Client client, ClientThread clientThread) {
        this(client::isClientThread, clientThread::invoke, TIMEOUT_MS);
    }

    /** For tests: how to tell "on the client thread", how to queue work onto it, and the timeout. */
    ClientThreadBridge(java.util.function.BooleanSupplier onClientThread, java.util.function.Consumer<Runnable> invoker, long timeoutMs) {
        this.onClientThread = onClientThread;
        this.invoker = invoker;
        this.timeoutMs = timeoutMs;
    }

    /**
     * Runs {@code task} on the client thread and says how it went. A legitimate {@code null},
     * {@code false} or empty answer is OK; a timeout, a failure inside the client, or a closed
     * bridge is reported as such, never as a default value (Phase 4.1).
     */
    <T> BridgeRead<T> read(Supplier<T> task) {
        if (closed) return count(BridgeRead.unavailable("bridge closed (plugin stopping)"));
        if (onClientThread.getAsBoolean()) {
            try {
                return count(BridgeRead.ok(task.get()));
            } catch (RuntimeException | Error t) {
                return count(BridgeRead.failed(t));
            }
        }
        CompletableFuture<T> f = new CompletableFuture<>();
        waiting.add(f);
        try {
            invoker.accept(() -> {
                // Timed out or closed already: nobody is waiting for this, so skip the work. (If the
                // timeout lands after this check, the read still runs once; its answer is dropped.)
                if (f.isDone()) return;
                if (closed) {
                    f.completeExceptionally(new BridgeClosed());
                    return;
                }
                try {
                    f.complete(task.get());
                } catch (Throwable t) {
                    f.completeExceptionally(t);
                }
            });
        } catch (RuntimeException e) {
            waiting.remove(f);
            return count(BridgeRead.unavailable("could not queue work on the client thread: " + e));
        }
        if (closed) f.completeExceptionally(new BridgeClosed());   // closed while queueing
        try {
            return count(BridgeRead.ok(f.get(timeoutMs, TimeUnit.MILLISECONDS)));
        } catch (InterruptedException e) {
            f.cancel(false);
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted while waiting for the client thread");
        } catch (TimeoutException e) {
            f.cancel(false);   // if the queued read reaches the client thread later, it is skipped
            return count(BridgeRead.timeout(timeoutMs));
        } catch (ExecutionException e) {
            if (e.getCause() instanceof BridgeClosed) return count(BridgeRead.unavailable("bridge closed (plugin stopping)"));
            return count(BridgeRead.failed(e.getCause()));
        } finally {
            waiting.remove(f);
        }
    }

    /** The answer to {@code task}; throws {@link org.bbnors.api.model.ClientUnavailableException} if there is none. */
    <T> T call(Supplier<T> task) {
        return read(task).orThrow();
    }

    /**
     * From now on every read is UNAVAILABLE (plugin shutdown). Reads already waiting return
     * UNAVAILABLE at once, and their queued work is not run on the client thread.
     */
    void close() {
        closed = true;
        for (CompletableFuture<?> f : waiting) f.completeExceptionally(new BridgeClosed());
    }

    private <T> BridgeRead<T> count(BridgeRead<T> r) {
        switch (r.status()) {
            case OK -> okReads.incrementAndGet();
            case TIMEOUT -> timeouts.incrementAndGet();
            case FAILED -> failures.incrementAndGet();
            case UNAVAILABLE -> unavailable.incrementAndGet();
        }
        if (!r.ok()) {
            lastProblem = r.problem();
            long problems = timeouts.get() + failures.get() + unavailable.get();
            if (problems <= 3 || problems % 50 == 0) {
                System.out.println("[bbnors] client-thread read #" + problems + " without an answer: " + r.problem());
            }
        }
        return r;
    }

    long okReads() { return okReads.get(); }
    long timeouts() { return timeouts.get(); }
    long failures() { return failures.get(); }
    long unavailableReads() { return unavailable.get(); }

    /** One line for the diagnostic, e.g. "reads ok 1200, timeout 2, failed 0, unavailable 0; last: ...". */
    String stats() {
        String last = lastProblem.isEmpty() ? "" : "; last problem: " + lastProblem;
        return "reads ok " + okReads.get() + ", timeout " + timeouts.get() + ", failed " + failures.get()
                + ", unavailable " + unavailable.get() + last;
    }
}
