package org.bbnors.api.game;

/**
 * Outcome of waiting for a {@link Condition}.
 *
 * @param met         the condition became true
 * @param elapsedMs   time waited (engine clock)
 * @param description what was waited for
 * @param reason      empty when met; otherwise why not ("timed out after 3000 ms waiting for: xp gained in Mining")
 */
public record WaitResult(boolean met, long elapsedMs, String description, String reason) {

    public WaitResult {
        description = description == null ? "" : description;
        reason = reason == null ? "" : reason;
    }

    public boolean timedOut() {
        return !met;
    }

    @Override
    public String toString() {
        return met ? "met after " + elapsedMs + " ms: " + description : reason;
    }
}
