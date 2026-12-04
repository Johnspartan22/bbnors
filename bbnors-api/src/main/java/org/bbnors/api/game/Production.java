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
     * {@link #make} then waits for the run to finish. VERIFIED only when the requested quantity was
     * completed (see {@link #produce} for the full outcome); partial, interrupted, timed-out and
     * empty runs are NOT_VERIFIED with the reason and the count in the detail.
     */
    public ActionResult makeAndWait(String product, int quantity, String producedItem, Duration timeout) {
        return actions.runResult("production", "Production.makeAndWait", "Make " + qty(quantity) + " " + product + " and wait", null, () -> {
            ProductionResult r = doProduce(product, quantity, producedItem, 0, timeout);
            return switch (r.outcome()) {
                case COMPLETED -> ActionResult.verified(r.toString());
                case NOT_STARTED -> r.start() != null && !r.start().accepted() ? r.start() : ActionResult.notVerified(r.reason(), r.toString());
                default -> ActionResult.notVerified(r.outcome() + ": " + r.reason(), r.toString());
            };
        }, product, quantity, producedItem, timeout);
    }

    /**
     * Makes {@code quantity} actions of {@code product} on the open production interface and
     * follows the run until it completes, stops, is interrupted or {@code timeout} passes. Counts
     * come from the inventory: items gained of {@code producedItem}, with the per-action yield
     * inferred from the first increase. Tracked by ActionTracker (verified only when COMPLETED).
     */
    public ProductionResult produce(String product, int quantity, String producedItem, Duration timeout) {
        return produce(product, quantity, producedItem, 0, timeout);
    }

    /**
     * Same, with the per-action yield known up front ({@code perAction} items per make-action; 0 =
     * infer it). Pass it when the game can make several actions' worth at once (a tanner tans every
     * hide in one go): inferred from a single increase, "one action of 5" and "five actions of 1"
     * look the same, so such a run is never reported COMPLETED without it.
     */
    public ProductionResult produce(String product, int quantity, String producedItem, int perAction, Duration timeout) {
        ProductionResult[] out = new ProductionResult[1];
        actions.runResult("production", "Production.produce", "Produce " + qty(quantity) + " " + product, null, () -> {
            out[0] = doProduce(product, quantity, producedItem, Math.max(0, perAction), timeout);
            return out[0].completed() ? ActionResult.verified(out[0].toString())
                    : ActionResult.notVerified(out[0].outcome() + ": " + out[0].reason(), out[0].toString());
        }, product, quantity, producedItem, perAction, timeout);
        return out[0];
    }

    /** Ticks without a new item, while idle, after which production counts as stopped. */
    private static final int STALL_TICKS = 6;

    private ProductionResult doProduce(String product, int quantity, String producedItem, int knownYield, Duration timeout) {
        int group = openGroup();
        int before = count(producedItem);
        // The inventory at the same moment as {@code before}: the first step is judged against it.
        List<Item> startInv = List.copyOf(state.client().inventory());
        Player startPlayer = state.localPlayer();
        boolean hitAtStart = startPlayer != null && startPlayer.health() >= 0;   // already fighting before the click
        long deadline = engine.clock().nanos() + timeout.toNanos();
        // Baseline for interruptions, taken BEFORE the click: a level-up can arrive with the very
        // first item. The production menu closing later is not counted (only new groups are).
        GameReaction run = GameReaction.capture(state);
        org.bbnors.api.model.Tile startTile = state.playerTile();
        ActionResult start = doMake(group, product, quantity);
        if (!start.verified()) {
            int made = count(producedItem) - before;
            if (made > 0) {   // it did start after all (slow first item)
                start = ActionResult.verified("first item seen after the start check");
            } else {
                return new ProductionResult(ProductionResult.Outcome.NOT_STARTED, quantity, 0, 0,
                        start.reason().isEmpty() ? start.status().toString() : start.reason(), start);
            }
        }
        int[] base = {before};           // raised by unattributed gains, so they are not counted as made
        int[] last = {before};
        int[] perAction = {knownYield};
        int[] increases = {0};           // attributed increases seen: one per production step (yield evidence)
        int[] unattributed = {0};        // product gained with nothing consumed: not production
        int[] failedActions = {0};       // materials consumed, no product (burnt / failed)
        java.util.Set<String> consumed = new java.util.LinkedHashSet<>();   // materials seen being used
        java.util.concurrent.atomic.AtomicReference<List<Item>> prevInv = new java.util.concurrent.atomic.AtomicReference<>(startInv);
        int[] lastChangeTick = {state.client().tick()};
        String[] stop = {null};          // why the run ended early, if it did
        String[] lateRefusal = {null};   // a refusal-looking message after items were made, while still producing
        boolean[] interrupted = {false};
        boolean[] complete = {false};
        boolean ended = Awaits.until(engine, () -> {
            List<Item> inv = List.copyOf(state.client().inventory());
            int now = count(producedItem);
            // Production is atomic per tick: materials go and the product appears together. Which
            // other items decreased in this step tells production apart from anything else.
            java.util.Set<String> used = decreased(prevInv.getAndSet(inv), inv, producedItem);
            int step = now - last[0];
            if (step > 0 && used.isEmpty()) {
                // The product appeared with nothing consumed (a pickup, a trade...): not production.
                unattributed[0] += step;
                base[0] += step;
            } else if (step > 0) {
                increases[0]++;
                consumed.addAll(used);
                // Yield per action = the smallest increase seen (robust if two actions ever land
                // in one observed step).
                if (knownYield == 0 && (perAction[0] == 0 || step < perAction[0])) perAction[0] = step;
                lastChangeTick[0] = state.client().tick();
            } else if (!used.isEmpty() && (consumed.isEmpty() || !java.util.Collections.disjoint(consumed, used))) {
                failedActions[0]++;    // materials used, nothing made
                consumed.addAll(used);
                lastChangeTick[0] = state.client().tick();
            }
            if (step < 0) lastChangeTick[0] = state.client().tick();
            last[0] = now;
            long made = (long) now - base[0];
            // COMPLETED needs the yield (given, or inferred as the smallest step) times the quantity,
            // and, when inferred, one production step per requested action: a double yield on one
            // action must not end the run early.
            boolean enough = perAction[0] > 0 && made >= (long) quantity * perAction[0]   // long: no overflow
                    && (knownYield > 0 || increases[0] >= quantity);
            if (quantity != ALL && enough) {
                complete[0] = true;
                return true;
            }
            GameReaction.Observed o = run.now();
            if (o.refused()) {
                // Before the first item a refusal ends the run at once. After that, a message that
                // merely looks like one ("You need to wait...") may come from anything else: only
                // believe it once production has visibly stopped (Phase 4 review).
                if (made <= 0 || stoppedProducing(lastChangeTick[0], 2)) {
                    stop[0] = o.detail();
                    return true;
                }
                lateRefusal[0] = o.detail();
            }
            List<Integer> opened = run.newGroups();
            if (!opened.isEmpty() && !dialogue.isInputOpen()) {
                interrupted[0] = true;
                stop[0] = "interface " + opened + " opened (" + dialogue.state() + ")";
                return true;
            }
            org.bbnors.api.model.Tile here = state.playerTile();
            if (here != null && startTile != null && !here.equals(startTile)) {
                interrupted[0] = true;
                stop[0] = "player moved from " + startTile + " to " + here;
                return true;
            }
            if (stoppedProducing(lastChangeTick[0], STALL_TICKS)) {
                Player p = state.localPlayer();
                if (!hitAtStart && p != null && p.health() >= 0) {
                    // It stopped while the health bar shows: being attacked stopped it.
                    interrupted[0] = true;
                    stop[0] = "production stopped while the health bar shows (under attack?)";
                    return true;
                }
                stop[0] = (lateRefusal[0] != null ? lateRefusal[0] + "; " : "")
                        + "production stopped (idle, no new items for " + STALL_TICKS + " ticks)";
                return true;
            }
            return engine.clock().nanos() >= deadline;
        }, timeout.plusSeconds(1));
        int made = Math.max(0, count(producedItem) - base[0]);
        int per = perAction[0];
        String notes = (failedActions[0] > 0 ? "; " + failedActions[0] + " action(s) used materials without producing " + producedItem : "")
                + (unattributed[0] > 0 ? "; " + unattributed[0] + " " + producedItem + " appeared with nothing consumed (not counted)" : "");
        if (complete[0]) return new ProductionResult(ProductionResult.Outcome.COMPLETED, quantity, made, per, "", start);
        if (!ended || stop[0] == null) {
            // The timeout ran out. If production has visibly stopped by now (idle, nothing new for
            // a couple of ticks), classify it as stopped; only an active run is TIMED_OUT.
            if (stoppedProducing(lastChangeTick[0], 2)) {
                stop[0] = "production stopped (idle when the " + timeout.toMillis() + " ms timeout ran out)";
            } else {
                return new ProductionResult(ProductionResult.Outcome.TIMED_OUT, quantity, made, per,
                        "still producing when the " + timeout.toMillis() + " ms timeout ran out" + wrongItemHint(run, made, producedItem), start);
            }
        }
        if (interrupted[0]) return new ProductionResult(ProductionResult.Outcome.INTERRUPTED, quantity, made, per, stop[0] + notes, start);
        if (made <= 0) {
            return new ProductionResult(ProductionResult.Outcome.NOTHING_PRODUCED, quantity, 0, 0,
                    stop[0] + wrongItemHint(run, made, producedItem) + notes, start);
        }
        if (quantity == ALL) {
            // "Make all" is complete only when a material ran out; stopping with materials left is not.
            List<Item> inv = state.client().inventory();
            boolean exhausted = consumed.stream().anyMatch(n -> total(inv, n) == 0);
            if (exhausted) return new ProductionResult(ProductionResult.Outcome.COMPLETED, quantity, made, per, "", start);
            String left = consumed.stream().map(n -> n + " " + total(inv, n)).collect(java.util.stream.Collectors.joining(", "));
            return new ProductionResult(ProductionResult.Outcome.PARTIAL, quantity, made, per,
                    stop[0] + "; materials left: " + left + " (none ran out)" + notes, start);
        }
        String yieldNote = knownYield == 0 && increases[0] == 1 && made >= quantity
                ? "; per-action yield unconfirmed (inferred from a single increase of " + made
                        + "): if the game makes several at once, pass perAction to produce()"
                : "";
        return new ProductionResult(ProductionResult.Outcome.PARTIAL, quantity, made, per,
                stop[0] + "; " + (per > 0 ? made / per : 0) + " of " + quantity + " actions done" + yieldNote + notes, start);
    }

    /** Idle for 3+ ticks, no new item for {@code ticks}, and no production menu or amount prompt waiting. */
    /** Names (other than {@code product}) whose total went down from {@code before} to {@code after}. */
    private static java.util.Set<String> decreased(List<Item> before, List<Item> after, String product) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (Item i : before) {
            if (i.name().equalsIgnoreCase(product) || out.contains(i.name())) continue;
            if (total(after, i.name()) < total(before, i.name())) out.add(i.name());
        }
        return out;
    }

    private static long total(List<Item> items, String name) {
        long n = 0;
        for (Item i : items) if (i.name().equalsIgnoreCase(name)) n += i.quantity();
        return n;
    }

    private boolean stoppedProducing(int lastChangeTick, int ticks) {
        return state.client().tick() - lastChangeTick >= ticks && state.client().idleTicks() >= 3
                && !isOpen() && !dialogue.isInputOpen();
    }

    /** When nothing of {@code producedItem} appeared but the inventory did change, the name is probably wrong. */
    private String wrongItemHint(GameReaction run, int made, String producedItem) {
        if (made > 0) return "";
        boolean changed = !state.client().inventory().equals(run.baselineInventory());
        return changed ? "; the inventory changed but no '" + producedItem + "' appeared: check the produced item's name" : "";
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

    /** Straight from the client's snapshot (no cache invalidation in polling loops). */
    private int count(String name) {
        int n = 0;
        for (Item i : state.client().inventory()) if (i.name().equalsIgnoreCase(name)) n += i.quantity();
        return n;
    }

    private static String qty(int q) {
        return q == ALL ? "all" : Integer.toString(q);
    }

    /**
     * Detects that production started after a click: the inventory changed or an animation started.
     * The menu closing is <b>not</b> enough (the game also closes it to refuse); a refusal message
     * ("You need a Fletching level of 5...") fails immediately with the game's words.
     */
    private final class Progress {
        private final GameReaction baseline;

        Progress(int group) {
            this.baseline = GameReaction.capture(state);
        }

        ActionResult await(String what) {
            GameReaction.Observed[] seen = {null};
            boolean ok = Awaits.until(engine, () -> {
                GameReaction.Observed o = baseline.now();
                if (o.refused() || o.kind() == GameReaction.Kind.INVENTORY || o.kind() == GameReaction.Kind.ANIMATION) {
                    seen[0] = o;
                    return true;
                }
                return false;
            }, START_TIMEOUT);
            if (ok && seen[0].refused()) return ActionResult.notVerified(seen[0].detail(), what);
            if (ok) return ActionResult.verified(what + " -> " + seen[0].detail());
            String state = isOpen() ? "the interface is still open" : "the interface closed but nothing started";
            return ActionResult.notVerified("production did not start within " + START_TIMEOUT.toMillis() + " ms (" + state + ")", what);
        }
    }
}
