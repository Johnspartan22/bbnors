package org.bbnors.examples;

import org.bbnors.api.model.Entity;
import org.bbnors.api.model.Player;
import org.bbnors.api.query.EntityQuery;
import org.bbnors.api.script.ScriptContext;

import java.time.Duration;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * The "don't keep clicking something you can't get to" logic shared by the example scripts.
 *
 * <ol>
 *   <li>Pick targets with {@code c.walking().nearestReachable(query)}: nearest by <i>walking</i>
 *       distance, so a chicken, rock or tree just behind a fence is not "nearest".</li>
 *   <li>If targets exist but none can be walked up to, {@link #approach} walks towards the nearest
 *       one (walking opens the gate that actually leads there) and skips it if that fails.</li>
 *   <li>After clicking, {@link #started} waits for the action to begin. If the game answers
 *       "I can't reach that!", or two clicks in a row do nothing, the target is skipped for a
 *       while and the next one is used.</li>
 * </ol>
 *
 * <p>One instance per script (it counts consecutive failures). Not thread-safe; scripts run on one thread.
 */
final class Reach {

    private final Duration skipUnreachable;
    private final Duration skipNoStart;
    private int failures;

    /**
     * @param skipUnreachable how long to skip a target the game says it can't reach
     *                        (short for monsters, which wander; minutes for trees and rocks)
     * @param skipNoStart     how long to skip a target after two clicks that started nothing
     */
    Reach(Duration skipUnreachable, Duration skipNoStart) {
        this.skipUnreachable = skipUnreachable;
        this.skipNoStart = skipNoStart;
    }

    /** Nearest match of {@code query} by walking distance, skipping targets marked unreachable. */
    static <T extends Entity> Optional<T> nearest(ScriptContext c, EntityQuery<T> query) {
        return c.walking().nearestReachable(query);
    }

    /**
     * None of {@code query} can be walked up to from here: walk towards the nearest one that isn't
     * being skipped (this opens the gate that leads to it), and skip it if it still can't be
     * reached. Returns false if there is nothing left to try.
     */
    <T extends Entity> boolean approach(ScriptContext c, EntityQuery<T> query, String what) {
        Optional<T> far = query.where(t -> !c.walking().isMarkedUnreachable(t)).nearest();
        if (far.isEmpty()) return false;
        T t = far.get();
        c.status("Walking to a " + what + " past an obstacle");
        if (!c.walking().walkTo(t.tile(), 1, Duration.ofSeconds(30)) || !c.walking().canReach(t)) {
            c.log().info("Can't get to the " + what + " at " + t.tile() + ", trying another");
            c.walking().markUnreachable(t, skipUnreachable);
        }
        return true;
    }

    /**
     * Call right after clicking {@code target}, with the chat mark taken just before the click.
     * Waits up to 4 s (longer while walking there) for {@code begun} or for the game's
     * "I can't reach that!". Returns true if the action began; otherwise marks the target when
     * appropriate and returns false.
     */
    boolean started(ScriptContext c, Entity target, long chatMark, BooleanSupplier begun, String what) {
        boolean ok = c.waitUntil(() -> begun.getAsBoolean() || c.walking().unreachableSince(chatMark))
                .timeout(Duration.ofSeconds(4))
                .resetWhile(() -> moving(c))
                .await().satisfied() && begun.getAsBoolean();
        if (ok) {
            failures = 0;
            return true;
        }
        boolean unreachable = c.walking().unreachableSince(chatMark);
        if (unreachable || ++failures >= 2) {
            c.log().info((unreachable ? "Can't reach" : "Couldn't start on") + " the " + what + " at " + target.tile()
                    + ", trying another");
            c.walking().markUnreachable(target, unreachable ? skipUnreachable : skipNoStart);
            failures = 0;
        }
        return false;
    }

    private static boolean moving(ScriptContext c) {
        Player p = c.player();
        return p != null && p.moving();
    }
}
