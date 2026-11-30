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
 */
final class ClientThreadBridge {

    private static final long TIMEOUT_MS = 1500;

    private final Client client;
    private final ClientThread clientThread;

    ClientThreadBridge(Client client, ClientThread clientThread) {
        this.client = client;
        this.clientThread = clientThread;
    }

    /** Runs {@code task} on the client thread and returns its result, or {@code fallback} on timeout/error. */
    <T> T call(Supplier<T> task, T fallback) {
        if (client.isClientThread()) {
            return task.get();
        }
        CompletableFuture<T> f = new CompletableFuture<>();
        clientThread.invoke(() -> {
            try {
                f.complete(task.get());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        try {
            return f.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted while waiting for the client thread");
        } catch (TimeoutException e) {
            // Client frozen / loading / minimised. Callers treat the fallback as "not available".
            return fallback;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            System.out.println("[bbnors] client-thread call failed: " + cause);
            return fallback;
        }
    }
}
