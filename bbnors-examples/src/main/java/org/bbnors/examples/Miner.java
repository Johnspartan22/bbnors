package org.bbnors.examples;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Skill;
import org.bbnors.api.model.Tile;
import org.bbnors.api.query.EntityQuery;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.TaskScript;
import org.bbnors.api.web.Place;
import org.bbnors.engine.timing.TimingProfiles;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Mines one kind of rock (or several) at one mine. What happens to a full inventory is the
 * {@link Mode}: bank it, put it in a deposit box, or drop it (power mining). Reusable: pick the
 * mode, rocks, mine and bank in the constructor. {@link RimmingtonMiner} has ready-made versions.
 *
 * <pre>
 *   new Miner(Mode.BANK,        Places.RIMMINGTON_MINE, Places.DRAYNOR_BANK,           "Copper rocks")
 *   new Miner(Mode.DEPOSIT_BOX, Places.RIMMINGTON_MINE, Places.PORT_SARIM_DEPOSIT_BOX, "Iron rocks")
 *   new Miner(Mode.DROP,        Places.RIMMINGTON_MINE, null,                          "Iron rocks")
 *   new Miner(Mode.DROP,        null, null, "Tin rocks", "Copper rocks")   // where you start
 * </pre>
 *
 * <p>Tasks, highest priority first:
 * <ol>
 *   <li><b>get pickaxe</b>: no usable pickaxe (none, broken, too high a level for you, or the game
 *       said "You need a pickaxe..."): go to a real bank, withdraw the best pickaxe you have the
 *       Mining level for, wield it if your Attack level allows (otherwise keep it in the
 *       inventory), and deposit the old one. Stops if the bank has none.</li>
 *   <li><b>unload</b>: inventory full: bank it / deposit-box it (everything but pickaxes), or drop
 *       it (everything but pickaxes and uncut gems; gems too if they fill the inventory).</li>
 *   <li><b>go to mine</b>: none of our rocks around and we're away from the mine: walk there.</li>
 *   <li><b>mine</b>: nearest rock by <i>walking</i> distance; wait until the ore arrives, the rock
 *       is gone (someone else got it) or we stop. A rock the game says it can't reach, or two
 *       clicks that never start mining, is skipped for a few minutes ({@link Reach}).</li>
 * </ol>
 *
 * <p>Rock names are the in-game object names: "Copper rocks", "Tin rocks", "Iron rocks",
 * "Gold rocks", "Clay rocks", "Coal rocks", "Silver rocks", "Mithril rocks"... A mined-out rock is
 * called "Rocks" until it respawns, so it is never picked.
 *
 * <p><b>Broken pickaxes:</b> pickaxes no longer break in OSRS (the exploding-rock random event is
 * gone), so in practice this check fires when you have no pickaxe, only one you lack the level
 * for, or an inactive crystal one. Items named "Broken pickaxe ..." are still treated as unusable.
 */
public class Miner extends TaskScript {

    /** What to do with a full inventory. */
    public enum Mode {
        /** Walk to a bank, deposit everything except pickaxes, walk back. */
        BANK,
        /** Same, at a bank deposit box (closer at Rimmington: Port Sarim docks). */
        DEPOSIT_BOX,
        /** Power mining: drop the ore where you stand and keep going. */
        DROP
    }

    /** A pickaxe and the levels it needs: Mining to use it, Attack to wield it. */
    public record Pickaxe(String name, int mining, int attack) { }

    /** Best first. */
    public static final List<Pickaxe> PICKAXE_TABLE = List.of(
            new Pickaxe("Crystal pickaxe", 71, 70),
            new Pickaxe("3rd age pickaxe", 61, 65),
            new Pickaxe("Infernal pickaxe", 61, 60),
            new Pickaxe("Infernal pickaxe (uncharged)", 61, 60),
            new Pickaxe("Dragon pickaxe", 61, 60),
            new Pickaxe("Gilded pickaxe", 41, 40),
            new Pickaxe("Rune pickaxe", 41, 40),
            new Pickaxe("Adamant pickaxe", 31, 30),
            new Pickaxe("Mithril pickaxe", 21, 20),
            new Pickaxe("Black pickaxe", 11, 10),
            new Pickaxe("Steel pickaxe", 6, 5),
            new Pickaxe("Iron pickaxe", 1, 1),
            new Pickaxe("Bronze pickaxe", 1, 1));

    /** Names of every working pickaxe: never deposited or dropped. */
    public static final String[] PICKAXES = PICKAXE_TABLE.stream().map(Pickaxe::name).toArray(String[]::new);

    /** Kept when power mining unless they fill the inventory. */
    public static final String[] GEMS = {"Uncut sapphire", "Uncut emerald", "Uncut ruby", "Uncut diamond"};

