package org.bbnors.api.model;

import java.util.Arrays;

/**
 * Immutable snapshot of the local player's stats and status, taken once per game tick.
 *
 * <p>"Real" is the base level (from XP). "Boosted" is the current level shown in the skills tab:
 * raised by potions, lowered by damage / drained prayer / brews. For hitpoints and prayer the
 * boosted level <i>is</i> the current HP / prayer points.
 *
 * <p>Unknown values are {@code -1}; {@link #known()} is false for {@link #UNKNOWN} (before the
 * first tick, logged out, or a backend that does not report stats).
 */
public final class PlayerStats {

    /** Varp 102 values at or above this are venom (see RuneLite's poison plugin). */
    public static final int VENOM_THRESHOLD = 1_000_000;
    /** Varp 102 values below this are anti-venom immunity; between this and 0, antipoison immunity. */
    public static final int VENOM_IMMUNITY_CUTOFF = -38;

    public static final PlayerStats UNKNOWN = builder().build();

    private final boolean known;
    private final int tick;
    private final int[] real;
    private final int[] boosted;
    private final int[] xp;
    private final int runEnergy;
    private final boolean runEnabled;
    private final boolean staminaActive;
    private final int specialPercent;
    private final int weight;
    private final int world;
    private final int combatLevel;
    private final int poisonValue;

