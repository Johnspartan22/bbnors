package org.bbnors.api;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.game.Dialogue;
import org.bbnors.api.game.WaitResult;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Tile;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Generic interface discovery and state-aware dialogue (2026-12-02). Simulated only. */
public class InterfacesAndDialogueTest {

    static Simulation nearServices(long seed) {
        Simulation sim = Simulation.create(seed);
        sim.game().setPlayerTile(new Tile(SimulatedGame.BASE_X + 35, SimulatedGame.BASE_Y + 8));
        return sim;
    }

    static Npc npc(ScriptContext ctx, String name) {
        return ctx.npcs().name(name).nearest().orElseThrow();
    }

    // ------------------------------------------------------------------ discovery

    @Test
    public void alwaysOpenInterfacesAndTheInventoryTree() {
        ScriptContext ctx = Simulation.create(1).context();
        assertTrue(ctx.interfaces().isOpen(KnownInterface.CHATBOX));
        assertTrue(ctx.interfaces().isOpen(KnownInterface.INVENTORY));
        assertFalse(ctx.interfaces().isOpen(KnownInterface.TANNING));

        InterfaceTree inv = ctx.interfaces().tree(KnownInterface.INVENTORY).orElseThrow();
        List<WidgetNode> slots = ctx.interfaces().query(KnownInterface.INVENTORY).where(WidgetNode::dynamic).list();
        assertEquals(28, slots.size());
        WidgetNode axe = ctx.interfaces().query(KnownInterface.INVENTORY).itemId(SimulatedGame.AXE).first().orElseThrow();
        assertEquals(0, axe.index());
        assertEquals("Bronze axe", inv.label(axe));
        assertEquals(inv.roots().get(0).id(), axe.parentId());
    }

    @Test
    public void unknownInterfaceCanBeInspectedAndQueriedGenerically() {
        Simulation sim = Simulation.create(2);
        ScriptContext ctx = sim.context();
        sim.game().openTanning();

        assertTrue(ctx.interfaces().isOpen(KnownInterface.TANNING));
        int group = ctx.interfaces().group(KnownInterface.TANNING);
        InterfaceTree t = ctx.interfaces().tree(group).orElseThrow();
        assertTrue(t.dump().contains("Hard leather"));

        // The button has no text of its own: its label is the text drawn inside it.
        WidgetNode hard = ctx.interfaces().query(group).label("Hard leather").clickable().first().orElseThrow();
        assertTrue(hard.hasAction("Tan 5"));
        assertEquals(List.of("Tan 1", "Tan 5", "Tan X", "Tan All"), hard.actions());
        assertTrue(hard.visible());
        assertEquals(group, hard.group());
        assertEquals("3 coins", ctx.interfaces().query(group).textContains("3 coin").first().orElseThrow().plainText());
        assertEquals(2, ctx.interfaces().query(group).actionContains("Tan").count());
        assertTrue(ctx.interfaces().queryOpen().label("Soft leather").exists());
    }

    @Test
    public void clickingAComponentIsVerifiedOnlyByWhatItCauses() {
        Simulation sim = Simulation.create(3);
        ScriptContext ctx = sim.context();
        sim.game().openTanning();
        int group = ctx.interfaces().group(KnownInterface.TANNING);
        WidgetNode close = ctx.interfaces().query(group).action("Close").first().orElseThrow();

        ActionResult r = ctx.interfaces().clickAndWait(close, "Close", ctx.conditions().interfaceClosed(group), Duration.ofSeconds(2));
        assertTrue(r.toString(), r.verified());
        assertFalse(ctx.interfaces().isOpen(group));

        ActionResult missing = ctx.interfaces().click(group, "Hard leather", "Tan 1");
        assertFalse(missing.attempted());
        assertTrue(missing.reason(), missing.reason().contains("not open"));
    }

