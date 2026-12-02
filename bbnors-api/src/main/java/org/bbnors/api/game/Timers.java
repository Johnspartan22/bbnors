package org.bbnors.api.game;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Named timers, in game ticks or wall-clock time (the engine clock, so simulations are
 * deterministic). Any name works: potions, cooldowns, "last bank", break schedules...
 * <pre>{@code
 *   ctx.timers().startTicks("eat", 3);                     // eating delay: 3 ticks
 *   ctx.timers().start("super_strength", Duration.ofMinutes(5));
 *   if (ctx.timers().expired("super_strength")) ...;
 * }</pre>
 * <b>Timers are estimates.</b> For boosts, prefer the real numbers in {@link Stats#boost} (they
 * account for decay, drains and restores); use a timer only to schedule a re-check or where the
 * game exposes nothing.
 */
public final class Timers {

    /** One game tick in milliseconds. */
    public static final long TICK_MS = 600;

    public enum Mode { TICKS, WALL_CLOCK }

    private final GameState state;
    private final LongSupplier nanos;
    private final Map<String, Timer> timers = new LinkedHashMap<>();

    public Timers(GameState state, LongSupplier nanos) {
        this.state = state;
        this.nanos = nanos;
    }

    /** A named timer. Elapsed time counts from start; stop() freezes it; reset() restarts it. */
    public final class Timer {
        private final String name;
        private final Mode mode;
        private final long length;   // ticks or nanos
        private long startedAt;      // tick or nanos
        private long stoppedAt = -1; // tick or nanos when stopped, -1 while running

        private Timer(String name, Mode mode, long length) {
            this.name = name;
            this.mode = mode;
            this.length = length;
            this.startedAt = now();
        }

        private long now() {
            return mode == Mode.TICKS ? state.client().tick() : nanos.getAsLong();
        }

        public String name() { return name; }

        public Mode mode() { return mode; }

        public synchronized boolean running() { return stoppedAt < 0; }

        /** Stops counting; elapsed time is frozen until {@link #reset()}. */
        public synchronized void stop() {
            if (stoppedAt < 0) stoppedAt = now();
        }

        /** Restarts from zero with the same length (running). */
        public synchronized void reset() {
            startedAt = now();
            stoppedAt = -1;
        }

        /** Elapsed ticks (tick timers), or elapsed wall time / 600 ms (clock timers). */
        public synchronized long elapsedTicks() {
            long e = (stoppedAt >= 0 ? stoppedAt : now()) - startedAt;
            return mode == Mode.TICKS ? e : e / (TICK_MS * 1_000_000);
        }

        public synchronized Duration elapsed() {
            long e = (stoppedAt >= 0 ? stoppedAt : now()) - startedAt;
            return mode == Mode.TICKS ? Duration.ofMillis(e * TICK_MS) : Duration.ofNanos(e);
        }

        public Duration length() {
            return mode == Mode.TICKS ? Duration.ofMillis(length * TICK_MS) : Duration.ofNanos(length);
        }

        public Duration remaining() {
            Duration r = length().minus(elapsed());
            return r.isNegative() ? Duration.ZERO : r;
        }

        public long remainingTicks() {
            if (mode == Mode.TICKS) return Math.max(0, length - elapsedTicks());
            return (remaining().toMillis() + TICK_MS - 1) / TICK_MS;
        }

        public boolean expired() {
            return mode == Mode.TICKS ? elapsedTicks() >= length : !elapsed().minus(length()).isNegative();
        }

        @Override
        public String toString() {
            return "Timer[" + name + " " + mode + " elapsed=" + elapsed().toMillis() + "ms remaining=" + remaining().toMillis()
                    + "ms" + (running() ? "" : " stopped") + (expired() ? " expired" : "") + "]";
        }
    }

    // ---------------------------------------------------------------- management

    /** Starts (or restarts) a wall-clock timer. */
    public synchronized Timer start(String name, Duration length) {
        Timer t = new Timer(name, Mode.WALL_CLOCK, length.toNanos());
        timers.put(name, t);
        return t;
    }

    /** Starts (or restarts) a game-tick timer. */
    public synchronized Timer startTicks(String name, int ticks) {
        Timer t = new Timer(name, Mode.TICKS, ticks);
        timers.put(name, t);
        return t;
    }

    public synchronized Optional<Timer> get(String name) {
        return Optional.ofNullable(timers.get(name));
    }

    public synchronized boolean exists(String name) {
        return timers.containsKey(name);
    }

    public synchronized List<Timer> all() {
        return List.copyOf(timers.values());
    }

    /** Stops a timer (freezes its elapsed time). No-op for unknown names. */
    public void stop(String name) {
        get(name).ifPresent(Timer::stop);
    }

    /** Restarts a timer from zero. No-op for unknown names. */
    public void reset(String name) {
        get(name).ifPresent(Timer::reset);
    }

    public synchronized void remove(String name) {
        timers.remove(name);
    }

    public synchronized void clear() {
        timers.clear();
    }

    // ---------------------------------------------------------------- shortcuts (unknown names: zero / not running)

    public boolean running(String name) {
        return get(name).map(Timer::running).orElse(false);
    }

    /** True if the timer has run its length, <b>or does not exist</b> (nothing pending). */
    public boolean expired(String name) {
        return get(name).map(Timer::expired).orElse(true);
    }

    public Duration elapsed(String name) {
        return get(name).map(Timer::elapsed).orElse(Duration.ZERO);
    }

    public Duration remaining(String name) {
        return get(name).map(Timer::remaining).orElse(Duration.ZERO);
    }

    public long remainingTicks(String name) {
        return get(name).map(Timer::remainingTicks).orElse(0L);
    }
}
