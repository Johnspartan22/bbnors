package org.bbnors.api;

import org.bbnors.api.game.InventorySnapshot;
import org.bbnors.api.game.NpcService;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.time.Duration;
import java.util.List;

import static org.bbnors.api.InterfacesAndDialogueTest.nearServices;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** NPC service flows with before/after inventory verification (2026-12-02). Simulated only. */
public class NpcServiceTest {

    private static Simulation exchanger(long seed, int coins, int notes) {
        Simulation sim = nearServices(seed);
        sim.game().clearInventory();
        if (coins > 0) sim.game().giveItem(SimulatedGame.COINS, "Coins", coins, false, true);
        sim.game().giveItem(SimulatedGame.IRON_ORE_NOTED, "Iron ore", notes, true, true);
        return sim;
    }

    // ------------------------------------------------------------------ snapshots (pure)

    @Test
    public void snapshotDiffSeparatesNotedAndUnnoted() {
        InventorySnapshot before = InventorySnapshot.of(List.of(
                new Item(995, "Coins", 100, 0, List.of(), false, true),
                new Item(441, "Iron ore", 20, 1, List.of(), true, true)), 28);
        InventorySnapshot after = InventorySnapshot.of(List.of(
                new Item(995, "Coins", 75, 0, List.of(), false, true),
                new Item(441, "Iron ore", 15, 1, List.of(), true, true),
                new Item(440, "Iron ore", 1, 2, List.of()), new Item(440, "Iron ore", 1, 3, List.of()),
                new Item(440, "Iron ore", 1, 4, List.of()), new Item(440, "Iron ore", 1, 5, List.of()),
                new Item(440, "Iron ore", 1, 6, List.of())), 28);
        InventorySnapshot.InventoryDelta d = after.diff(before);
        assertEquals(-25, d.change("Coins"));
        assertEquals(5, d.change("Iron ore", false));
        assertEquals(-5, d.change("Iron ore", true));
        assertEquals(0, d.change("Iron ore"));             // net zero across notedness
        assertEquals(5, d.change(440));
        assertEquals(26, d.freeSlotsBefore());
        assertEquals(21, d.freeSlotsAfter());
        assertEquals(3, d.changes().size());
        assertTrue(after.diff(after).isEmpty());
    }

    // ------------------------------------------------------------------ note exchange

    @Test
    public void noteExchangeSucceedsOnlyWhenTheChangeIsSeen() {
        Simulation sim = exchanger(1, 100, 20);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Unnote 5 iron ore")
                .requireFreeSlots(5)
                .requireItem("Coins", 25)
                .useItemOn("Iron ore", true, "Phials")
                .selectOption("Exchange 5")
                .expectGain("Iron ore", false, 5)
                .expectLoss("Iron ore", true, 5)
                .expectLoss("Coins", 25)
                .run(Duration.ofSeconds(10));
        assertTrue(r.toString() + " " + r.steps(), r.success());
        assertEquals(5, r.delta().change("Iron ore", false));
        assertEquals(-25, r.delta().change("Coins"));
        assertEquals(2, r.steps().size());
        assertTrue(r.messages().stream().anyMatch(m -> m.contains("exchanges 5 banknotes")));
        assertEquals(5, ctx.inventory().countUnnoted("Iron ore"));
    }

    @Test
    public void exchangeXTypesTheAmount() {
        Simulation sim = exchanger(2, 100, 20);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Unnote 3")
                .useItemOn("Iron ore", true, "Phials")
                .selectOption("Exchange X")
                .enterAmount(3)
                .expectGain("Iron ore", false, 3)
                .run(Duration.ofSeconds(10));
        assertTrue(r.toString() + " " + r.steps(), r.success());
        assertEquals(3, ctx.inventory().countUnnoted("Iron ore"));
        assertEquals(85, ctx.inventory().count("Coins"));
    }

