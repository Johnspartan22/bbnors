package org.bbnors.examples;

import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;
import org.bbnors.api.web.Place;
import org.bbnors.api.web.Places;
import org.bbnors.examples.Miner.Mode;

/**
 * Rimmington mine, one script per rock. Pick the one you want in the bbnors panel:
 * <ul>
 *   <li>"Rimmington miner: copper / tin / iron / gold / clay": a full inventory goes into the
 *       Port Sarim deposit box on the docks (the closest place to store ore), then back.</li>
 *   <li>"Rimmington power miner: copper / tin / iron": a full inventory is dropped on the spot.</li>
 * </ul>
 * Both kinds fetch a new pickaxe from Draynor bank (the nearest real bank on the walking web)
 * if yours is missing or can't be used; a deposit box can't withdraw.
 *
 * <p><b>Banking instead:</b> change {@code Mode.DEPOSIT_BOX, DEPOSIT_BOX} below to
 * {@code Mode.BANK, Places.DRAYNOR_BANK}.
 *
 * <p><b>Another rock or mine:</b> copy one of the classes below, change the id, the name and the
 * rock (and the place), and add its name to
 * {@code META-INF/services/org.bbnors.api.script.Script}. For example coal at the Barbarian
 * Village mine would be
 * {@code super(Mode.BANK, Place.spot("Barbarian Village mine", x, y, 0), Places.EDGEVILLE_BANK, "Coal rocks")},
 * with the mine's tile from the "Web recorder" script.
 */
public final class RimmingtonMiner {

    private RimmingtonMiner() { }

    public static final Place MINE = Places.RIMMINGTON_MINE;
    public static final Place DEPOSIT_BOX = Places.PORT_SARIM_DEPOSIT_BOX;
    /** Where a replacement pickaxe comes from. */
    public static final Place PICKAXE_BANK = Places.DRAYNOR_BANK;

    private static final String START = "Rimmington mine (or anywhere on the walking web)";
    private static final String NEEDS_PICKAXE = "A pickaxe (inventory or worn), or one in the bank";

    // ---------------------------------------------------------------- deposit box at Port Sarim

    @ScriptManifest(id = "rimmington-copper", name = "Rimmington miner: copper", version = "1.1", author = "notkashez",
            category = Category.SKILLING, description = "Mines copper ore at Rimmington; stores it in the Port Sarim deposit box.",
            requirements = {NEEDS_PICKAXE}, startLocation = START, tags = {"mining", "copper", "deposit box", "f2p"})
    public static final class Copper extends Miner {
        public Copper() { super(Mode.DEPOSIT_BOX, MINE, DEPOSIT_BOX, "Copper rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    @ScriptManifest(id = "rimmington-tin", name = "Rimmington miner: tin", version = "1.1", author = "notkashez",
            category = Category.SKILLING, description = "Mines tin ore at Rimmington; stores it in the Port Sarim deposit box.",
            requirements = {NEEDS_PICKAXE}, startLocation = START, tags = {"mining", "tin", "deposit box", "f2p"})
    public static final class Tin extends Miner {
        public Tin() { super(Mode.DEPOSIT_BOX, MINE, DEPOSIT_BOX, "Tin rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    @ScriptManifest(id = "rimmington-iron", name = "Rimmington miner: iron", version = "1.1", author = "notkashez",
            category = Category.SKILLING, description = "Mines iron ore at Rimmington; stores it in the Port Sarim deposit box.",
            requirements = {NEEDS_PICKAXE, "Mining 15"}, startLocation = START, tags = {"mining", "iron", "deposit box", "f2p"})
    public static final class Iron extends Miner {
        public Iron() { super(Mode.DEPOSIT_BOX, MINE, DEPOSIT_BOX, "Iron rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    @ScriptManifest(id = "rimmington-gold", name = "Rimmington miner: gold", version = "1.1", author = "notkashez",
            category = Category.SKILLING, description = "Mines gold ore at Rimmington; stores it in the Port Sarim deposit box.",
            requirements = {NEEDS_PICKAXE, "Mining 40"}, startLocation = START, tags = {"mining", "gold", "deposit box", "f2p"})
    public static final class Gold extends Miner {
        public Gold() { super(Mode.DEPOSIT_BOX, MINE, DEPOSIT_BOX, "Gold rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    @ScriptManifest(id = "rimmington-clay", name = "Rimmington miner: clay", version = "1.1", author = "notkashez",
            category = Category.SKILLING, description = "Mines clay at Rimmington; stores it in the Port Sarim deposit box.",
            requirements = {NEEDS_PICKAXE}, startLocation = START, tags = {"mining", "clay", "deposit box", "f2p"})
    public static final class Clay extends Miner {
        public Clay() { super(Mode.DEPOSIT_BOX, MINE, DEPOSIT_BOX, "Clay rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    // ---------------------------------------------------------------- power mining (drop)

    @ScriptManifest(id = "rimmington-power-copper", name = "Rimmington power miner: copper", version = "1.0", author = "notkashez",
            category = Category.SKILLING, description = "Power-mines copper at Rimmington: fills the inventory, drops the ore, repeats.",
            requirements = {NEEDS_PICKAXE}, startLocation = START, tags = {"mining", "copper", "power", "f2p"})
    public static final class PowerCopper extends Miner {
        public PowerCopper() { super(Mode.DROP, MINE, null, "Copper rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    @ScriptManifest(id = "rimmington-power-tin", name = "Rimmington power miner: tin", version = "1.0", author = "notkashez",
            category = Category.SKILLING, description = "Power-mines tin at Rimmington: fills the inventory, drops the ore, repeats.",
            requirements = {NEEDS_PICKAXE}, startLocation = START, tags = {"mining", "tin", "power", "f2p"})
    public static final class PowerTin extends Miner {
        public PowerTin() { super(Mode.DROP, MINE, null, "Tin rocks"); pickaxeBank(PICKAXE_BANK); }
    }

    @ScriptManifest(id = "rimmington-power-iron", name = "Rimmington power miner: iron", version = "1.0", author = "notkashez",
            category = Category.SKILLING, description = "Power-mines iron at Rimmington: fills the inventory, drops the ore, repeats.",
            requirements = {NEEDS_PICKAXE, "Mining 15"}, startLocation = START, tags = {"mining", "iron", "power", "f2p"})
    public static final class PowerIron extends Miner {
        public PowerIron() { super(Mode.DROP, MINE, null, "Iron rocks"); pickaxeBank(PICKAXE_BANK); }
    }
}
