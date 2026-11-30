package org.bbnors.api.game;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.web.Place;
import org.bbnors.core.geom.Rect;
import org.bbnors.core.log.Log;
import org.bbnors.core.random.Rng;
import org.bbnors.engine.InteractionEngine;
import org.bbnors.engine.timing.TimingProfiles;

import java.awt.event.KeyEvent;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Banking: find/open a bank, deposit, withdraw, close. All actions block until the game confirms
 * them (or a timeout passes) and return whether they worked.
 *
 * <pre>{@code
 *   if (!c.bank().isOpen() && !c.bank().openNearest()) return 1200;   // walks there if needed
 *   c.bank().depositAllExcept("Bronze axe");
 *   c.bank().withdraw("Lobster", 10);
 *   c.bank().close();
 * }</pre>
 *
 * <p><b>Amounts:</b> 1, 5, 10 and "all" use the matching menu option; any other amount uses
 * Withdraw-X / Deposit-X and types the number. {@link #ALL} = {@link Integer#MAX_VALUE}.
 *
 * <p><b>2026-11-29 fixes:</b> slot positions come from the real bank / bank-inventory widgets
 * (they used to be hard-coded fixed-mode guesses, and the normal inventory widget is hidden while
 * the bank is open); items scrolled out of view are scrolled to; close uses the real close button
 * (falls back to Esc); opening walks via the web walker when no bank is loaded nearby.
 */
public final class Bank {

    /** Use as an amount to mean "all". */
    public static final int ALL = Integer.MAX_VALUE;
    /** Use as an amount to mean "all but one". */
    public static final int ALL_BUT_ONE = Integer.MAX_VALUE - 1;

    private static final Log LOG = Log.get(Bank.class);

    private final GameState state;
    private final InteractionEngine engine;
    private final Interactions interactions;
    private final Walking walking;
    private final Rng rng;

    /** @param rng private random stream (split from the script's, so simulations stay deterministic) */
    public Bank(GameState state, InteractionEngine engine, Interactions interactions, Walking walking, Rng rng) {
        this.state = state;
        this.engine = engine;
        this.interactions = interactions;
        this.walking = walking;
        this.rng = rng;
    }

    private ActionTracker actions() {
        return interactions.actions();
    }

    static String amountText(int amount) {
        return amount == ALL ? "all" : amount == ALL_BUT_ONE ? "all-but-1" : Integer.toString(amount);
    }

    // ---------------------------------------------------------------- queries

    public boolean isOpen() {
        return state.client().bankOpen();
    }

    public List<Item> items() {
        return isOpen() ? state.client().bank() : List.of();
    }

    public Optional<Item> first(String name) {
        return items().stream().filter(i -> i.name().equalsIgnoreCase(name) && i.quantity() > 0).findFirst();
    }

    public boolean contains(String name) {
        return first(name).isPresent();
    }

    public int count(String name) {
        return items().stream().filter(i -> i.name().equalsIgnoreCase(name)).mapToInt(Item::quantity).sum();
    }

    /** Nearest loaded bank booth / chest / banker, if any. */
    public Optional<? extends Entity> nearestBankEntity() {
        Optional<? extends Entity> booth = state.objects()
                .where(o -> o.hasAction("Bank") || (o.name().equalsIgnoreCase("Bank chest") && o.hasAction("Use")))
                .nearest();
        Optional<? extends Entity> banker = state.npcs().action("Bank").nearest();
        Tile me = state.playerTile();
        if (booth.isEmpty()) return banker;
        if (banker.isEmpty() || me == null) return booth;
        return me.distance(booth.get().tile()) <= me.distance(banker.get().tile()) ? booth : banker;
    }

    // ---------------------------------------------------------------- open / close

    /**
     * Opens the nearest <i>loaded</i> bank (booth, chest or banker) and waits until the interface
     * shows, walking closer first if needed. Returns false if no bank is in the loaded area; use
     * {@link #openNearest()} to also walk to a bank far away.
     */
    public boolean open() {
        return actions().run("bank", "Bank.open", "Open bank", null, true, this::openImpl);
    }

    private boolean openImpl() {
        if (isOpen()) {
            return true;
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<? extends Entity> bank = nearestBankEntity();
            if (bank.isEmpty()) {
                actions().reason("no bank booth, chest or banker in the loaded area");
                return false;
            }
            Entity b = bank.get();
            actions().target(b);
            Tile me = state.playerTile();
            if (me != null && (!b.onScreen() || me.steps(b.tile()) > 12)) {
                walking.walkTo(b.tile(), 4, Duration.ofSeconds(60));
            }
            String action = b.hasAction("Bank") ? "Bank" : "Use";
            if (!interactions.interact(b, action)) {
                continue;
            }
            boolean opened = engine.waitUntil(this::isOpen)
                    .timeout(Duration.ofSeconds(3))
                    .resetWhile(() -> {
                        Player p = state.localPlayer();
                        return p != null && p.moving();
                    })
                    .poll(Duration.ofMillis(100)).test();
            if (opened) {
                actions().result("bank interface open");
                return true;
            }
            actions().reason("bank interface did not open");
        }
        return false;
    }

    /**
     * Opens a bank, walking to the nearest one on the web if none is loaded nearby (e.g. from
     * the Lumbridge goblins to the Lumbridge castle bank, or from Draynor willows to Draynor bank).
     */
    public boolean openNearest() {
        return actions().run("bank", "Bank.openNearest", "Open nearest bank", null, true, this::openNearestImpl);
    }

    private boolean openNearestImpl() {
        if (isOpen()) {
            return true;
        }
        if (nearestBankEntity().isPresent()) {
            return open();
        }
        Optional<Place> place = walking.web().nearestBank();
        if (place.isEmpty()) {
            LOG.warn("no bank in the loaded area and no bank place reachable on the web");
            actions().reason("no bank loaded nearby and none reachable on the web");
            return false;
        }
        LOG.info("walking to " + place.get().name());
        // Real plan: both steps are queued now and executed in order; if walking fails, "Open bank" is cancelled.
        ActionTracker.Action walk = actions().enqueue("walk", "Walk to " + place.get().name());
        ActionTracker.Action openStep = actions().enqueue("bank", "Open bank");
        if (!actions().run(walk, () -> walking.walkTo(place.get()), true)) {
            actions().reason("could not reach " + place.get().name());
            return false;
        }
        return actions().run(openStep, this::open, true);
    }

    /** Walks to a specific bank place and opens it. */
    public boolean open(Place place) {
        return actions().run("bank", "Bank.open", "Open " + place.name(), null, true, () -> openPlaceImpl(place), place);
    }

    private boolean openPlaceImpl(Place place) {
        if (isOpen()) {
            return true;
        }
        Tile me = state.playerTile();
        if (me == null || me.plane() != place.tile().plane() || me.steps(place.tile()) > 10) {
            if (!walking.walkTo(place)) {
                return false;
            }
        }
        return open();
    }

    public boolean close() {
        return actions().run("bank", "Bank.close", "Close bank", null, true, this::closeImpl);
    }

    private boolean closeImpl() {
        if (!isOpen()) return true;
        Rect c = state.client().layout().bankClose();
        if (c != null) {
            interactions.leftClick(() -> c.inset(Math.min(3, c.minSide() / 4)));
        } else {
            engine.keyboard().tap(KeyEvent.VK_ESCAPE).await(); // needs "Esc closes interface" enabled
        }
        boolean closed = engine.waitUntil(() -> !isOpen()).timeout(Duration.ofSeconds(2)).test();
        if (!closed) {
            engine.keyboard().tap(KeyEvent.VK_ESCAPE).await();
            closed = engine.waitUntil(() -> !isOpen()).timeout(Duration.ofSeconds(2)).test();
        }
        if (!closed) actions().reason("bank still open after close button and Esc");
        return closed;
    }

    // ---------------------------------------------------------------- deposit

    /** Deposits all of {@code name}. */
    public boolean depositAll(String name) {
        return deposit(name, ALL);
    }

    /**
     * Deposits {@code amount} of {@code name} from the inventory (1, 5, 10, any number via X, or
     * {@link #ALL}). Waits until the inventory count drops.
     */
    public boolean deposit(String name, int amount) {
        return actions().run("bank", "Bank.deposit", "Deposit " + amountText(amount) + " " + name, null, true,
                () -> depositImpl(name, amount), name, amountText(amount));
    }

    private boolean depositImpl(String name, int amount) {
        if (!isOpen()) {
            actions().reason("bank is not open");
            return false;
        }
        Optional<Item> item = state.client().inventory().stream().filter(i -> i.name().equalsIgnoreCase(name)).findFirst();
        if (item.isEmpty()) {
            actions().result("nothing to deposit (no " + name + " in inventory)");
            return true;
        }
        Rect slot = state.client().layout().inventorySlot(item.get().slot());
        if (slot == null) {
            actions().reason("bank inventory slot not visible");
            return false;
        }
        int before = invCount(name);
        String action = depositAction(amount);
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        boolean ok = interactions.click(() -> aim, action, item.get().name());
        if (ok && action.equals("Deposit-X")) {
            ok = enterAmount(amount);
        }
        state.invalidate();
        if (!ok) return false;
        boolean changed = engine.waitUntil(() -> invCount(name) < before).timeout(Duration.ofSeconds(3)).test();
        settle();
        int after = invCount(name);
        actions().result(name + " in inventory " + before + " -> " + after);
        if (!changed) {
            actions().reason("inventory count did not drop");
            return false;
        }
        int expected = amount >= ALL_BUT_ONE ? 0 : Math.max(0, before - amount);
        if (after > expected) {
            actions().reason("expected " + expected + " left, have " + after);
            return false;
        }
        return true;
    }

    /** Deposits the whole inventory with the deposit-inventory button. */
    public boolean depositInventory() {
        return actions().run("bank", "Bank.depositInventory", "Deposit inventory", null, true, this::depositInventoryImpl);
    }

    private boolean depositInventoryImpl() {
        if (!isOpen()) {
            actions().reason("bank is not open");
            return false;
        }
        int before = state.client().inventory().size();
        if (before == 0) {
            actions().result("inventory already empty");
            return true;
        }
        Rect b = state.client().layout().bankDepositInventory();
        if (b == null) {
            actions().reason("deposit-inventory button not found");
            return false;
        }
        interactions.leftClick(() -> b.inset(Math.min(3, b.minSide() / 4)));
        state.invalidate();
        boolean empty = engine.waitUntil(() -> state.client().inventory().isEmpty()).timeout(Duration.ofSeconds(3)).test();
        actions().result("used slots " + before + " -> " + state.client().inventory().size());
        if (!empty) actions().reason("inventory not empty after deposit-inventory");
        return empty;
    }

    /** Deposits everything except the named items (e.g. keep your axe / pickaxe). */
    public boolean depositAllExcept(String... keep) {
        return actions().run("bank", "Bank.depositAllExcept", "Deposit all except " + String.join(", ", keep), null, true,
                () -> depositAllExceptImpl(keep), (Object) keep);
    }

    private boolean depositAllExceptImpl(String... keep) {
        if (!isOpen()) {
            actions().reason("bank is not open");
            return false;
        }
        List<String> k = Arrays.stream(keep).map(s -> s.toLowerCase(Locale.ROOT)).toList();
        if (k.isEmpty()) return depositInventory();
        List<String> names = state.client().inventory().stream().map(Item::name)
                .filter(n -> !k.contains(n.toLowerCase(Locale.ROOT))).distinct().toList();
        boolean ok = true;
        for (String n : names) {
            ok &= depositAll(n);
        }
        List<String> left = state.client().inventory().stream().map(Item::name)
                .filter(n -> !k.contains(n.toLowerCase(Locale.ROOT))).distinct().toList();
        actions().result(left.isEmpty() ? "only kept items remain" : "still holding " + left);
        if (!left.isEmpty()) {
            actions().reason("not deposited: " + left);
            return false;
        }
        return ok;
    }

    // ---------------------------------------------------------------- withdraw

    /**
     * Withdraws {@code amount} of {@code name} (1, 5, 10, any number via X, {@link #ALL} or
     * {@link #ALL_BUT_ONE}). Scrolls to the item if it is out of view. Waits until it arrives in
     * the inventory. Returns false if the bank does not have it or the inventory is full.
     */
    public boolean withdraw(String name, int amount) {
        return actions().run("bank", "Bank.withdraw", "Withdraw " + amountText(amount) + " " + name, null, true,
                () -> withdrawImpl(name, amount), name, amountText(amount));
    }

    private boolean withdrawImpl(String name, int amount) {
        if (!isOpen()) {
            actions().reason("bank is not open");
            return false;
        }
        Optional<Item> item = first(name);
        if (item.isEmpty()) {
            LOG.debug(() -> "bank has no " + name);
            actions().reason("bank has no " + name);
            return false;
        }
        if (state.client().inventory().size() >= state.client().inventoryCapacity()
                && state.client().inventory().stream().noneMatch(i -> i.name().equalsIgnoreCase(name) && i.quantity() > 1)) {
            actions().reason("inventory is full");
            return false;
        }
        Rect slot = revealSlot(item.get().slot());
        if (slot == null) {
            LOG.warn("could not bring '" + name + "' into view (is the bank on a different tab?)");
            actions().reason("'" + name + "' not visible in the bank (switch to the 'View all items' tab)");
            return false;
        }
        int before = invCount(name);
        int usedBefore = state.client().inventory().size();
        String action = withdrawAction(amount);
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        boolean ok = interactions.click(() -> aim, action, item.get().name());
        if (ok && action.equals("Withdraw-X")) {
            ok = enterAmount(amount);
        }
        state.invalidate();
        if (!ok) return false;
        boolean arrived = engine.waitUntil(() -> invCount(name) > before || state.client().inventory().size() != usedBefore)
                .timeout(Duration.ofSeconds(3)).test();
        settle();
        int got = invCount(name) - before;
        actions().result(name + " in inventory " + before + " -> " + invCount(name) + " (asked " + amountText(amount) + ")");
        if (!arrived || got <= 0) {
            actions().reason("nothing arrived in the inventory");
            return false;
        }
        if (amount < ALL_BUT_ONE && got < amount) {
            int free = state.client().inventoryCapacity() - state.client().inventory().size();
            if (free > 0 && first(name).isPresent()) {
                actions().reason("only got " + got + " of " + amount);
                return false;
            }
            actions().result(name + ": got " + got + " of " + amount + " (bank ran out or inventory filled up)");
        }
        return true;
    }

    /** Waits for the container snapshot to stop changing (multi-item withdrawals land over a tick). */
    private void settle() {
        int tick = state.client().tick();
        engine.waitUntil(() -> state.client().tick() > tick)
                .timeout(Duration.ofMillis(900)).poll(Duration.ofMillis(50)).test();
    }

    // ---------------------------------------------------------------- internals

    private int invCount(String name) {
        return state.client().inventory().stream().filter(i -> i.name().equalsIgnoreCase(name)).mapToInt(Item::quantity).sum();
    }

    private static String depositAction(int amount) {
        return switch (amount) {
            case 1 -> "Deposit-1";
            case 5 -> "Deposit-5";
            case 10 -> "Deposit-10";
            case ALL, ALL_BUT_ONE -> "Deposit-All";
            default -> "Deposit-X";
        };
    }

    private static String withdrawAction(int amount) {
        return switch (amount) {
            case 1 -> "Withdraw-1";
            case 5 -> "Withdraw-5";
            case 10 -> "Withdraw-10";
            case ALL -> "Withdraw-All";
            case ALL_BUT_ONE -> "Withdraw-All-but-1";
            default -> "Withdraw-X";
        };
    }

    /** Types an amount into the "Enter amount:" chat prompt and presses Enter. */
    private boolean enterAmount(int amount) {
        // The prompt appears a frame or two after the click; a short human pause covers it.
        sleepMs(700 + rng.nextInt(500));
        engine.keyboard().type(Integer.toString(amount)).await();
        sleepMs(120 + rng.nextInt(200));
        engine.keyboard().tap(KeyEvent.VK_ENTER).await();
        return true;
    }

    /**
     * Returns the on-screen rect of bank slot {@code index}, scrolling the bank (mouse wheel over
     * the item grid) until it is visible. Null if it cannot be shown.
     */
    private Rect revealSlot(int index) {
        var layout = state.client().layout();
        Rect r = layout.bankSlot(index);
        if (r != null) return r;
        Rect area = layout.bankItemsArea();
        if (area == null) return null;
        for (int i = 0; i < 25 && r == null; i++) {
            int dir = layout.bankScrollDirection(index);
            if (dir == 0) return null; // hidden for another reason (different tab, search active)
            if (i == 0 || !area.contains(engine.mouse().position())) {
                engine.mouse().moveTo(() -> area.inset(area.minSide() / 4), interactions.profile()).await();
            }
            engine.mouse().scroll(dir * 3).await();
            sleepMs(60);
            r = layout.bankSlot(index);
        }
        if (r == null) return null;
        sleepProfile();
        return layout.bankSlot(index);
    }

    private void sleepProfile() {
        try {
            engine.clock().sleepNanos(engine.timing().get(TimingProfiles.ACTION_REACTION).sampleNanos(rng) / 2);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("interrupted");
        }
    }

    private void sleepMs(long ms) {
        try {
            engine.clock().sleepNanos(ms * 1_000_000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("interrupted");
        }
    }
}
