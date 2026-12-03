package org.bbnors.api;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.game.Production;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;
import java.util.List;

import static org.bbnors.api.InterfacesAndDialogueTest.npc;
import static org.bbnors.api.InterfacesAndDialogueTest.nearServices;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Item selection, use-on, examine and the generic production manager (2026-12-02). Simulated only. */
public class SelectionAndProductionTest {

    private static Simulation withFletchingKit(long seed, int logs) {
        Simulation sim = Simulation.create(seed);
        sim.game().giveItem(SimulatedGame.KNIFE, "Knife", 1, false, false);
        sim.game().giveItem(SimulatedGame.LOGS, "Logs", logs, false, false);
        return sim;
    }

    // ------------------------------------------------------------------ selection

    @Test
    public void selectDeselectAndSwitchSelection() {
        Simulation sim = withFletchingKit(1, 1);
        ScriptContext ctx = sim.context();
        assertFalse(ctx.inventory().hasSelection());
        assertTrue(ctx.inventory().selected().isEmpty());
        assertEquals("nothing selected", ctx.inventory().deselect().detail());

        ActionResult s = ctx.inventory().select("Bronze axe");
        assertTrue(s.toString(), s.verified());
        assertTrue(ctx.inventory().isSelected("Bronze axe"));
        assertTrue(ctx.inventory().isSelected(SimulatedGame.AXE));
        assertEquals(0, ctx.inventory().selected().orElseThrow().slot());
        assertTrue(ctx.inventory().select("Bronze axe").verified());   // already selected: no click needed

        ActionResult other = ctx.inventory().select(SimulatedGame.KNIFE);   // by id, replaces the axe
        assertTrue(other.toString(), other.verified());
        assertTrue(ctx.inventory().isSelected("Knife"));

        ActionResult d = ctx.inventory().deselect();
        assertTrue(d.toString(), d.verified());
        assertFalse(ctx.inventory().hasSelection());
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, ctx.inventory().select("Rune scimitar").status());
    }

    @Test
    public void useItemOnItemIsVerifiedByTheGamesReaction() {
        Simulation sim = withFletchingKit(2, 2);
        ScriptContext ctx = sim.context();
        ActionResult r = ctx.inventory().useOnItem("Knife", "Logs");
        assertTrue(r.toString(), r.verified());
        assertTrue(r.detail(), r.detail().contains("interface opened"));
        assertTrue(ctx.production().isOpen());
        assertFalse(ctx.inventory().hasSelection());   // the use click consumed the selection

        ActionResult missing = ctx.inventory().useOnItem("Knife", "Oak logs");
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, missing.status());
        assertTrue(missing.reason().contains("Oak logs"));
    }

    @Test
    public void useByIdAndUseOnAnObjectWithNoEffect() {
        Simulation sim = withFletchingKit(3, 1);
        ScriptContext ctx = sim.context();
        assertTrue(ctx.inventory().useOnItem(SimulatedGame.KNIFE, SimulatedGame.LOGS).verified());
        ctx.interfaces().waitOpen(KnownInterface.MAKE_X, Duration.ofSeconds(2));

        GameObject booth = ctx.objects().name("Bank booth").nearest().orElseThrow();
        ActionResult r = ctx.inventory().useOnObject("Logs", booth);
        // Phase 3: the game reacted, but with a refusal: that is not a successful use.
        assertTrue(r.toString(), r.accepted());
        assertFalse(r.toString(), r.verified());
        assertEquals("game: Nothing interesting happens.", r.reason());
        assertFalse(ctx.inventory().hasSelection());
    }

    @Test
    public void useNotedItemOnNpcOpensItsOptions() {
        Simulation sim = nearServices(4);
        sim.game().giveItem(SimulatedGame.IRON_ORE_NOTED, "Iron ore", 10, true, true);
        ScriptContext ctx = sim.context();
        ActionResult r = ctx.inventory().useOnNpc("Iron ore", true, npc(ctx, "Phials"));
        assertTrue(r.toString(), r.verified());
        assertTrue(ctx.dialogue().waitForOptions(Duration.ofSeconds(3)).met());
        assertTrue(ctx.dialogue().hasOption("Exchange 5"));
        // Unnoted variant is a different item: nothing to use.
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, ctx.inventory().useOnNpc("Iron ore", false, npc(ctx, "Phials")).status());
    }

    @Test
    public void examineByNameAndId() {
        Simulation sim = withFletchingKit(5, 1);
        ScriptContext ctx = sim.context();
        ActionResult r = ctx.inventory().examine("Knife");
        assertTrue(r.toString(), r.verified());
        assertEquals("A dangerous looking knife.", r.detail());
        assertEquals("Logs cut from a tree.", ctx.inventory().examineText("Logs").orElseThrow());
        assertEquals("A woodcutter's axe.", ctx.inventory().examine(SimulatedGame.AXE).detail());
        assertFalse(ctx.inventory().examine("Dragon bones").attempted());
    }

    // ------------------------------------------------------------------ production

    @Test
    public void makeXOptionsQuantityButtonsAndProduction() {
        Simulation sim = withFletchingKit(6, 5);
        ScriptContext ctx = sim.context();
        ctx.inventory().useOnItem("Knife", "Logs");
        assertTrue(ctx.production().waitOpen(Duration.ofSeconds(2)).met());
        assertEquals(List.of("Arrow shafts", "Shortbow (u)"), ctx.production().options().stream().map(Production.Option::label).toList());

        var produced = ctx.conditions().itemProduced("Arrow shaft", 45);
        int xp = ctx.stats().xp(Skill.FLETCHING);
        ActionResult r = ctx.production().make("Arrow shafts", 3);   // "1/5/10/X/All" buttons: 3 goes through X
        assertTrue(r.toString(), r.verified());
        assertTrue(ctx.waitFor(produced, Duration.ofSeconds(20)).met());
        assertTrue(ctx.waitFor(ctx.conditions().idleFor(2), Duration.ofSeconds(5)).met());
        assertEquals(45, ctx.inventory().count("Arrow shaft"));
        assertEquals(2, ctx.inventory().count("Logs"));
        assertEquals(15, ctx.stats().xp(Skill.FLETCHING) - xp);
    }

    @Test
    public void makeAndWaitAllStopsWhenMaterialsRunOut() {
        Simulation sim = withFletchingKit(7, 3);
        ScriptContext ctx = sim.context();
        ctx.inventory().useOnItem("Knife", "Logs");
        ctx.production().waitOpen(Duration.ofSeconds(2));
        ActionResult r = ctx.production().makeAndWait("Arrow shafts", Production.ALL, "Arrow shaft", Duration.ofSeconds(30));
        assertTrue(r.toString(), r.verified());
        assertEquals("COMPLETED: 45 produced (3 of all actions, 15 per action)", r.detail());
        assertEquals(0, ctx.inventory().count("Logs"));
        assertTrue(ctx.chat().lastGame().orElseThrow().contains("run out of logs"));
    }

    @Test
    public void missingProductAndClosedInterfaceAreNotAttempted() {
        Simulation sim = withFletchingKit(8, 1);
        ScriptContext ctx = sim.context();
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, ctx.production().make("Arrow shafts", 1).status());
        ctx.inventory().useOnItem("Knife", "Logs");
        ctx.production().waitOpen(Duration.ofSeconds(2));
        ActionResult r = ctx.production().make("Longbow (u)", 1);
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, r.status());
        assertTrue(r.reason(), r.reason().contains("Shortbow (u)"));
    }

    @Test
    public void tanningUsesTheOptionsOwnQuantityActions() {
        Simulation sim = Simulation.create(9);
        sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 5, false, false);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 20, false, true);
        sim.game().openTanning();
        ScriptContext ctx = sim.context();
        assertTrue(ctx.production().isOpen());
        assertEquals(List.of("Soft leather", "Hard leather"), ctx.production().options().stream().map(Production.Option::label).toList());

        ActionResult r = ctx.production().make("Hard leather", 2);   // no "Tan 2": uses "Tan X" + amount
        assertTrue(r.toString(), r.verified());
        assertTrue(ctx.waitFor(ctx.conditions().inventoryCount("Hard leather", n -> n == 2, "== 2"), Duration.ofSeconds(3)).met());
        assertEquals(3, ctx.inventory().count("Cowhide"));
        assertEquals(14, ctx.inventory().count("Coins"));

        sim.game().openTanning();
        ActionResult five = ctx.production().make(KnownInterface.TANNING, "Soft leather", 5);   // "Tan 5", only 3 hides left
        assertTrue(five.toString(), five.verified());
        assertTrue(ctx.waitFor(ctx.conditions().itemGone("Cowhide"), Duration.ofSeconds(3)).met());
        assertEquals(3, ctx.inventory().count("Leather"));
    }
}
