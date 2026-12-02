package org.bbnors.api.game;

import org.bbnors.api.model.PlayerStats;
import org.bbnors.api.model.Skill;

/**
 * The local player's levels, hitpoints, prayer, run energy and status, read from the per-tick
 * {@link PlayerStats} snapshot. Every call is a field read: cheap enough to use in wait
 * conditions.
 * <pre>{@code
 *   if (ctx.stats().hpPercent() < 50) ctx.inventory().interact("Lobster", "Eat");
 *   if (ctx.stats().boost(Skill.STRENGTH) < 3) ctx.inventory().interact("Super strength(4)", "Drink");
 *   int xp = ctx.stats().xp(Skill.MINING);   // ... later: ctx.stats().xp(Skill.MINING) > xp
 * }</pre>
 * Values are {@code -1} while unknown (before the first tick or on a backend without stats);
 * check {@link #known()} if that matters.
 */
public final class Stats {

    private final GameState state;

    public Stats(GameState state) {
        this.state = state;
    }

    /** The whole snapshot (consistent: every value from the same tick). */
    public PlayerStats snapshot() {
        PlayerStats s = state.client().stats();
        return s != null ? s : PlayerStats.UNKNOWN;
    }

    public boolean known() { return snapshot().known(); }

    // ---------------------------------------------------------------- levels

    /** Base level (from XP). */
    public int base(Skill s) { return snapshot().real(s); }

    /** Current level including boosts and drains (what the skills tab shows on the left). */
    public int boosted(Skill s) { return snapshot().boosted(s); }

    /** Alias of {@link #boosted(Skill)}. */
    public int current(Skill s) { return boosted(s); }

    /** {@code boosted - base}: &gt;0 boosted, &lt;0 drained, 0 normal or unknown. */
    public int boost(Skill s) { return snapshot().boost(s); }

    public boolean isBoosted(Skill s) { return boost(s) > 0; }

    public boolean isDrained(Skill s) { return boost(s) < 0; }

    public int xp(Skill s) { return snapshot().xp(s); }

    /** True if the base level is at least {@code level} (requirement checks). */
    public boolean hasLevel(Skill s, int level) { return base(s) >= level; }

    public int combatLevel() { return snapshot().combatLevel(); }

    // ---------------------------------------------------------------- hitpoints / prayer

    public int hp() { return snapshot().hitpoints(); }

    public int maxHp() { return snapshot().maxHitpoints(); }

    /** 0..100 (floor), or -1. */
    public int hpPercent() { return snapshot().hitpointsPercent(); }

    /** HP the player is missing (0 at full or overhealed), or -1. */
    public int hpMissing() {
        PlayerStats s = snapshot();
        return s.hitpoints() < 0 || s.maxHitpoints() < 0 ? -1 : Math.max(0, s.maxHitpoints() - s.hitpoints());
    }

    public int prayer() { return snapshot().prayer(); }

    public int maxPrayer() { return snapshot().maxPrayer(); }

    public int prayerPercent() { return snapshot().prayerPercent(); }

    // ---------------------------------------------------------------- status

    public int runEnergy() { return snapshot().runEnergy(); }

    public boolean runEnabled() { return snapshot().runEnabled(); }

    public boolean staminaActive() { return snapshot().staminaActive(); }

    public int specialPercent() { return snapshot().specialPercent(); }

    public int weight() { return snapshot().weight(); }

    public int world() { return snapshot().world(); }

    public boolean poisoned() { return snapshot().poisoned(); }

    public boolean venomed() { return snapshot().venomed(); }

    /** Poisoned or venomed. */
    public boolean poisonedOrVenomed() {
        PlayerStats s = snapshot();
        return s.poisoned() || s.venomed();
    }

    public boolean poisonImmune() { return snapshot().poisonImmune(); }

    public boolean venomImmune() { return snapshot().venomImmune(); }
}
