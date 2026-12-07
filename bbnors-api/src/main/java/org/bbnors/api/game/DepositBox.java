package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.api.web.Place;
import org.bbnors.engine.InteractionEngine;

import java.awt.event.KeyEvent;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bank deposit boxes (Port Sarim docks, most bank buildings...): put items into the bank without
 * opening it. You can't withdraw from a deposit box.
 *
 * <pre>{@code
 *   if (!c.depositBox().isOpen() && !c.depositBox().open(Places.PORT_SARIM_DEPOSIT_BOX)) return 1200;
 *   c.depositBox().depositAllExcept("Bronze pickaxe");
 *   c.depositBox().close();
 * }</pre>
 *
 * <p>Works on the deposit box interface's components (found by item and action, not by fixed
 * screen positions), so it follows the window in fixed, resizable and stretched modes. Like
 * {@link Bank}, every action blocks until the inventory changes (or a timeout passes) and returns
 * whether it worked.
 *
 * <p>Amounts: 1, 5, 10 and {@link Bank#ALL} only (the matching Deposit-N / Deposit-All option).
 */
public final class DepositBox {

    private final GameState state;
    private final InteractionEngine engine;
    private final Interactions interactions;
    private final Interfaces interfaces;
    private final Walking walking;

    public DepositBox(GameState state, InteractionEngine engine, Interactions interactions, Interfaces interfaces, Walking walking) {
        this.state = state;
        this.engine = engine;
        this.interactions = interactions;
        this.interfaces = interfaces;
        this.walking = walking;
    }

    private ActionTracker actions() {
        return interactions.actions();
    }

    // ---------------------------------------------------------------- queries

    public boolean isOpen() {
        return interfaces.isOpen(KnownInterface.DEPOSIT_BOX);
    }

    /** Nearest loaded deposit box ("Bank deposit box", "Bank deposit chest", ... with a Deposit option). */
    public Optional<GameObject> nearestEntity() {
        return state.objects()
                .where(o -> o.name().toLowerCase(Locale.ROOT).contains("deposit") && o.hasAction("Deposit"))
                .nearest();
    }

    // ---------------------------------------------------------------- open / close

    /** Opens the nearest loaded deposit box, walking up to it. False if none is loaded nearby. */
    public boolean open() {
        return actions().run("bank", "DepositBox.open", "Open deposit box", null, true, this::openImpl);
    }

    private boolean openImpl() {
        if (isOpen()) return true;
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<GameObject> box = nearestEntity();
            if (box.isEmpty()) {
                actions().reason("no deposit box in the loaded area");
                return false;
            }
            GameObject b = box.get();
            actions().target(b);
            Tile me = state.playerTile();
            if (me != null && (!b.onScreen() || me.steps(b.tile()) > 12)) {
                walking.walkTo(b.tile(), 4, Duration.ofSeconds(60));
            }
            if (!interactions.interact(b, "Deposit")) continue;
            boolean opened = engine.waitUntil(this::isOpen)
                    .timeout(Duration.ofSeconds(3))
                    .resetWhile(() -> {
                        Player p = state.localPlayer();
                        return p != null && p.moving();
                    })
                    .poll(Duration.ofMillis(100)).test();
            if (opened) {
                actions().result("deposit box open");
                return true;
            }
            actions().reason("deposit box interface did not open");
        }
        return false;
    }

    /** Walks to {@code place} (web walker if far) and opens the deposit box there. */
    public boolean open(Place place) {
        return actions().run("bank", "DepositBox.open", "Open deposit box at " + place.name(), null, true, () -> {
            if (isOpen()) return true;
            Tile me = state.playerTile();
            if (me == null || me.plane() != place.tile().plane() || me.steps(place.tile()) > 10
                    || nearestEntity().isEmpty()) {
                if (!walking.walkTo(place)) {
                    actions().reason("could not reach " + place.name());
                    return false;
                }
            }
            return open();
        }, place);
    }

    public boolean close() {
        return actions().run("bank", "DepositBox.close", "Close deposit box", null, true, () -> {
            if (!isOpen()) return true;
            Optional<WidgetNode> x = interfaces.query(KnownInterface.DEPOSIT_BOX).action("Close").visible().first();
            if (x.isPresent()) {
                interfaces.click(x.get(), "Close");
            } else {
                engine.keyboard().tap(KeyEvent.VK_ESCAPE).await();
            }
            boolean closed = engine.waitUntil(() -> !isOpen()).timeout(Duration.ofSeconds(2)).test();
            if (!closed) {
                engine.keyboard().tap(KeyEvent.VK_ESCAPE).await();
                closed = engine.waitUntil(() -> !isOpen()).timeout(Duration.ofSeconds(2)).test();
            }
            if (!closed) actions().reason("deposit box still open after close button and Esc");
            return closed;
        });
    }

    // ---------------------------------------------------------------- deposit

    /** Deposits all of {@code name}. */
    public boolean depositAll(String name) {
        return deposit(name, Bank.ALL);
    }

    /** Deposits 1, 5, 10 or {@link Bank#ALL} of {@code name}; waits until the inventory count drops. */
    public boolean deposit(String name, int amount) {
        String amountText = Bank.amountText(amount);
        return actions().run("bank", "DepositBox.deposit", "Deposit " + amountText + " " + name + " (deposit box)", null, true,
                () -> depositImpl(name, amount), name, amountText);
    }

    private boolean depositImpl(String name, int amount) {
        String action = switch (amount) {
            case 1 -> "Deposit-1";
            case 5 -> "Deposit-5";
            case 10 -> "Deposit-10";
            case Bank.ALL, Bank.ALL_BUT_ONE -> "Deposit-All";
            default -> null;
        };
        if (action == null) {
            actions().reason("deposit box amounts are 1, 5, 10 or ALL (asked " + amount + ")");
            return false;
        }
        if (!isOpen()) {
            actions().reason("deposit box is not open");
            return false;
        }
        int before = invCount(name);
        if (before == 0) {
            actions().result("nothing to deposit (no " + name + " in inventory)");
            return true;
        }
        Set<Integer> ids = state.client().inventory().stream().filter(i -> i.name().equalsIgnoreCase(name))
                .map(Item::id).collect(Collectors.toSet());
        Optional<WidgetNode> node = interfaces.query(KnownInterface.DEPOSIT_BOX).hasItem().visible()
                .where(n -> ids.contains(n.itemId()) && n.hasAction(action)).first();
        if (node.isEmpty()) {
            actions().reason("no '" + name + "' with " + action + " in the deposit box window");
            return false;
        }
        ActionResult r = interfaces.click(node.get(), action);
        if (!r.accepted()) {
            actions().reason(r.reason());
            return false;
        }
        boolean changed = engine.waitUntil(() -> invCount(name) < before).timeout(Duration.ofSeconds(3)).test();
        int after = invCount(name);
        actions().result(name + " in inventory " + before + " -> " + after);
        if (!changed) {
            actions().reason("inventory count did not drop");
            return false;
        }
        return true;
    }

    /** Deposits the whole inventory with the "Deposit inventory" button. */
    public boolean depositInventory() {
        return actions().run("bank", "DepositBox.depositInventory", "Deposit inventory (deposit box)", null, true, () -> {
            if (!isOpen()) {
                actions().reason("deposit box is not open");
                return false;
            }
            int before = state.client().inventory().size();
            if (before == 0) {
                actions().result("inventory already empty");
                return true;
            }
            Optional<WidgetNode> b = interfaces.query(KnownInterface.DEPOSIT_BOX).action("Deposit inventory").visible().first();
            if (b.isEmpty()) {
                actions().reason("deposit-inventory button not found");
                return false;
            }
            ActionResult r = interfaces.click(b.get(), "Deposit inventory");
            if (!r.accepted()) {
                actions().reason(r.reason());
                return false;
            }
            boolean empty = engine.waitUntil(() -> state.client().inventory().isEmpty()).timeout(Duration.ofSeconds(3)).test();
            actions().result("used slots " + before + " -> " + state.client().inventory().size());
            if (!empty) actions().reason("inventory not empty after deposit-inventory");
            return empty;
        });
    }

    /** Deposits everything except the named items (e.g. keep your pickaxe). */
    public boolean depositAllExcept(String... keep) {
        return actions().run("bank", "DepositBox.depositAllExcept", "Deposit all except " + String.join(", ", keep) + " (deposit box)",
                null, true, () -> {
                    List<String> k = Arrays.stream(keep).map(s -> s.toLowerCase(Locale.ROOT)).toList();
                    if (k.isEmpty()) return depositInventory();
                    boolean ok = true;
                    for (String n : others(k)) ok &= depositAll(n);
                    List<String> left = others(k);
                    actions().result(left.isEmpty() ? "only kept items remain" : "still holding " + left);
                    if (!left.isEmpty()) {
                        actions().reason("not deposited: " + left);
                        return false;
                    }
                    return ok;
                }, (Object) keep);
    }

    private List<String> others(List<String> keepLower) {
        return state.client().inventory().stream().map(Item::name)
                .filter(n -> !keepLower.contains(n.toLowerCase(Locale.ROOT))).distinct().toList();
    }

    private int invCount(String name) {
        return state.client().inventory().stream().filter(i -> i.name().equalsIgnoreCase(name)).mapToInt(Item::quantity).sum();
    }
}
