package org.bbnors.runelite;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure logic: no RuneLite client needed. */
public class HighlightRulesTest {

    private static final HighlightRules.Settings ALL = new HighlightRules.Settings(true, true, true, true, true, false);

    @Test
    public void attackableNpcsAreMonsters() {
        assertEquals(HighlightRules.Kind.MONSTER, HighlightRules.npcKind(List.of("Attack", "Examine")));
        assertEquals(HighlightRules.Kind.NPC, HighlightRules.npcKind(List.of("Talk-to", "Bank")));
        assertEquals(HighlightRules.Kind.NPC, HighlightRules.npcKind(null));
    }

    @Test
    public void eachKindHasItsOwnToggle() {
        assertTrue(HighlightRules.decide(HighlightRules.Kind.MONSTER, true, ALL).outline());
        HighlightRules.Settings noMonsters = new HighlightRules.Settings(true, true, false, true, true, false);
        assertNull(HighlightRules.decide(HighlightRules.Kind.MONSTER, true, noMonsters));
        assertTrue(HighlightRules.decide(HighlightRules.Kind.NPC, true, noMonsters) != null);
        HighlightRules.Settings noObjects = new HighlightRules.Settings(true, true, true, false, true, false);
        assertNull(HighlightRules.decide(HighlightRules.Kind.OBJECT, true, noObjects));
    }

    @Test
    public void masterSwitchDeadTargetsAndNothingToDrawMeanNoHighlight() {
        assertNull(HighlightRules.decide(HighlightRules.Kind.NPC, true, new HighlightRules.Settings(false, true, true, true, true, true)));
        assertNull("stale/despawned target is never drawn", HighlightRules.decide(HighlightRules.Kind.NPC, false, ALL));
        assertNull(HighlightRules.decide(HighlightRules.Kind.OBJECT, true, new HighlightRules.Settings(true, true, true, true, false, false)));
        HighlightRules.Plan fillOnly = HighlightRules.decide(HighlightRules.Kind.OBJECT, true, new HighlightRules.Settings(true, true, true, true, false, true));
        assertTrue(fillOnly.fill() && !fillOnly.outline());
    }
}
