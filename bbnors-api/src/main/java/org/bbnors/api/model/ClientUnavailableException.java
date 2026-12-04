package org.bbnors.api.model;

/**
 * A live read from the game client could not be answered: the client did not respond in time,
 * the read failed inside the client, or the client is shutting down. Thrown <i>instead of</i>
 * returning {@code false}, {@code null} or an empty list, which would be indistinguishable from a
 * real answer ("nothing is selected", "the menu is closed", "the slot is not visible").
 *
 * <p>Added in Phase 4.1. It is unchecked so that {@link GameClient} keeps its signatures; it
 * propagates out of the action that needed the answer, which the action tracker records as failed
 * with this message, and a script may catch it to back off and retry later.
 */
public class ClientUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why the answer is missing. */
    public enum Kind {
        /** The client thread did not answer within the bridge timeout (frozen, loading, minimised...). */
        TIMEOUT,
        /** The read threw inside the client. */
        FAILED,
        /** The bridge is closed or cannot reach the client thread (plugin stopping, client shutting down). */
        UNAVAILABLE
    }

    private final Kind kind;

    public ClientUnavailableException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public ClientUnavailableException(Kind kind, String message) {
        this(kind, message, null);
    }

    public Kind kind() {
        return kind;
    }
}
