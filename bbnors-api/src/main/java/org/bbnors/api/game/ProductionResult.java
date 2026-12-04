package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;

/**
 * What a production run actually did, measured from the inventory (see
 * {@link Production#produce}).
 *
 * @param outcome   how the run ended
 * @param requested make-actions asked for ({@link Production#ALL} for "as many as possible")
 * @param produced  items gained (net increase of the produced item's count, never negative)
 * @param perAction items one make-action yields: as passed to {@code produce(..., perAction, ...)},
 *                  else inferred as the smallest increase observed (15 arrow shafts per log...);
 *                  0 if nothing was produced. An inferred yield from a single increase is
 *                  ambiguous (see the PARTIAL reason)
 * @param reason    why it ended when not COMPLETED (refusal message, interruption, timeout...)
 * @param start     result of choosing the product and quantity
 */
public record ProductionResult(Outcome outcome, int requested, int produced, int perAction, String reason, ActionResult start) {

    public enum Outcome {
        /** The requested number of actions completed (for ALL: production ran and stopped by itself). */
        COMPLETED,
        /** Some produced, then production stopped by itself before the requested amount (usually out of materials). */
        PARTIAL,
        /** Production was interrupted (a level-up or other dialogue / interface opened, or the player moved). */
        INTERRUPTED,
        /** Still producing (not idle) when the timeout ran out; {@code produced} may be 0 for a slow first item. */
        TIMED_OUT,
        /** Production started, then stopped (or was refused) without producing anything. */
        NOTHING_PRODUCED,
        /** The product / quantity could not be chosen, or production never began. */
        NOT_STARTED
    }

    public ProductionResult {
        reason = reason == null ? "" : reason;
    }

    /** Make-actions completed (produced / perAction), 0 when unknown. */
    public int actions() {
        return perAction <= 0 ? 0 : produced / perAction;
    }

    public boolean completed() {
        return outcome == Outcome.COMPLETED;
    }

    /** The game refused (the reason quotes its message, e.g. "game: You need a Smithing level of 15..."). */
    public boolean refused() {
        return reason.startsWith("game:") || (start != null && start.reason().startsWith("game:"));
    }

    @Override
    public String toString() {
        String want = requested == Production.ALL ? "all" : Integer.toString(requested);
        return outcome + ": " + produced + " produced (" + actions() + " of " + want + " actions"
                + (perAction > 1 ? ", " + perAction + " per action" : "") + ")" + (reason.isEmpty() ? "" : " - " + reason);
    }
}