    /** Rocks further than this from the mine's centre are ignored (another mine, a lone rock on the road). */
    private static final int MINE_RADIUS = 20;

    private final Mode mode;
    private final String[] rocks;
    private final Place mine;
    private final Place storage;
    private Place pickaxeBank;
    private final Reach reach = new Reach(Duration.ofMinutes(3), Duration.ofMinutes(1));

    /** Pickaxe names the game refused ("You need a pickaxe..."): not usable for this account. */
    private final Set<String> refused = new HashSet<>();
    private boolean needPickaxe;
    private Tile home;
    private int loads;
    private int ores;

    /** Banking miner (same as {@code new Miner(Mode.BANK, mine, bank, rocks)}). */
    public Miner(Place mine, Place bank, String... rocks) {
        this(Mode.BANK, mine, bank, rocks);
    }

    /**
     * @param mode    what to do with a full inventory
     * @param mine    where the rocks are; {@code null} = wherever the script is started
     * @param storage the bank ({@link Mode#BANK}) or deposit box ({@link Mode#DEPOSIT_BOX}) to use;
     *                {@code null} = the nearest one. Ignored for {@link Mode#DROP}.
     * @param rocks   object names of the rocks to mine, e.g. "Copper rocks"
     */
    public Miner(Mode mode, Place mine, Place storage, String... rocks) {
        if (rocks.length == 0) throw new IllegalArgumentException("name at least one rock, e.g. \"Copper rocks\"");
        this.mode = mode;
        this.rocks = rocks.clone();
        this.mine = mine;
        this.storage = storage;
        this.pickaxeBank = mode == Mode.BANK ? storage : null;
        add(new GetPickaxe(), new Unload(), new GoToMine(), new Mine());
    }

    /** Bank to fetch a new pickaxe from ({@code null} = nearest bank). Default: the banking bank, else nearest. */
    public Miner pickaxeBank(Place bank) {
        this.pickaxeBank = bank;
        return this;
    }

    @Override
    public void onStart(ScriptContext ctx) {
        home = mine != null ? mine.tile() : (ctx.player() != null ? ctx.player().tile() : null);
        String where = switch (mode) {
            case BANK -> "banking at " + (storage != null ? storage.name() : "the nearest bank");
            case DEPOSIT_BOX -> "using the deposit box " + (storage != null ? "at " + storage.name() : "nearest");
            case DROP -> "dropping the ore (power mining)";
        };
        ctx.log().info("Mining " + String.join(" / ", rocks) + " at " + (mine != null ? mine.name() : "start tile " + home)
                + ", " + where);
    }

    @Override
    public void onStop(ScriptContext ctx) {
        ctx.log().info("Miner stopped: " + ores + " ores mined, " + loads + (mode == Mode.DROP ? " loads dropped" : " loads stored"));
    }

    @Override
    public String status() {
        return ores + " ores, " + loads + (mode == Mode.DROP ? " loads dropped" : " loads stored");
    }

    public Mode mode() { return mode; }

    public int oresMined() { return ores; }

    /** The rock names this miner is set up for. */
    public List<String> rockNames() {
        return List.of(rocks);
    }

    // ---------------------------------------------------------------- pickaxes

    /** A working pickaxe we have (inventory or worn) and can use, best first. */
    Optional<Pickaxe> usablePickaxe(ScriptContext c) {
        Set<String> held = new HashSet<>();
        for (Item i : c.inventory().items()) held.add(i.name().toLowerCase(Locale.ROOT));
        for (Item i : c.equipment().items()) held.add(i.name().toLowerCase(Locale.ROOT));
        return PICKAXE_TABLE.stream()
                .filter(p -> held.contains(p.name().toLowerCase(Locale.ROOT)))
                .filter(p -> !refused.contains(p.name()))
                .filter(p -> !c.stats().known() || c.stats().base(Skill.MINING) >= p.mining())
                .findFirst();
    }

    /** Pickaxe-ish items in the inventory that aren't a usable pickaxe (broken, inactive, too high a level). */
    private List<String> unusablePickaxes(ScriptContext c, Optional<Pickaxe> using) {
        List<String> out = new ArrayList<>();
        for (Item i : c.inventory().items()) {
            String n = i.name();
            String lower = n.toLowerCase(Locale.ROOT);
            boolean pickish = lower.contains("pickaxe") || lower.contains("pick head");
            if (pickish && (using.isEmpty() || !using.get().name().equalsIgnoreCase(n)) && !out.contains(n)) out.add(n);
        }
        return out;
    }

    private static boolean isWorkingPickaxe(String name) {
        for (String p : PICKAXES) if (p.equalsIgnoreCase(name)) return true;
        return false;
    }

    private static boolean saysNoPickaxe(ChatMessage m) {
        String t = m.text().toLowerCase(Locale.ROOT);
        return t.contains("you need a pickaxe") || t.contains("do not have a pickaxe");
    }

