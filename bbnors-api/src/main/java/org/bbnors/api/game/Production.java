package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Any "choose a product and a quantity" interface: the Make-X menu (furnace, fletching, cooking,
 * crafting...), the anvil, the tanner, and interfaces this class has never seen.
 *
 * <p>It works from what is on screen, not from per-interface code:
 * <ul>
 *   <li><b>options</b> are visible clickable components with a label (name, text, or text drawn
 *       inside them) that is not a quantity button;</li>
 *   <li><b>quantity</b> is chosen with the option's own quantity actions when it has them
 *       ("Tan 5", "Smith All", "Make-X"), otherwise with quantity buttons ("1", "5", "10", "X",
 *       "All") found anywhere in the interface; X amounts are typed into the input prompt;</li>
 *   <li><b>success</b> is verified: the interface closes, the inventory changes or the player
 *       starts animating.</li>
 * </ul>
 * <pre>{@code
 *   ctx.inventory().useOnItem("Knife", "Logs");
 *   ctx.production().waitOpen(Duration.ofSeconds(3));
 *   ActionResult r = ctx.production().make("Arrow shafts", Production.ALL);
 *   ctx.production().makeAndWait("Iron bar", 14, "Iron bar", Duration.ofMinutes(1));   // waits for 14 bars
 *   ctx.production().make(KnownInterface.TANNING, "Hard leather", 5);                     // a specific interface
 * }</pre>
 */
public final class Production {

    /** Make as many as possible. */
    public static final int ALL = Integer.MAX_VALUE;

    /** Interfaces checked by {@link #openGroup()} when no group is given. */
    private static final KnownInterface[] KNOWN = {KnownInterface.MAKE_X, KnownInterface.SMITHING, KnownInterface.TANNING};

    private static final Pattern QUANTITY_LABEL = Pattern.compile("(?i)^(all|x|other|\\d+)$");
    private static final Duration START_TIMEOUT = Duration.ofSeconds(4);

    /** One product the interface offers. */
    public record Option(String label, WidgetNode node) {
        public List<String> actions() {
            return node.actions();
        }

        public int itemId() {
            return node.itemId();
        }
    }

    private final GameState state;
    private final Interfaces interfaces;
    private final Dialogue dialogue;
    private final InteractionEngine engine;
    private final ActionTracker actions;

    public Production(GameState state, Interfaces interfaces, Dialogue dialogue, InteractionEngine engine, ActionTracker actions) {
        this.state = state;
        this.interfaces = interfaces;
        this.dialogue = dialogue;
        this.engine = engine;
        this.actions = actions;
    }

    // ---------------------------------------------------------------- reading

    /** Group of the open known production interface (Make-X, anvil, tanner), or -1. */
    public int openGroup() {
        for (KnownInterface k : KNOWN) {
            if (interfaces.isOpen(k)) return interfaces.group(k);
        }
        return -1;
    }

    public boolean isOpen() {
        return openGroup() >= 0;
    }

    /** Products on the open production interface. */
    public List<Option> options() {
        return options(openGroup());
    }

    /** Products on any interface {@code group} (works for interfaces this class does not know). */
    public List<Option> options(int group) {
        Optional<InterfaceTree> t = interfaces.tree(group);
        if (t.isEmpty()) return List.of();
        List<Option> out = new ArrayList<>();
        for (WidgetNode n : t.get().all()) {
            if (!n.visible() || !n.clickable()) continue;
            String label = t.get().label(n);
            if (label.isEmpty() || QUANTITY_LABEL.matcher(label).matches() || label.equalsIgnoreCase("Close")) continue;
            if (n.actions().stream().anyMatch(a -> a.equalsIgnoreCase("Close"))) continue;
            out.add(new Option(label, n));
        }
        return out;
    }

    public Optional<Option> option(String product) {
        return find(options(), product);
    }

    public WaitResult waitOpen(Duration timeout) {
        return Conditions.await(engine, Condition.of("production interface open", this::isOpen), timeout);
    }

    // ---------------------------------------------------------------- making

    /** Makes {@code quantity} of {@code product} ({@link #ALL} for all) on the open production interface. */
    public ActionResult make(String product, int quantity) {
        return actions.runResult("production", "Production.make", "Make " + qty(quantity) + " " + product, null,
                () -> doMake(openGroup(), product, quantity), product, quantity);
    }

