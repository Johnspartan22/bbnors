package org.bbnors.api.game;

import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.bbnors.api.web.Place;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link DepositBox} against the simulator's deposit box: a "Bank deposit box" object with a
 * Deposit option that opens group {@link SimulatedGame#GROUP_DEPOSIT_BOX}, whose inventory items
 * carry Deposit-1/5/10/All ops (answered by the server on the next tick) and a "Deposit inventory"
 * button, as in OSRS.
 */
public class DepositBoxTest {

    private static final Tile BOX = new Tile(SimulatedGame.BASE_X + 12, SimulatedGame.BASE_Y + 4);

    private static Simulation sim(long seed) {
        Simulation sim = Simulation.create(seed);
        SimulatedGame g = sim.game();
        g.addDepositBox(BOX);
        g.clearInventory();
        g.giveItem(SimulatedGame.BRONZE_PICKAXE, "Bronze pickaxe", 1, false, false);
        for (int i = 0; i < 12; i++) g.giveItem(436, "Copper ore", 1, false, false);
        for (int i = 0; i < 3; i++) g.giveItem(438, "Tin ore", 1, false, false);
        return sim;
    }

    private static int bank(Simulation sim, String name) {
        return sim.game().bank().stream().filter(i -> i.name().equals(name)).mapToInt(Item::quantity).sum();
    }

    @Test
    public void opensTheNearestBoxAndClosesIt() {
        Simulation sim = sim(1);
        ScriptContext c = sim.context();
        assertTrue(c.depositBox().nearestEntity().isPresent());
        assertFalse(c.depositBox().isOpen());
        assertTrue(c.depositBox().open());
        assertTrue(c.depositBox().isOpen());
        assertTrue(c.interfaces().isOpen(KnownInterface.DEPOSIT_BOX));
        assertFalse("not the bank", c.bank().isOpen());
        assertTrue(c.depositBox().close());
        assertFalse(c.depositBox().isOpen());
    }

    @Test
    public void depositsAnAmountThenAllOfAnItem() {
        Simulation sim = sim(2);
        ScriptContext c = sim.context();
        assertTrue(c.depositBox().open());
        assertTrue(c.depositBox().deposit("Copper ore", 5));
        assertEquals(7, c.inventory().count("Copper ore"));
        assertEquals(5, bank(sim, "Copper ore"));
        assertTrue(c.depositBox().depositAll("Copper ore"));
        assertEquals(0, c.inventory().count("Copper ore"));
        assertEquals(12, bank(sim, "Copper ore"));
        assertEquals("tin untouched", 3, c.inventory().count("Tin ore"));
        assertFalse("an amount the box has no option for", c.depositBox().deposit("Tin ore", 2));
    }

    @Test
    public void depositAllExceptKeepsThePickaxe() {
        Simulation sim = sim(3);
        ScriptContext c = sim.context();
        assertTrue(c.depositBox().open());
        assertTrue(c.depositBox().depositAllExcept("Bronze pickaxe"));
        assertEquals(1, c.inventory().items().size());
        assertTrue(c.inventory().contains("Bronze pickaxe"));
        assertEquals(12, bank(sim, "Copper ore"));
        assertEquals(3, bank(sim, "Tin ore"));
    }

    @Test
    public void depositInventoryEmptiesIt() {
        Simulation sim = sim(4);
        ScriptContext c = sim.context();
        assertTrue(c.depositBox().open());
        assertTrue(c.depositBox().depositInventory());
        assertTrue(c.inventory().items().isEmpty());
        assertEquals(1, bank(sim, "Bronze pickaxe"));
    }

    @Test
    public void nothingHappensWhileItIsClosed() {
        Simulation sim = sim(5);
        ScriptContext c = sim.context();
        assertFalse(c.depositBox().depositAll("Copper ore"));
        assertFalse(c.depositBox().depositInventory());
        assertEquals(12, c.inventory().count("Copper ore"));
    }

    @Test
    public void openAtAPlaceWalksThereFirst() {
        Simulation sim = sim(6);
        sim.game().setPlayerTile(new Tile(SimulatedGame.BASE_X + 30, SimulatedGame.BASE_Y + 6));
        ScriptContext c = sim.context();
        assertTrue(c.depositBox().open(Place.spot("Sim deposit box", BOX.x(), BOX.y() + 1, 0)));
        assertTrue(c.depositBox().isOpen());
        assertTrue(c.player().tile().distance(BOX) < 3);
    }
}