    private final class GetPickaxe implements Task {
        public String name() { return "get pickaxe"; }

        public int priority() { return 100; }

        public boolean accept(ScriptContext c) {
            return c.player() != null && (needPickaxe || usablePickaxe(c).isEmpty());
        }

        public int execute(ScriptContext c) {
            c.status("Getting a pickaxe");
            if (c.depositBox().isOpen()) c.depositBox().close();
            if (!c.bank().isOpen()) {
                boolean opened = pickaxeBank != null ? c.bank().open(pickaxeBank) : c.bank().openNearest();
                return opened ? 200 : 1500;
            }
            // Bank is open. Put the useless ones away first (also makes room).
            for (String n : unusablePickaxes(c, Optional.empty())) {
                if (!isWorkingPickaxe(n) || refused.contains(n) || !canUse(c, n)) c.bank().depositAll(n);
            }
            if (c.inventory().isFull()) c.bank().depositAllExcept(PICKAXES);

            Optional<Pickaxe> have = usablePickaxe(c);
            if (have.isEmpty()) {
                Optional<Pickaxe> best = PICKAXE_TABLE.stream()
                        .filter(p -> !refused.contains(p.name()) && canUse(c, p.name()) && c.bank().contains(p.name()))
                        .findFirst();
                if (best.isEmpty()) {
                    c.bank().close();
                    c.log().warn("No usable pickaxe in the inventory, worn, or in the bank: stopping");
                    return -1;
                }
                if (!c.bank().withdraw(best.get().name(), 1)) return 600;
                have = best;
            }
            c.bank().close();
            Pickaxe p = have.get();
            if (!c.equipment().isEquipped(p.name()) && canWield(c, p) && !c.equipment().equip(p.name())) {
                c.log().info("Couldn't wield the " + p.name() + "; mining with it from the inventory");
            }
            // Wielding swaps the old weapon (perhaps the broken pickaxe) into the inventory: bank it.
            List<String> leftovers = unusablePickaxes(c, Optional.of(p));
            if (!leftovers.isEmpty() && c.bank().open()) {
                for (String n : leftovers) c.bank().depositAll(n);
                c.bank().close();
            }
            needPickaxe = false;
            c.log().info("Using " + p.name());
            return 100;
        }
    }

    private static boolean canUse(ScriptContext c, String name) {
        int need = PICKAXE_TABLE.stream().filter(p -> p.name().equalsIgnoreCase(name)).mapToInt(Pickaxe::mining).findFirst().orElse(Integer.MAX_VALUE);
        return !c.stats().known() || c.stats().base(Skill.MINING) >= need;
    }

    private static boolean canWield(ScriptContext c, Pickaxe p) {
        return !c.stats().known() || c.stats().base(Skill.ATTACK) >= p.attack();
    }

    // ---------------------------------------------------------------- unloading

    private final class Unload implements Task {
        public String name() {
            return switch (mode) {
                case BANK -> "bank";
                case DEPOSIT_BOX -> "deposit box";
                case DROP -> "drop";
            };
        }

        public int priority() { return 10; }

        public boolean accept(ScriptContext c) {
            if (c.inventory().isFull()) return true;
            boolean leftovers = c.inventory().items().stream().anyMatch(i -> !isWorkingPickaxe(i.name()));
            return leftovers && (mode == Mode.BANK ? c.bank().isOpen() : mode == Mode.DEPOSIT_BOX && c.depositBox().isOpen());
        }

        public int execute(ScriptContext c) {
            return switch (mode) {
                case BANK -> bank(c);
                case DEPOSIT_BOX -> depositBox(c);
                case DROP -> drop(c);
            };
        }

        private int bank(ScriptContext c) {
            c.status("Banking");
            if (!c.bank().isOpen()) {
                boolean opened = storage != null ? c.bank().open(storage) : c.bank().openNearest();
                return opened ? 200 : 1500;
            }
            ActionTracker a = c.actions();
            ActionTracker.Action deposit = a.enqueue("bank", "Deposit everything except the pickaxe");
            ActionTracker.Action close = a.enqueue("bank", "Close bank");
            if (a.run(deposit, () -> c.bank().depositAllExcept(PICKAXES), true)) loads++;
            a.run(close, () -> c.bank().close(), true);
            c.sleepProfile(TimingProfiles.ACTION_REACTION);
            return 100;
        }