    /** Same, on a specific known interface. */
    public ActionResult make(KnownInterface kind, String product, int quantity) {
        return actions.runResult("production", "Production.make", "Make " + qty(quantity) + " " + product + " (" + kind + ")", null,
                () -> doMake(interfaces.group(kind), product, quantity), kind, product, quantity);
    }

    /** Same, on any interface group. */
    public ActionResult make(int group, String product, int quantity) {
        return actions.runResult("production", "Production.make", "Make " + qty(quantity) + " " + product + " (group " + group + ")", null,
                () -> doMake(group, product, quantity), group, product, quantity);
    }

    /**
     * {@link #make} then waits until {@code quantity} more {@code producedItem} are in the inventory,
     * or production stops (player idle for 3 ticks with no new items), or {@code timeout}.
     * VERIFIED if at least one item was produced; the detail has the count.
     */
    public ActionResult makeAndWait(String product, int quantity, String producedItem, Duration timeout) {
        return actions.runResult("production", "Production.makeAndWait", "Make " + qty(quantity) + " " + product + " and wait", null, () -> {
            int before = count(producedItem);
            ActionResult r = doMake(openGroup(), product, quantity);
            if (!r.accepted()) return r;
            int[] last = {before};
            long[] lastChangeTick = {state.client().tick()};
            Conditions.await(engine, Condition.of(qty(quantity) + " '" + producedItem + "' produced or production stopped", () -> {
                int now = count(producedItem);
                if (now != last[0]) {
                    last[0] = now;
                    lastChangeTick[0] = state.client().tick();
                }
                if (quantity != ALL && now - before >= quantity) return true;
                boolean stalled = state.client().tick() - lastChangeTick[0] >= 6 && state.client().idleTicks() >= 3;
                return stalled && !isOpen();
            }), timeout);
            int made = count(producedItem) - before;
            String detail = made + " '" + producedItem + "' produced";
            if (made <= 0) return ActionResult.notVerified("nothing produced (" + r.detail() + ")", detail);
            if (quantity != ALL && made < quantity) return ActionResult.verified(detail + " of " + quantity + " (stopped early)");
            return ActionResult.verified(detail);
        }, product, quantity, producedItem, timeout);
    }

    private ActionResult doMake(int group, String product, int quantity) {
        if (group < 0 || !interfaces.isOpen(group)) return ActionResult.notAttempted("no production interface open");
        if (quantity <= 0) return ActionResult.notAttempted("quantity must be positive");
        List<Option> opts = options(group);
        Optional<Option> opt = find(opts, product);
        if (opt.isEmpty()) {
            return ActionResult.notAttempted("no product '" + product + "' (offered: " + opts.stream().map(Option::label).toList() + ")");
        }
        Option o = opt.get();
        Progress before = new Progress(group);

        // 1. The option's own quantity action ("Tan 5", "Smith All", "Make-X").
        Optional<String> own = quantityAction(o.actions(), quantity);
        if (own.isPresent()) {
            ActionResult c = interfaces.doClick(o.node(), own.get());
            if (!c.accepted()) return c;
            if (isXAction(own.get(), quantity)) {
                ActionResult typed = dialogue.enterAmount(quantity);
                if (!typed.verified()) return ActionResult.notVerified("amount prompt: " + typed.reason(), c.detail());
            }
            return before.await("'" + own.get() + "' on " + o.label());
        }

        // 2. Quantity buttons elsewhere in the interface, then the product's default action.
        //    (Make-X remembers the last quantity, so the button is clicked even for 1.)
        InterfaceTree t = interfaces.tree(group).orElse(null);
        String note = "";
        if (t != null && hasQuantityButtons(t)) {
            ActionResult q = chooseQuantity(t, quantity);
            if (!q.accepted()) return q;
        } else if (quantity != 1) {
            note = " (no quantity control found; the interface decides how many)";
        }
        String action = o.actions().isEmpty() ? null : o.actions().get(0);
        ActionResult c = interfaces.doClick(o.node(), action);
        if (!c.accepted()) return c;
        return before.await((action == null ? "clicked" : "'" + action + "' on") + " " + o.label() + note);
    }

