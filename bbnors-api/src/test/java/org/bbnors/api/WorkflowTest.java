package org.bbnors.api;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.game.Condition;
import org.bbnors.api.game.Dialogue;
import org.bbnors.api.game.InventorySnapshot;
import org.bbnors.api.game.NpcService;
import org.bbnors.api.game.Production;
import org.bbnors.api.game.ProductionResult;
import org.bbnors.api.game.Timers;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.bbnors.api.InterfacesAndDialogueTest.nearServices;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Phase 3, Stage 3: end-to-end workflows that use several APIs together, the way a script would,
 * including failure and recovery paths. <b>Simulated only</b>: these prove the APIs fit together
 * and report honestly; live-client behaviour still needs the diagnostic scripts.
 */
public class WorkflowTest {

    // ================================================================== Workflow 1: inventory interaction

    @Test
    public void workflow1InventoryInteraction() {
        Simulation sim = Simulation.create(21);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 3, false, false);
        sim.game().giveItem(SimulatedGame.IRON_ORE_NOTED, "Iron ore", 10, true, true);
        ScriptContext ctx = sim.context();
        NpcService services = ctx.services();

        // Inspect
        assertEquals(3, ctx.inventory().count("Logs"));
        assertEquals(10, ctx.inventory().countNoted("Iron ore"));
        assertEquals(0, ctx.inventory().countUnnoted("Iron ore"));
        assertTrue(ctx.inventory().first(i -> i.name().equals("Iron ore")).map(Item::stackable).orElse(false));
        InventorySnapshot before = services.snapshot();

        // A failed interaction first: the game refuses, and the selection does not linger.
        ActionResult bad = ctx.inventory().useOnItem("Bronze axe", "Knife");
        assertTrue(bad.accepted());
        assertFalse(bad.verified());
        assertTrue(bad.reason(), bad.reason().contains("Nothing interesting happens"));
        assertFalse(ctx.inventory().hasSelection());
        assertTrue(services.snapshot().diff(before).isEmpty());

        // Select, use on another item, verify the resulting change.
        assertTrue(ctx.inventory().select("Knife").verified());
        assertTrue(ctx.inventory().isSelected("Knife"));
        ActionResult use = ctx.inventory().useOnItem("Knife", "Logs");   // already selected: no re-select click
        assertTrue(use.toString(), use.verified());
        assertFalse("a use click consumes the selection", ctx.inventory().hasSelection());
        assertTrue(ctx.production().isOpen());
        ProductionResult made = ctx.production().produce("Arrow shafts", 1, "Arrow shaft", Duration.ofSeconds(20));
        assertTrue(made.toString(), made.completed());