    @Test
    public void missingLabelListsWhatIsThere() {
        Simulation sim = Simulation.create(4);
        ScriptContext ctx = sim.context();
        sim.game().openTanning();
        ActionResult r = ctx.interfaces().click(ctx.interfaces().group(KnownInterface.TANNING), "Dragon leather", "Tan 1");
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, r.status());
        assertTrue(r.reason(), r.reason().contains("Soft leather") && r.reason().contains("Hard leather"));
    }

    @Test
    public void waitOpenAndNewInterfaceDetection() {
        Simulation sim = nearServices(5);
        ScriptContext ctx = sim.context();
        java.util.Set<Integer> before = ctx.interfaces().open();
        assertTrue(ctx.interact(npc(ctx, "Shop keeper"), "Trade"));
        int g = ctx.interfaces().waitForNewInterface(before, Duration.ofSeconds(8));
        assertEquals(ctx.interfaces().group(KnownInterface.SHOP), g);
        WidgetNode pickaxe = ctx.interfaces().query(KnownInterface.SHOP).itemId(SimulatedGame.BRONZE_PICKAXE).first().orElseThrow();
        assertEquals(0, pickaxe.index());
        assertEquals(5, pickaxe.itemQuantity());
        assertTrue(pickaxe.hasAction("Buy 5"));
        assertTrue(ctx.interfaces().waitOpen(KnownInterface.SHOP, Duration.ofMillis(100)).met());
    }

    // ------------------------------------------------------------------ dialogue

    @Test
    public void dialogueTransitionsSpeakerTextOptionsAndCompletion() {
        Simulation sim = nearServices(6);
        ScriptContext ctx = sim.context();
        Dialogue d = ctx.dialogue();
        assertEquals(Dialogue.Type.NONE, d.type());
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, d.continueDialogue().status());

        assertTrue(ctx.interact(npc(ctx, "Tanner"), "Talk-to"));
        assertTrue(d.waitForOpen(Duration.ofSeconds(8)).met());
        assertEquals(Dialogue.Type.NPC, d.type());
        assertEquals("Tanner", d.speaker());
        assertTrue(d.text().startsWith("Greetings friend"));
        assertTrue(d.canContinue());

        ActionResult c = d.continueDialogue();
        assertTrue(c.toString(), c.verified());
        assertEquals(Dialogue.Type.OPTIONS, d.type());
        assertEquals(List.of("Can I buy some leather then?", "Leather is rather weak stuff."), d.options());
        assertEquals("Select an Option", d.state().title());
        assertTrue(d.hasOption("weak stuff"));

        ActionResult s = d.select("Leather is rather weak stuff.");
        assertTrue(s.toString(), s.verified());
        assertEquals(Dialogue.Type.PLAYER, d.type());
        assertEquals("Leather is rather weak stuff.", d.text());

        ActionResult done = d.continueUntilClosed(Duration.ofSeconds(10));
        assertTrue(done.toString(), done.verified());
        assertTrue(done.detail(), done.detail().contains("closed after 2 steps"));
        assertFalse(d.isOpen());
    }

    @Test
    public void interfaceOpenedDuringDialogueIsReported() {
        Simulation sim = nearServices(7);
        ScriptContext ctx = sim.context();
        Dialogue d = ctx.dialogue();
        assertTrue(ctx.interact(npc(ctx, "Tanner"), "Talk-to"));
        assertTrue(d.waitForOpen(Duration.ofSeconds(8)).met());

        assertTrue(d.continueUntilOptions(Duration.ofSeconds(10)).verified());
        assertTrue(d.select(1).verified());   // "Can I buy some leather then?"
        ActionResult r = d.continueUntilClosed(Duration.ofSeconds(10));
        assertTrue(r.toString(), r.verified());
        int tanning = ctx.interfaces().group(KnownInterface.TANNING);
        assertTrue(r.detail(), r.detail().contains("interface [" + tanning + "] opened"));
        assertTrue(ctx.interfaces().isOpen(KnownInterface.TANNING));
    }

    @Test
    public void selectingMissingOrOutOfRangeOptionsDoesNothing() {
        Simulation sim = nearServices(8);
        ScriptContext ctx = sim.context();
        Dialogue d = ctx.dialogue();
        assertTrue(ctx.interact(npc(ctx, "Tanner"), "Talk-to"));
        d.waitForOpen(Duration.ofSeconds(8));
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, d.select("anything").status());   // not at options yet
        d.continueUntilOptions(Duration.ofSeconds(10));

        ActionResult missing = d.select("Sell me a dragon");
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, missing.status());
        assertTrue(missing.reason(), missing.reason().contains("Can I buy some leather then?"));
        assertEquals(ActionResult.Status.NOT_ATTEMPTED, d.select(3).status());
        assertEquals(Dialogue.Type.OPTIONS, d.type());   // still waiting for a choice
    }

    @Test
    public void dialogueAdvanceConditionAndWaits() {
        Simulation sim = Simulation.create(9);
        ScriptContext ctx = sim.context();
        sim.game().showNpcDialogue("Hans", "Hello there.");
        assertTrue(ctx.dialogue().isOpen());
        var advanced = ctx.conditions().dialogueAdvanced();
        assertFalse(advanced.getAsBoolean());
        WaitResult early = ctx.waitFor(advanced, Duration.ofMillis(1500));
        assertFalse(early.met());
        assertTrue(early.reason(), early.reason().startsWith("timed out after 1500 ms waiting for: dialogue advances"));

        assertTrue(ctx.dialogue().continueDialogue().verified());
        assertTrue(advanced.getAsBoolean());   // closed counts as advanced
        assertFalse(ctx.dialogue().isOpen());
        assertTrue(ctx.dialogue().waitForClose(Duration.ofMillis(10)).met());
    }

    @Test
    public void keyboardOptionFallbackAndOptionalHelpers() {
        Simulation sim = nearServices(10);
        ScriptContext ctx = sim.context();
        assertTrue(ctx.interact(npc(ctx, "Shop keeper"), "Talk-to"));
        ctx.dialogue().waitForOpen(Duration.ofSeconds(8));
        assertTrue(ctx.dialogue().continueUntilOptions(Duration.ofSeconds(5)).verified());
        ActionResult r = ctx.dialogue().select("What are you selling");
        assertTrue(r.toString(), r.verified());
        assertTrue(ctx.interfaces().waitOpen(KnownInterface.SHOP, Duration.ofSeconds(3)).met());
        Optional<WidgetNode> knife = ctx.interfaces().query(KnownInterface.SHOP).name("Knife").first();
        assertTrue(knife.isPresent());
    }
}