    /** Clicks the matching quantity button (typing X amounts). NOT_ATTEMPTED if the interface has none. */
    private ActionResult chooseQuantity(InterfaceTree t, int quantity) {
        List<WidgetNode> buttons = quantityButtons(t);
        if (buttons.isEmpty()) return ActionResult.notAttempted("no quantity buttons");
        String want = quantity == ALL ? "all" : Integer.toString(quantity);
        for (WidgetNode b : buttons) {
            if (t.label(b).equalsIgnoreCase(want)) {
                return interfaces.doClick(b, b.actions().isEmpty() ? null : b.actions().get(0));
            }
        }
        for (WidgetNode b : buttons) {
            String l = t.label(b).toLowerCase(Locale.ROOT);
            if (l.equals("x") || l.equals("other")) {
                ActionResult c = interfaces.doClick(b, b.actions().isEmpty() ? null : b.actions().get(0));
                if (!c.accepted()) return c;
                ActionResult typed = dialogue.enterAmount(quantity);
                return typed.verified() ? ActionResult.accepted("quantity " + quantity + " typed")
                        : ActionResult.notVerified("amount prompt: " + typed.reason(), "clicked X");
            }
        }
        return ActionResult.rejected("no quantity button for " + qty(quantity) + " (buttons: "
                + buttons.stream().map(t::label).toList() + ")");
    }

    private static boolean hasQuantityButtons(InterfaceTree t) {
        return !quantityButtons(t).isEmpty();
    }

    private static List<WidgetNode> quantityButtons(InterfaceTree t) {
        List<WidgetNode> out = new ArrayList<>();
        for (WidgetNode n : t.all()) {
            if (n.visible() && n.clickable() && QUANTITY_LABEL.matcher(t.label(n)).matches()) out.add(n);
        }
        return out;
    }

    /** "Tan 5" / "Make-5" / "Smith All" / "5" for the quantity; "... X" when only X fits. */
    static Optional<String> quantityAction(List<String> acts, int quantity) {
        String want = quantity == ALL ? "all" : Integer.toString(quantity);
        Pattern exact = Pattern.compile("(?i)^(.*[\\s-])?" + Pattern.quote(want) + "$");
        for (String a : acts) {
            if (exact.matcher(a.trim()).matches()) return Optional.of(a);
        }
        boolean hasQuantityActions = acts.stream().anyMatch(a -> a.trim().matches("(?i)^(.*[\\s-])?(all|x|\\d+)$"));
        if (hasQuantityActions && quantity != ALL) {
            for (String a : acts) {
                if (a.trim().matches("(?i)^(.*[\\s-])?x$")) return Optional.of(a);
            }
        }
        return Optional.empty();
    }

    private static boolean isXAction(String action, int quantity) {
        return action.trim().matches("(?i)^(.*[\\s-])?x$") && quantity != ALL;
    }

    private static Optional<Option> find(List<Option> opts, String product) {
        String want = WidgetNode.plain(product);
        for (Option o : opts) if (o.label().equalsIgnoreCase(want)) return Optional.of(o);
        for (Option o : opts) if (o.label().toLowerCase().contains(want.toLowerCase())) return Optional.of(o);
        return Optional.empty();
    }

    private int count(String name) {
        state.invalidate();
        int n = 0;
        for (Item i : state.inventoryList()) if (i.name().equalsIgnoreCase(name)) n += i.quantity();
        return n;
    }

    private static String qty(int q) {
        return q == ALL ? "all" : Integer.toString(q);
    }

    /** Detects that production started after a click. */
    private final class Progress {
        private final int group;
        private final List<Item> items;

        Progress(int group) {
            this.group = group;
            this.items = state.inventoryList();
        }

        ActionResult await(String what) {
            String[] seen = {null};
            boolean ok = engine.waitUntil(() -> {
                state.invalidate();
                Player p = state.localPlayer();
                if (!state.inventoryList().equals(items)) seen[0] = "inventory changed";
                else if (p != null && p.animation() != -1) seen[0] = "player animating";
                else if (!interfaces.isOpen(group) && !dialogue.isInputOpen()) seen[0] = "interface closed";
                return seen[0] != null;
            }).timeout(START_TIMEOUT).poll(Duration.ofMillis(50)).test();
            return ok ? ActionResult.verified(what + " -> " + seen[0])
                    : ActionResult.notVerified("production did not start within " + START_TIMEOUT.toMillis() + " ms", what);
        }
    }
}
