package org.bbnors.api.game;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * A described, reusable game-state check. Works anywhere a {@link BooleanSupplier} does
 * ({@code ctx.waitUntil(cond)}), and with {@link org.bbnors.api.script.ScriptContext#waitFor}
 * its description becomes the failure reason when the wait times out.
 * <p>Conditions from {@link Conditions} that talk about change ("xp gained", "dialogue
 * advanced") capture their baseline when they are created: create them right before the action.
 */
public final class Condition implements BooleanSupplier {

    private final String description;
    private final BooleanSupplier test;

    private Condition(String description, BooleanSupplier test) {
        this.description = description;
        this.test = Objects.requireNonNull(test);
    }

    public static Condition of(String description, BooleanSupplier test) {
        return new Condition(description == null ? "condition" : description, test);
    }

    @Override
    public boolean getAsBoolean() {
        return test.getAsBoolean();
    }

    public String description() {
        return description;
    }

    public Condition and(Condition other) {
        return of("(" + description + ") and (" + other.description + ")", () -> getAsBoolean() && other.getAsBoolean());
    }

    public Condition or(Condition other) {
        return of("(" + description + ") or (" + other.description + ")", () -> getAsBoolean() || other.getAsBoolean());
    }

    public Condition negate() {
        return of("not (" + description + ")", () -> !getAsBoolean());
    }

    @Override
    public String toString() {
        return description;
    }
}
