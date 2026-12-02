package org.bbnors.api.model;

import java.util.Locale;
import java.util.Optional;

/**
 * OSRS skills, in the game's own order (the order of the skills tab and of RuneLite's
 * {@code net.runelite.api.Skill}). Adapters map their client's skill type by {@link #name()}.
 */
public enum Skill {
    ATTACK("Attack"),
    DEFENCE("Defence"),
    STRENGTH("Strength"),
    HITPOINTS("Hitpoints"),
    RANGED("Ranged"),
    PRAYER("Prayer"),
    MAGIC("Magic"),
    COOKING("Cooking"),
    WOODCUTTING("Woodcutting"),
    FLETCHING("Fletching"),
    FISHING("Fishing"),
    FIREMAKING("Firemaking"),
    CRAFTING("Crafting"),
    SMITHING("Smithing"),
    MINING("Mining"),
    HERBLORE("Herblore"),
    AGILITY("Agility"),
    THIEVING("Thieving"),
    SLAYER("Slayer"),
    FARMING("Farming"),
    RUNECRAFT("Runecraft"),
    HUNTER("Hunter"),
    CONSTRUCTION("Construction"),
    SAILING("Sailing");

    private static final Skill[] VALUES = values();

    private final String displayName;

    Skill(String displayName) {
        this.displayName = displayName;
    }

    /** Name as shown in game ("Woodcutting"). */
    public String displayName() {
        return displayName;
    }

    /**
     * Looks a skill up by enum name or display name, case-insensitively ("mining", "MINING",
     * "Mining"). Empty for unknown names (e.g. RuneLite's legacy {@code OVERALL}).
     */
    public static Optional<Skill> fromName(String name) {
        if (name == null) return Optional.empty();
        String n = name.trim().toUpperCase(Locale.ROOT);
        for (Skill s : VALUES) {
            if (s.name().equals(n)) return Optional.of(s);
        }
        return Optional.empty();
    }

    /** Number of skills ({@code values().length}, without allocating). */
    public static int count() {
        return VALUES.length;
    }
}
