package org.bbnors.runelite;

import java.util.List;

/**
 * Pure decision logic for target highlighting (no RuneLite types, so it is unit-tested).
 * Which kind of target is it, and do the settings allow drawing it?
 */
final class HighlightRules {

    enum Kind { MONSTER, NPC, OBJECT, OTHER }

    /** What to draw; {@code null} result means draw nothing. */
    record Plan(Kind kind, boolean outline, boolean fill) { }

    record Settings(boolean master, boolean npcs, boolean monsters, boolean objects, boolean outline, boolean fill) { }

    private HighlightRules() { }

    /** An NPC is a "monster" if it can be attacked. */
    static Kind npcKind(List<String> actions) {
        return actions != null && actions.stream().anyMatch(a -> a.equalsIgnoreCase("Attack")) ? Kind.MONSTER : Kind.NPC;
    }

    static Plan decide(Kind kind, boolean alive, Settings s) {
        if (!s.master() || !alive || kind == Kind.OTHER) return null;
        boolean allowed = switch (kind) {
            case MONSTER -> s.monsters();
            case NPC -> s.npcs();
            case OBJECT -> s.objects();
            case OTHER -> false;
        };
        if (!allowed || (!s.outline() && !s.fill())) return null;
        return new Plan(kind, s.outline(), s.fill());
    }
}
