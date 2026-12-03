package org.bbnors.api;

import org.bbnors.api.game.Condition;
import org.bbnors.api.game.Timers;
import org.bbnors.api.game.WaitResult;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Wait conditions and timers (2026-12-02). Simulated only (engine clock, simulated ticks). */
public class ConditionsAndTimersTest {

    // ------------------------------------------------------------------ conditions

    @Test
    public void xpInventoryIdleAndObjectChangeWhileChopping() {
        Simulation sim = Simulation.create(7);
        ScriptContext ctx = sim.context();
        GameObject tree = ctx.objects().name("Tree").action("Chop down").nearest().orElseThrow();
        ctx.walking().walkTo(tree.tile(), 4, Duration.ofSeconds(60));
        tree = ctx.objects().name("Tree").action("Chop down").nearest().orElseThrow();

        Condition xp = ctx.conditions().xpGained(Skill.WOODCUTTING);
        Condition logs = ctx.conditions().inventoryCountChanged("Logs");
        Condition gone = ctx.conditions().objectGone(tree);
        assertFalse(xp.getAsBoolean() || logs.getAsBoolean() || gone.getAsBoolean());

        assertTrue(ctx.interact(tree, "Chop down"));
        assertTrue(ctx.waitFor(ctx.conditions().animating(), Duration.ofSeconds(10)).met());
        WaitResult r = ctx.waitFor(xp, Duration.ofSeconds(90));
        assertTrue(r.toString(), r.met());
        assertTrue(logs.getAsBoolean());

        // Like a real script: keep chopping until the tree is gone or we have 8 logs. Level-ups
        // (which interrupt chopping in OSRS, and in the simulator) are recovered by clicking again.
        Condition done = gone.or(ctx.conditions().inventoryCount("Logs", n -> n >= 8, ">= 8"));
        for (int attempt = 0; attempt < 30 && !done.getAsBoolean(); attempt++) {
            ctx.waitFor(done.or(ctx.conditions().idleFor(2)), Duration.ofSeconds(60));
            if (!done.getAsBoolean() && ctx.conditions().idle().getAsBoolean()) {
                if (ctx.dialogue().type() == org.bbnors.api.game.Dialogue.Type.LEVEL_UP) ctx.dialogue().continueDialogue();
                ctx.objects().id(tree.id()).within(2).nearest().ifPresent(t -> ctx.interact(t, "Chop down"));
            }
        }
        assertTrue("tree gone or 8 logs", done.getAsBoolean());
        assertTrue(ctx.stats().base(Skill.WOODCUTTING) >= 2);   // at least one level-up happened on the way
        assertTrue(ctx.chat().messages().stream().anyMatch(m -> m.contains("advanced your Woodcutting level")));
        assertTrue(ctx.waitFor(ctx.conditions().idleFor(3), Duration.ofMinutes(5)).met());
        assertTrue(ctx.conditions().idle().getAsBoolean());
    }

    @Test
    public void statsHpAndChatConditions() {
        Simulation sim = Simulation.create(2);
        ScriptContext ctx = sim.context();
        Condition hp = ctx.conditions().hpChanged();
        Condition stats = ctx.conditions().statsChanged();
        Condition low = ctx.conditions().hpAtMostPercent(50);
        Condition chat = ctx.conditions().chatContains("no ore");
        assertFalse(hp.getAsBoolean() || stats.getAsBoolean() || low.getAsBoolean() || chat.getAsBoolean());

        sim.game().damage(6);
        assertTrue(hp.getAsBoolean());
        assertTrue(stats.getAsBoolean());
        assertTrue(low.getAsBoolean());

        Condition boosted = ctx.conditions().boostedLevel(Skill.STRENGTH, l -> l > 1, "> 1");
        assertFalse(boosted.getAsBoolean());
        sim.game().setSkill(Skill.STRENGTH, 0, 4);
        assertTrue(boosted.getAsBoolean());

        sim.game().addGameMessage("There is no ore currently available in this rock.");
        assertTrue(chat.getAsBoolean());
    }