    @Test
    public void insufficientCurrencyFailsWithTheGamesReason() {
        Simulation sim = exchanger(3, 2, 20);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Unnote")
                .useItemOn("Iron ore", true, "Phials")
                .selectOption("Exchange 5")
                .expectGain("Iron ore", false, 5)
                .run(Duration.ofSeconds(10));
        assertFalse(r.success());
        assertTrue(r.reason(), r.reason().startsWith("game:") && r.reason().contains("enough coins"));
        assertTrue(r.delta().isEmpty());
    }

    @Test
    public void insufficientSpaceIsCaughtBeforeClickingOrReportedByTheGame() {
        Simulation sim = exchanger(4, 100, 20);
        for (int i = 0; i < 26; i++) sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 1, false, false);
        ScriptContext ctx = sim.context();
        assertEquals(0, ctx.inventory().emptySlots());

        NpcService.Result pre = ctx.services().flow("Unnote").requireFreeSlots(1)
                .useItemOn("Iron ore", true, "Phials").selectOption("Exchange 5").run(Duration.ofSeconds(5));
        assertFalse(pre.success());
        assertTrue(pre.reason(), pre.reason().contains("needs 1 free inventory slots"));
        assertTrue(pre.steps().isEmpty());   // nothing was clicked

        NpcService.Result game = ctx.services().flow("Unnote anyway")
                .useItemOn("Iron ore", true, "Phials").selectOption("Exchange 5")
                .expectGain("Iron ore", false, 1).run(Duration.ofSeconds(10));
        assertFalse(game.success());
        assertTrue(game.reason(), game.reason().contains("inventory space"));
    }

    @Test
    public void unavailableOptionStopsTheFlowWithTheChoices() {
        Simulation sim = exchanger(5, 100, 20);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Bad option")
                .useItemOn("Iron ore", true, "Phials")
                .selectOption("Exchange 1000 for free")
                .expectAnyChange()
                .run(Duration.ofSeconds(5));
        assertFalse(r.success());
        assertTrue(r.reason(), r.reason().contains("Exchange 5: 25 coins"));
    }

    // ------------------------------------------------------------------ shop and dialogue-driven service

    @Test
    public void shopPurchaseThroughTheGenericInterfaceStep() {
        Simulation sim = nearServices(6);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 10, false, true);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Buy a pickaxe")
                .interact("Shop keeper", "Trade")
                .waitForInterface(KnownInterface.SHOP)
                .clickInterface(KnownInterface.SHOP, "Bronze pickaxe", "Buy 1")
                .expectGain("Bronze pickaxe", 1)
                .expectLoss("Coins", 1)
                .run(Duration.ofSeconds(10));
        assertTrue(r.toString() + " " + r.steps(), r.success());
        assertEquals(4, ctx.interfaces().query(KnownInterface.SHOP).itemId(SimulatedGame.BRONZE_PICKAXE).first().orElseThrow().itemQuantity());
    }

    @Test
    public void tanningThroughDialogueThenProduction() {
        Simulation sim = nearServices(7);
        sim.game().giveItem(SimulatedGame.COWHIDE, "Cowhide", 4, false, false);
        sim.game().giveItem(SimulatedGame.COINS, "Coins", 30, false, true);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Tan hard leather")
                .interact("Tanner", "Talk-to")
                .selectOption("Can I buy some leather then?")
                .continueDialogue()
                .produce("Hard leather", Integer.MAX_VALUE)
                .expectGain("Hard leather", 4)
                .expectLoss("Cowhide", 4)
                .expectLoss("Coins", 12)
                .run(Duration.ofSeconds(15));
        assertTrue(r.toString() + " " + r.steps(), r.success());
        assertEquals(4, r.steps().size());   // interact, select, continue, produce
        assertTrue(r.steps().get(2).result().detail(), r.steps().get(2).result().detail().contains("opened"));
    }

    @Test
    public void noExpectationMeansAnyChangeAndTimeoutExplainsWhatWasMissing() {
        Simulation sim = nearServices(8);
        ScriptContext ctx = sim.context();
        NpcService.Result r = ctx.services().flow("Chat only")
                .interact("Phials", "Talk-to")
                .continueDialogue()
                .run(Duration.ofSeconds(2));
        assertFalse(r.success());
        assertTrue(r.reason(), r.reason().contains("expected [inventory changes] but saw no change"));
    }
}
