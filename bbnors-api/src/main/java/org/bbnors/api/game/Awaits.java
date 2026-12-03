package org.bbnors.api.game;

import org.bbnors.engine.InteractionEngine;
import org.bbnors.engine.timing.Waits;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Polling helper for the game managers. Unlike a bare {@code engine.waitUntil(..).test()}, an
 * interrupted wait (the runner stopping the script) is never mistaken for "condition not met":
 * it throws {@link CancellationException}, like {@code ctx.sleep}, so the action stops instead of
 * carrying on with its next click, and {@code ActionTracker} records it as cancelled.
 */
final class Awaits {

    static final Duration POLL = Duration.ofMillis(50);

    private Awaits() {
    }

    /** True once {@code c} holds; false on timeout; throws when the script is being stopped. */
    static boolean until(InteractionEngine engine, BooleanSupplier c, Duration timeout) {
        return until(engine, c, timeout, POLL);
    }

    static boolean until(InteractionEngine engine, BooleanSupplier c, Duration timeout, Duration poll) {
        Waits.Result r = engine.waitUntil(c).timeout(timeout).poll(poll).await();
        if (r.interrupted()) throw new CancellationException("script stopped while waiting");
        return r.satisfied();
    }

    /** Sleeps on the engine clock; throws when the script is being stopped. */
    static void sleep(InteractionEngine engine, long ms) {
        try {
            engine.clock().sleepNanos(ms * 1_000_000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("script stopped while sleeping");
        }
    }
}