    private PlayerStats(Builder b) {
        this.known = b.known;
        this.tick = b.tick;
        this.real = b.real.clone();
        this.boosted = b.boosted.clone();
        this.xp = b.xp.clone();
        this.runEnergy = b.runEnergy;
        this.runEnabled = b.runEnabled;
        this.staminaActive = b.staminaActive;
        this.specialPercent = b.specialPercent;
        this.weight = b.weight;
        this.world = b.world;
        this.poisonValue = b.poisonValue;
        this.combatLevel = b.combatLevel >= 0 ? b.combatLevel : computeCombatLevel(real);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Copy of this snapshot as a builder (simulator and tests). */
    public Builder toBuilder() {
        Builder b = new Builder();
        b.known = known;
        b.tick = tick;
        System.arraycopy(real, 0, b.real, 0, real.length);
        System.arraycopy(boosted, 0, b.boosted, 0, boosted.length);
        System.arraycopy(xp, 0, b.xp, 0, xp.length);
        b.runEnergy = runEnergy;
        b.runEnabled = runEnabled;
        b.staminaActive = staminaActive;
        b.specialPercent = specialPercent;
        b.weight = weight;
        b.world = world;
        b.poisonValue = poisonValue;
        return b; // combat level is recomputed from the levels unless set again
    }

    // ------------------------------------------------------------------ skills

    public boolean known() { return known; }

    /** Game tick the snapshot was taken on (-1 if unknown). */
    public int tick() { return tick; }

    /** Base level from XP, or -1. */
    public int real(Skill s) { return real[s.ordinal()]; }

    /** Current (boosted or drained) level, or -1. */
    public int boosted(Skill s) { return boosted[s.ordinal()]; }

    /** {@code boosted - real}: positive while boosted, negative while drained, 0 if unknown. */
    public int boost(Skill s) {
        int r = real(s), c = boosted(s);
        return r < 0 || c < 0 ? 0 : c - r;
    }

    /** Experience in {@code s}, or -1. */
    public int xp(Skill s) { return xp[s.ordinal()]; }

    // ------------------------------------------------------------------ hitpoints / prayer

    public int hitpoints() { return boosted(Skill.HITPOINTS); }

    public int maxHitpoints() { return real(Skill.HITPOINTS); }

    /** Current HP as 0..100 (can exceed 100 while overhealed, e.g. anglerfish), or -1. */
    public int hitpointsPercent() { return percent(hitpoints(), maxHitpoints()); }

    public int prayer() { return boosted(Skill.PRAYER); }

    public int maxPrayer() { return real(Skill.PRAYER); }

    public int prayerPercent() { return percent(prayer(), maxPrayer()); }

    // ------------------------------------------------------------------ status

    /** Run energy 0..100, or -1. */
    public int runEnergy() { return runEnergy; }

    public boolean runEnabled() { return runEnabled; }

    /** Stamina potion effect (slower run drain) active. */
    public boolean staminaActive() { return staminaActive; }

    /** Special attack energy 0..100, or -1. */
    public int specialPercent() { return specialPercent; }

    /** Carried weight in kg (may be negative with weight-reducing gear), or 0 if unknown. */
    public int weight() { return weight; }

    /** Current world number, or -1. */
    public int world() { return world; }

    /** Combat level (from the client, or computed from base levels), or -1. */
    public int combatLevel() { return combatLevel; }

    /** Raw poison varp (102): 0 none, &gt;0 poisoned, &ge;1,000,000 venomed, &lt;0 immune. */
    public int poisonValue() { return poisonValue; }

    public boolean poisoned() { return poisonValue > 0 && poisonValue < VENOM_THRESHOLD; }

    public boolean venomed() { return poisonValue >= VENOM_THRESHOLD; }

    /** Protected from poison (antipoison or anti-venom active). */
    public boolean poisonImmune() { return poisonValue < 0; }

    /** Protected from venom (anti-venom active). */
    public boolean venomImmune() { return poisonValue < VENOM_IMMUNITY_CUTOFF; }

    /** Next poison/venom hit size, or 0 when not poisoned (same formula as RuneLite's poison plugin). */
    public int poisonDamage() {
        if (venomed()) return Math.min(20, (poisonValue - 999_997) * 2);
        if (poisoned()) return (int) Math.ceil(poisonValue / 5.0);
        return 0;
    }

    // ------------------------------------------------------------------ helpers

    private static int percent(int cur, int max) {
        return cur < 0 || max <= 0 ? -1 : (int) Math.floor(cur * 100.0 / max);
    }

    /** OSRS combat level formula from base levels; -1 if any input is unknown. */
    public static int computeCombatLevel(int att, int str, int def, int hp, int ranged, int magic, int prayer) {
        if (att < 0 || str < 0 || def < 0 || hp < 0 || ranged < 0 || magic < 0 || prayer < 0) return -1;
        double base = 0.25 * (def + hp + Math.floor(prayer / 2.0));
        double melee = 0.325 * (att + str);
        double range = 0.325 * Math.floor(ranged * 1.5);
        double mage = 0.325 * Math.floor(magic * 1.5);
        return (int) Math.floor(base + Math.max(melee, Math.max(range, mage)));
    }

    private static int computeCombatLevel(int[] real) {
        return computeCombatLevel(real[Skill.ATTACK.ordinal()], real[Skill.STRENGTH.ordinal()],
                real[Skill.DEFENCE.ordinal()], real[Skill.HITPOINTS.ordinal()], real[Skill.RANGED.ordinal()],
                real[Skill.MAGIC.ordinal()], real[Skill.PRAYER.ordinal()]);
    }

    @Override
    public String toString() {
        if (!known) return "PlayerStats[unknown]";
        StringBuilder sb = new StringBuilder("PlayerStats[tick=").append(tick)
                .append(" hp=").append(hitpoints()).append('/').append(maxHitpoints())
                .append(" prayer=").append(prayer()).append('/').append(maxPrayer())
                .append(" run=").append(runEnergy).append(runEnabled ? "(on)" : "(off)")
                .append(" spec=").append(specialPercent)
                .append(" world=").append(world)
                .append(" cb=").append(combatLevel)
                .append(" poison=").append(poisonValue);
        for (Skill s : Skill.values()) {
            if (boost(s) != 0) sb.append(' ').append(s.displayName()).append(boost(s) > 0 ? "+" : "").append(boost(s));
        }
        return sb.append(']').toString();
    }

    /** Builder; levels default to -1 (unknown). Setting any value marks the snapshot as known. */
    public static final class Builder {
        private boolean known;
        private int tick = -1;
        private final int[] real = filled();
        private final int[] boosted = filled();
        private final int[] xp = filled();
        private int runEnergy = -1;
        private boolean runEnabled;
        private boolean staminaActive;
        private int specialPercent = -1;
        private int weight;
        private int world = -1;
        private int combatLevel = -1;
        private int poisonValue;

        private Builder() {
        }

        private static int[] filled() {
            int[] a = new int[Skill.count()];
            Arrays.fill(a, -1);
            return a;
        }

        public Builder tick(int v) { tick = v; known = true; return this; }

        public Builder skill(Skill s, int realLevel, int boostedLevel, int experience) {
            real[s.ordinal()] = realLevel;
            boosted[s.ordinal()] = boostedLevel;
            xp[s.ordinal()] = experience;
            known = true;
            return this;
        }

        public Builder runEnergy(int v) { runEnergy = v; known = true; return this; }
        public Builder runEnabled(boolean v) { runEnabled = v; return this; }
        public Builder staminaActive(boolean v) { staminaActive = v; return this; }
        public Builder specialPercent(int v) { specialPercent = v; return this; }
        public Builder weight(int v) { weight = v; return this; }
        public Builder world(int v) { world = v; return this; }
        public Builder combatLevel(int v) { combatLevel = v; return this; }
        public Builder poisonValue(int v) { poisonValue = v; return this; }

        public PlayerStats build() {
            return new PlayerStats(this);
        }
    }
}
