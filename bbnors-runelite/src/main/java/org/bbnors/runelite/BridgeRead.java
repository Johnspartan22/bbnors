package org.bbnors.runelite;

import org.bbnors.api.model.ClientUnavailableException;

/**
 * The outcome of one client-thread read: an answer, or an explicit reason there is none.
 * A legitimate {@code false} / {@code null} / empty answer is {@link Status#OK}; only OK carries a
 * value, so "unknown" can never be read as "no" (Phase 4.1).
 */
final class BridgeRead<T> {

    enum Status { OK, TIMEOUT, FAILED, UNAVAILABLE }

    private final Status status;
    private final T value;
    private final String problem;
    private final Throwable cause;

    private BridgeRead(Status status, T value, String problem, Throwable cause) {
        this.status = status;
        this.value = value;
        this.problem = problem;
        this.cause = cause;
    }

    static <T> BridgeRead<T> ok(T value) {
        return new BridgeRead<>(Status.OK, value, "", null);
    }

    static <T> BridgeRead<T> timeout(long ms) {
        return new BridgeRead<>(Status.TIMEOUT, null, "client thread did not answer within " + ms + " ms", null);
    }

    static <T> BridgeRead<T> failed(Throwable cause) {
        return new BridgeRead<>(Status.FAILED, null, "client-thread read failed: " + cause, cause);
    }

    static <T> BridgeRead<T> unavailable(String why) {
        return new BridgeRead<>(Status.UNAVAILABLE, null, "client thread unavailable: " + why, null);
    }

    Status status() {
        return status;
    }

    boolean ok() {
        return status == Status.OK;
    }

    /** Why there is no answer (empty when OK). */
    String problem() {
        return problem;
    }

    /** The answer; throws {@link ClientUnavailableException} when there is none. */
    T orThrow() {
        if (status == Status.OK) return value;
        ClientUnavailableException.Kind k = switch (status) {
            case TIMEOUT -> ClientUnavailableException.Kind.TIMEOUT;
            case FAILED -> ClientUnavailableException.Kind.FAILED;
            default -> ClientUnavailableException.Kind.UNAVAILABLE;
        };
        throw new ClientUnavailableException(k, problem, cause);
    }

    /** The answer, or {@code placeholder} when there is none: only for text meant for people (diagnostics). */
    T orDescribe(T placeholder) {
        return status == Status.OK ? value : placeholder;
    }

    @Override
    public String toString() {
        return status == Status.OK ? "OK(" + value + ")" : status + ": " + problem;
    }
}
