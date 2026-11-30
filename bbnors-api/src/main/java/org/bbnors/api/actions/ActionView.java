package org.bbnors.api.actions;

import org.bbnors.api.model.Entity;
import org.bbnors.api.model.Tile;

import java.util.List;

/**
 * Immutable copy of one action, safe to hand to any thread (overlays, Swing, logs).
 *
 * <p>{@link #target()} is only set while the action is active; terminal actions keep only
 * {@link #targetName()}, so finished history never holds on to game entities.
 *
 * @param category    "interact", "inventory", "bank", "walk", "web", "step", "script", ...
 * @param method      API method, e.g. {@code Bank.withdraw}
 * @param label       human text, e.g. "Withdraw 10 x Lobster"
 * @param params      parameters as text
 * @param result      result as text once terminal (e.g. "true", "inventory 0 -> 10")
 * @param verified    true if the game state confirmed the effect
 * @param durationMs  time from request to end (or to now, while active)
 */
public record ActionView(long id, long parentId, int depth, String category, String method, String label,
                         List<String> params, ActionState state, String targetName, Entity target,
                         Tile destination, String destinationName, String result, boolean verified,
                         String error, long requestedAtMs, long durationMs) {

    /** One-line summary for logs. */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append('#').append(id).append(' ').append(state).append(' ').append(method);
        if (!params.isEmpty()) sb.append('(').append(String.join(", ", params)).append(')');
        if (result != null) sb.append(" -> ").append(result);
        if (state == ActionState.COMPLETED) sb.append(verified ? " [verified]" : " [not verified]");
        if (error != null) sb.append(" ! ").append(error);
        sb.append(" (").append(durationMs).append(" ms)");
        return sb.toString();
    }
}
