package org.bbnors.api.actions;

/**
 * Lifecycle of a tracked action.
 *
 * <pre>
 *   QUEUED ──start──▶ EXECUTING ──▶ COMPLETED | FAILED | CANCELLED
 *   REQUESTED ─────▶ EXECUTING ──▶ ...
 *   QUEUED ──(parent ended / plan changed)──▶ CANCELLED
 * </pre>
 * <ul>
 *   <li>{@link #REQUESTED} – an API method was called; preconditions are being checked.</li>
 *   <li>{@link #QUEUED} – the framework has planned this step but not started it (e.g. the
 *       remaining legs of a web walk, or the steps of a bank trip).</li>
 *   <li>{@link #EXECUTING} – input is being sent / the framework is waiting on the game.</li>
 *   <li>{@link #COMPLETED} – the method finished its contract. Check {@link ActionView#verified()}:
 *       {@code true} means the game state confirmed the effect (item left the inventory, bank
 *       opened, arrived at the tile); {@code false} means only the click/keypress was delivered.</li>
 *   <li>{@link #FAILED} – it did not work; {@link ActionView#error()} says why.</li>
 *   <li>{@link #CANCELLED} – the script was stopped, or the plan it belonged to was abandoned.</li>
 * </ul>
 */
public enum ActionState {
    REQUESTED, QUEUED, EXECUTING, COMPLETED, FAILED, CANCELLED;

    public boolean terminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public boolean active() {
        return this == REQUESTED || this == EXECUTING;
    }
}