        private int depositBox(ScriptContext c) {
            c.status("Using the deposit box");
            if (!c.depositBox().isOpen()) {
                boolean opened = storage != null ? c.depositBox().open(storage) : c.depositBox().open();
                return opened ? 200 : 1500;
            }
            boolean ok = c.depositBox().depositAllExcept(PICKAXES);
            if (!ok && c.inventory().items().stream().noneMatch(i -> isWorkingPickaxe(i.name()))) {
                // Item-by-item failed but the pickaxe is worn, so the whole-inventory button is safe.
                ok = c.depositBox().depositInventory();
            }
            if (ok) {
                loads++;
            } else {
                c.log().warn("Deposit box: couldn't deposit. Items it shows: "
                        + c.interfaces().query(org.bbnors.api.model.KnownInterface.DEPOSIT_BOX).hasItem().visible().list());
            }
            c.depositBox().close();
            c.sleepProfile(TimingProfiles.ACTION_REACTION);
            return 100;
        }

        private int drop(ScriptContext c) {
            c.status("Dropping ore");
            String[] keep = Stream.concat(Stream.of(PICKAXES), Stream.of(GEMS)).toArray(String[]::new);
            c.inventory().dropAllExcept(keep);
            if (c.inventory().isFull()) c.inventory().dropAllExcept(PICKAXES);   // full of gems: drop them too
            loads++;
            c.sleepProfile(TimingProfiles.ACTION_REACTION);
            return 100;
        }
    }

    // ---------------------------------------------------------------- walking + mining

    /** Where the rocks are: the mine's place, or the tile the script started on. */
    private Tile centre(ScriptContext c) {
        if (home == null && c.player() != null) home = c.player().tile();   // onStart ran before the first snapshot
        return home;
    }

    /** Our rocks that still have ore, near the mine. */
    private EntityQuery<GameObject> rocks(ScriptContext c) {
        Tile centre = centre(c);
        return c.objects().name(rocks).action("Mine").within(MINE_RADIUS)
                .where(r -> centre == null || (r.tile().plane() == centre.plane() && r.tile().distance(centre) <= MINE_RADIUS));
    }

    /** Away from the mine (just banked, or started elsewhere): walk back. */
    private final class GoToMine implements Task {
        public String name() { return "go to mine"; }

        public int priority() { return 5; }

        public boolean accept(ScriptContext c) {
            Tile me = c.player() != null ? c.player().tile() : null;
            Tile centre = centre(c);
            return me != null && centre != null && !c.inventory().isFull()
                    && (me.plane() != centre.plane() || me.steps(centre) > 12)
                    && !rocks(c).exists();
        }

        public int execute(ScriptContext c) {
            c.status("Walking to the mine");
            if (mine != null) c.walking().walkTo(mine);
            else c.walking().walkTo(centre(c), 5, Duration.ofMinutes(5));
            return 200;
        }
    }

    private final class Mine implements Task {
        public String name() { return "mine"; }

        public boolean accept(ScriptContext c) {
            return !c.inventory().isFull() && c.idleTicks() >= 2;
        }

        public int execute(ScriptContext c) {
            Optional<GameObject> found = Reach.nearest(c, rocks(c));
            if (found.isEmpty()) {
                // Rocks exist but none can be walked up to (past a gate?), or all are mined out.
                if (!reach.approach(c, rocks(c), "rock")) {
                    c.status("Waiting for rocks to respawn");
                    return 600;
                }
                return 100;
            }
            GameObject rock = found.get();
            Tile me = c.player().tile();
            if (!rock.onScreen() && me.distance(rock.tile()) > 6) {
                c.walking().walkTo(rock.tile(), 3, Duration.ofSeconds(30));
            }
            c.status("Mining " + rock.name().toLowerCase(Locale.ROOT));
            c.actions().target(rock);
            int before = c.inventory().usedSlots();
            long mark = c.chat().mark();
            if (c.interact(rock, "Mine")) {
                boolean started = reach.started(c, rock, mark,
                        () -> c.player().animating() || !rock.valid() || noPickaxeSince(c, mark), "rock");
                if (noPickaxeSince(c, mark)) {
                    usablePickaxe(c).ifPresent(p -> refused.add(p.name()));
                    c.log().info("The game says we can't use our pickaxe: fetching another");
                    needPickaxe = true;
                    return 100;
                }
                if (!started) return 100;
                // Done when: ore arrived and the rock turned into "Rocks" (valid() goes false), someone
                // else mined it first (same signal), the inventory filled up, or we stopped mining.
                c.waitUntil(() -> !rock.valid() || c.inventory().isFull() || c.idleTicks() >= 3
                                || c.walking().unreachableSince(mark))
                        .timeout(Duration.ofSeconds(60))
                        .await();
                int gained = c.inventory().usedSlots() - before;
                if (gained > 0) ores += gained;
            }
            c.sleepProfile(TimingProfiles.ACTION_REACTION);
            return 100;
        }
    }

    private static boolean noPickaxeSince(ScriptContext c, long mark) {
        return c.chat().since(mark).stream().anyMatch(Miner::saysNoPickaxe);
    }
}
