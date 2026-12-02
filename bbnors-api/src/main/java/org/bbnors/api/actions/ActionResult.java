package org.bbnors.api.actions;

/**
 * Outcome of an interaction, separating the three things a click can mean:
 * <ul>
 *   <li><b>attempted</b>: preconditions held and the API tried (moved the mouse, clicked);</li>
 *   <li><b>accepted</b>: the client took the click as the wanted action (hover or menu entry
 *       matched);</li>
 *   <li><b>verified</b>: the expected change was then observed in game state (inventory changed,
 *       dialogue advanced, interface opened...).</li>
 * </ul>
 * A delivered click is never reported as success on its own: {@link #success()} means verified.
 *
 * @param reason why it is not verified (empty when verified)
 * @param detail what was observed (e.g. "Iron ore 0 -> 5", "dialogue NPC -> OPTIONS")
 */
public record ActionResult(Status status, String reason, String detail) {

    public enum Status {
        /** A precondition failed; nothing was clicked (item missing, interface not open...). */
        NOT_ATTEMPTED,
        /** Clicked, but the client did not take it as the wanted action (menu entry missing, ...). */
        REJECTED,
        /** The client took the click; no verification was possible or requested. */
        ACCEPTED,
        /** The client took the click but the expected change was not observed in time. */
        NOT_VERIFIED,
        /** The expected change was observed. */
        VERIFIED
    }

    public ActionResult {
        reason = reason == null ? "" : reason;
        detail = detail == null ? "" : detail;
    }

    public static ActionResult notAttempted(String reason) {
        return new ActionResult(Status.NOT_ATTEMPTED, reason, "");
    }

    public static ActionResult rejected(String reason) {
        return new ActionResult(Status.REJECTED, reason, "");
    }

    public static ActionResult accepted(String detail) {
        return new ActionResult(Status.ACCEPTED, "not verified", detail);
    }

    public static ActionResult notVerified(String reason, String detail) {
        return new ActionResult(Status.NOT_VERIFIED, reason, detail);
    }

    public static ActionResult verified(String detail) {
        return new ActionResult(Status.VERIFIED, "", detail);
    }

    public boolean attempted() {
        return status != Status.NOT_ATTEMPTED;
    }

    public boolean accepted() {
        return status == Status.ACCEPTED || status == Status.NOT_VERIFIED || status == Status.VERIFIED;
    }

    public boolean verified() {
        return status == Status.VERIFIED;
    }

    /** Same as {@link #verified()}: success means the game state confirmed it. */
    public boolean success() {
        return verified();
    }

    @Override
    public String toString() {
        return status + (detail.isEmpty() ? "" : " (" + detail + ")") + (reason.isEmpty() || verified() ? "" : ": " + reason);
    }
}