    @Test
    public void interfaceOpenCloseConditions() {
        Simulation sim = Simulation.create(3);
        ScriptContext ctx = sim.context();
        Condition open = ctx.conditions().interfaceOpen(KnownInterface.TANNING);
        assertFalse(open.getAsBoolean());
        sim.game().openTanning();
        assertTrue(open.getAsBoolean());
        int group = ctx.interfaces().group(KnownInterface.TANNING);
        assertFalse(ctx.conditions().interfaceClosed(group).getAsBoolean());
        ctx.interfaces().click(ctx.interfaces().query(group).action("Close").first().orElseThrow(), "Close");
        assertTrue(ctx.waitFor(ctx.conditions().interfaceClosed(KnownInterface.TANNING), Duration.ofSeconds(2)).met());
    }

    @Test
    public void timeoutsNameTheConditionAndCombinatorsDescribeThemselves() {
        ScriptContext ctx = Simulation.create(4).context();
        Condition never = ctx.conditions().itemPresent("Dragon bones");
        WaitResult r = ctx.waitFor(never, Duration.ofMillis(800));
        assertFalse(r.met());
        assertTrue(r.timedOut());
        assertEquals("timed out after 800 ms waiting for: 'Dragon bones' in inventory", r.reason());
        assertTrue(r.elapsedMs() >= 800);

        Condition c = never.or(ctx.conditions().ticksPassed(2));
        assertEquals("('Dragon bones' in inventory) or (2 ticks pass)", c.description());
        assertTrue(ctx.waitFor(c, Duration.ofSeconds(3)).met());
        assertTrue(never.negate().getAsBoolean());
        assertFalse(never.and(c).getAsBoolean());
    }

    @Test
    public void itemProducedAndGoneConditions() {
        Simulation sim = Simulation.create(5);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 1, false, false);
        ScriptContext ctx = sim.context();
        Condition shafts = ctx.conditions().itemProduced("Arrow shaft", 15);
        Condition logsGone = ctx.conditions().itemGone("Logs");
        ctx.inventory().useOnItem("Knife", "Logs");
        ctx.production().waitOpen(Duration.ofSeconds(2));
        ctx.production().make("Arrow shafts", 1);
        assertTrue(ctx.waitFor(shafts.and(logsGone), Duration.ofSeconds(10)).met());
    }

    // ------------------------------------------------------------------ timers

    @Test
    public void tickTimersFollowGameTicks() {
        ScriptContext ctx = Simulation.create(6).context();
        Timers t = ctx.timers();
        Timers.Timer eat = t.startTicks("eat", 3);
        assertTrue(t.running("eat"));
        assertFalse(t.expired("eat"));
        assertEquals(3, t.remainingTicks("eat"));
        ctx.sleep(1250);                                   // two 600 ms ticks
        assertEquals(2, eat.elapsedTicks());
        assertEquals(1, eat.remainingTicks());
        assertEquals(Duration.ofMillis(1200), eat.elapsed());
        ctx.sleep(600);
        assertTrue(eat.expired());
        assertEquals(Duration.ZERO, eat.remaining());
    }

    @Test
    public void wallClockTimersStopResetAndUnknownNames() {
        ScriptContext ctx = Simulation.create(7).context();
        Timers t = ctx.timers();
        t.start("super_strength", Duration.ofSeconds(10));
        ctx.sleep(4000);
        assertEquals(4000, t.elapsed("super_strength").toMillis());
        assertEquals(6000, t.remaining("super_strength").toMillis());
        assertEquals(10, t.remainingTicks("super_strength"));   // 6000 ms, rounded up to ticks

        t.stop("super_strength");
        assertFalse(t.running("super_strength"));
        ctx.sleep(3000);
        assertEquals(4000, t.elapsed("super_strength").toMillis());   // frozen while stopped

        t.reset("super_strength");
        assertTrue(t.running("super_strength"));
        assertEquals(0, t.elapsed("super_strength").toMillis());
        ctx.sleep(10_000);
        assertTrue(t.expired("super_strength"));

        assertTrue(t.expired("never-started"));       // nothing pending
        assertFalse(t.running("never-started"));
        assertEquals(Duration.ZERO, t.remaining("never-started"));
        t.startTicks("a", 1);
        assertEquals(2, t.all().size());
        t.remove("a");
        assertFalse(t.exists("a"));
        t.clear();
        assertTrue(t.all().isEmpty());
    }
}