        InventorySnapshot.InventoryDelta d = services.snapshot().diff(before);
        assertEquals(-1, d.change("Logs"));
        assertEquals(15, d.change("Arrow shaft"));
        assertEquals(0, d.change("Iron ore", true));   // the notes were never touched
        assertEquals(2, d.changes().size());
    }

    // ================================================================== Workflow 2: NPC transaction

    @Test
    public void workflow2NpcTransaction() {
        Simulation sim = nearServices(22);
        sim.game().clearInventory();
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 30, false, true);
        sim.game().giveItem(SimulatedGame.IRON_ORE_NOTED, "Iron ore", 8, true, true);
        ScriptContext ctx = sim.context();

        // Locate
        Optional<Npc> phials = ctx.npcs().name("Phials").within(10).nearest();
        assertTrue(phials.isPresent());

        // Requirements not met: nothing is clicked.
        NpcService.Result tooMany = ctx.services().flow("Unnote 8")
                .requireItem("Coins", 40).requireFreeSlots(8)
                .useItemOn("Iron ore", true, "Phials").selectOption("Exchange All")
                .run(Duration.ofSeconds(10));
        assertFalse(tooMany.success());
        assertTrue(tooMany.reason(), tooMany.reason().contains("needs 40 Coins, have 30"));
        assertTrue(tooMany.steps().isEmpty());

        // A transaction that works: verified by the inventory delta, not by the clicks.
        NpcService.Result ok = ctx.services().flow("Unnote 5")
                .requireItem("Coins", 25).requireItem("Iron ore", true, 5).requireFreeSlots(5)
                .useItemOn("Iron ore", true, "Phials")
                .selectOption("Exchange 5")
                .expectGain("Iron ore", false, 5).expectLoss("Iron ore", true, 5).expectLoss("Coins", 25)
                .run(Duration.ofSeconds(15));
        assertTrue(ok + " " + ok.steps(), ok.success());
        assertEquals(List.of("Use noted Iron ore on Phials", "Select 'Exchange 5'"), ok.steps().stream().map(NpcService.StepResult::step).toList());
        assertTrue(ok.steps().stream().allMatch(s -> s.result().verified()));

        // Now 5 coins for 3 notes: the exchange can only afford 1. Reported as PARTIAL with the real
        // delta, quickly, instead of waiting out the timeout or calling it a success.
        NpcService.Result broke = ctx.services().flow("Unnote 3 more")
                .useItemOn("Iron ore", true, "Phials").selectOption("Exchange All")
                .expectGain("Iron ore", false, 3)
                .run(Duration.ofSeconds(15));
        assertFalse(broke.success());
        assertTrue(broke.toString(), broke.partial());
        assertEquals(1, broke.delta().change("Iron ore", false));
        assertEquals(-5, broke.delta().change("Coins"));
        assertTrue(broke.reason(), broke.reason().startsWith("partial: expected [+3 Iron ore]"));

        // And with no coins at all, the game refuses outright: nothing changes, the reason is the game's.
        NpcService.Result refused = ctx.services().flow("Unnote with 0 coins")
                .useItemOn("Iron ore", true, "Phials").selectOption("Exchange All")
                .expectGain("Iron ore", false, 1)
                .run(Duration.ofSeconds(15));
        assertFalse(refused.success());
        assertFalse(refused.partial());
        assertTrue(refused.reason(), refused.reason().startsWith("game:") && refused.reason().contains("enough coins"));
    }

    // ================================================================== Workflow 3: production

    @Test
    public void workflow3Production() {
        Simulation sim = Simulation.create(23);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 6, false, false);
        ScriptContext ctx = sim.context();

        // Detect: nothing open yet, then the use opens a production interface.
        assertFalse(ctx.production().isOpen());
        assertTrue(ctx.inventory().useOnItem("Knife", "Logs").verified());
        assertTrue(ctx.production().waitOpen(Duration.ofSeconds(3)).met());
        assertEquals(ctx.interfaces().group(KnownInterface.MAKE_X), ctx.production().openGroup());

        // Discover products.
        List<String> products = ctx.production().options().stream().map(Production.Option::label).toList();
        assertEquals(List.of("Arrow shafts", "Shortbow (u)"), products);

        // Quantity 4 has no button: the X prompt is used and checked before submitting.
        int xp = ctx.stats().xp(Skill.FLETCHING);
        ProductionResult r = ctx.production().produce("Arrow shafts", 4, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(r.toString(), ProductionResult.Outcome.COMPLETED, r.outcome());
        assertEquals(60, r.produced());
        assertEquals(2, ctx.inventory().count("Logs"));
        assertEquals(20, ctx.stats().xp(Skill.FLETCHING) - xp);

        // Ask for more than the materials allow: partial, with the real count.
        ctx.inventory().useOnItem("Knife", "Logs");
        ctx.production().waitOpen(Duration.ofSeconds(3));
        ProductionResult partial = ctx.production().produce("Arrow shafts", 10, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(partial.toString(), ProductionResult.Outcome.PARTIAL, partial.outcome());
        assertEquals(30, partial.produced());
        assertEquals(2, partial.actions());
        assertTrue(ctx.chat().lastGame().orElseThrow().contains("run out of logs"));
    }

    @Test
    public void workflow3ProductionInterruptedAndResumed() {
        Simulation sim = Simulation.create(24);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", 4, false, false);
        sim.game().setSkill(Skill.FLETCHING, 80, 1);
        ScriptContext ctx = sim.context();
        ctx.inventory().useOnItem("Knife", "Logs");
        ctx.production().waitOpen(Duration.ofSeconds(3));
        ProductionResult first = ctx.production().produce("Arrow shafts", 4, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(ProductionResult.Outcome.INTERRUPTED, first.outcome());

        // Recover like a script: dismiss the level-up, start again for the remaining actions.
        assertTrue(ctx.dialogue().continueDialogue().verified());
        int remaining = 4 - first.actions();
        ctx.inventory().useOnItem("Knife", "Logs");
        ctx.production().waitOpen(Duration.ofSeconds(3));
        ProductionResult rest = ctx.production().produce("Arrow shafts", remaining, "Arrow shaft", Duration.ofSeconds(60));
        assertEquals(rest.toString(), ProductionResult.Outcome.COMPLETED, rest.outcome());
        assertEquals(60, ctx.inventory().count("Arrow shaft"));
        assertEquals(0, ctx.inventory().count("Logs"));
    }

    // ================================================================== Workflow 4: gathering and banking

    /**
     * A small gathering script built only from the public API: chop until the inventory is full,
     * bank the logs, and recover from what the game throws at it (an interface left open, level-up
     * interruptions, a tree that will not give logs). Stats, XP, chat, conditions, timers,
     * interfaces, dialogue, objects, inventory and banking all take part.
     */
    @Test
    public void workflow4GatheringAndBanking() {
        Simulation sim = Simulation.create(25);
        ScriptContext ctx = sim.context();
        sim.game().openTanning();                                    // unexpected state at start
        Timers timers = ctx.timers();
        timers.start("session", Duration.ofMinutes(30));

        int levelBefore = ctx.stats().base(Skill.WOODCUTTING);
        int xpBefore = ctx.stats().xp(Skill.WOODCUTTING);
        int recoveredInterfaces = 0, levelUps = 0, reclicks = 0;

        // Recovery 1: close whatever was left open, verified by the interface actually closing.
        if (ctx.interfaces().isOpen(KnownInterface.TANNING)) {
            int g = ctx.interfaces().group(KnownInterface.TANNING);
            ActionResult closed = ctx.interfaces().clickAndWait(ctx.interfaces().query(g).action("Close").first().orElseThrow(),
                    "Close", ctx.conditions().interfaceClosed(g), Duration.ofSeconds(2));
            assertTrue(closed.verified());
            recoveredInterfaces++;
        }

        int loops = 0;
        while (!ctx.inventory().isFull() && !timers.expired("session") && loops++ < 400) {
            if (ctx.dialogue().type() == Dialogue.Type.LEVEL_UP) {          // Recovery 2: level-up interrupts
                assertTrue(ctx.dialogue().continueDialogue().verified());
                levelUps++;
                continue;
            }
            Optional<GameObject> tree = ctx.objects().name("Tree").action("Chop down").nearest();
            if (tree.isEmpty()) {
                ctx.waitFor(ctx.conditions().ticksPassed(2), Duration.ofSeconds(3));
                continue;
            }
            if (ctx.player().tile().steps(tree.get().tile()) > 4) {   // same metric walkTo uses (Chebyshev)
                ctx.walking().walkTo(tree.get().tile(), 3, Duration.ofSeconds(60));
                continue;
            }
            Condition gotLog = ctx.conditions().inventoryCountChanged("Logs");
            Condition stopped = ctx.conditions().objectGone(tree.get())
                    .or(ctx.conditions().dialogueOpen())
                    .or(ctx.conditions().idleFor(4));
            if (!ctx.interact(tree.get(), "Chop down")) {
                // Not clickable from here (behind the fence, off screen...): get next to it. Never
                // retry instantly: a failed click that does not pass game time would spin forever.
                ctx.walking().walkTo(tree.get().tile(), 1, Duration.ofSeconds(30));
                ctx.waitFor(ctx.conditions().ticksPassed(1), Duration.ofSeconds(2));
                continue;
            }
            timers.start("no-progress", Duration.ofSeconds(45));      // Recovery 3: re-click if stuck
            while (!ctx.inventory().isFull() && !timers.expired("no-progress")) {
                if (ctx.waitFor(gotLog.or(stopped), Duration.ofSeconds(15)).met() && !gotLog.getAsBoolean()) break;
                if (gotLog.getAsBoolean()) {
                    gotLog = ctx.conditions().inventoryCountChanged("Logs");
                    timers.reset("no-progress");
                }
            }
            if (timers.expired("no-progress")) reclicks++;
        }
        assertTrue("inventory filled within the session", ctx.inventory().isFull());
        int logs = ctx.inventory().count("Logs");
        assertTrue(logs >= 20);
        assertTrue(ctx.stats().xp(Skill.WOODCUTTING) - xpBefore == logs * 25);
        assertTrue(ctx.chat().messages().stream().filter(m -> m.contains("You get some logs")).count() >= 1);
        assertTrue("level-ups happened and were dismissed", levelUps >= 1 && ctx.stats().base(Skill.WOODCUTTING) > levelBefore);
        assertEquals(1, recoveredInterfaces);
        assertTrue(reclicks >= 0);

        // Bank, verified by snapshots rather than by the click results alone.
        InventorySnapshot before = ctx.services().snapshot();
        assertTrue(ctx.bank().open());
        assertTrue(ctx.interfaces().isOpen(KnownInterface.BANK));
        assertTrue(ctx.bank().depositAll("Logs"));
        assertTrue(ctx.waitFor(ctx.conditions().itemGone("Logs"), Duration.ofSeconds(3)).met());
        assertTrue(ctx.bank().close());
        InventorySnapshot.InventoryDelta banked = ctx.services().snapshot().diff(before);
        assertEquals(-logs, banked.change("Logs"));
        assertEquals(1, banked.changes().size());                 // only the logs moved; the axe stayed
        assertEquals(logs, sim.game().itemsBanked());
        assertFalse(ctx.interfaces().isOpen(KnownInterface.BANK));
        assertTrue(timers.running("session"));
    }
}
