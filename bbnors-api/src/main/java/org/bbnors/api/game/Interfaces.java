package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.model.KnownComponent;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.core.geom.Rect;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Generic access to any game interface: what is open, every component of it, and clicking.
 * Works for interfaces nobody has written code for: inspect them with {@link #tree(int)} /
 * {@link InterfaceTree#dump()}, then find components with a {@link WidgetQuery}.
 * <pre>{@code
 *   if (ctx.interfaces().isOpen(KnownInterface.TANNING)) {
 *       ctx.interfaces().query(KnownInterface.TANNING).label("Hard leather").clickable().first()
 *          .ifPresent(w -> ctx.interfaces().click(w, "Tan All"));
 *   }
 *   ctx.log().info(ctx.interfaces().tree(300).map(InterfaceTree::dump).orElse("shop not open"));
 * }</pre>
 */
public final class Interfaces {

    private final GameState state;
    private final Interactions interactions;
    private final InteractionEngine engine;

    public Interfaces(GameState state, Interactions interactions, InteractionEngine engine) {
        this.state = state;
        this.interactions = interactions;
        this.engine = engine;
    }

    private ActionTracker actions() {
        return interactions.actions();
    }

    // ---------------------------------------------------------------- what is open

    /** Group ids of every loaded interface, sorted. */
    public Set<Integer> open() {
        Set<Integer> s = state.client().openInterfaces();
        return s == null ? Set.of() : new TreeSet<>(s);
    }

    public boolean isOpen(int group) {
        return group >= 0 && state.client().openInterfaces().contains(group);
    }

    public boolean isOpen(KnownInterface kind) {
        return isOpen(group(kind));
    }

    /** This backend's group id for {@code kind}, or -1. */
    public int group(KnownInterface kind) {
        return state.client().knownGroup(kind);
    }

    /** This backend's packed component id for {@code component}, or -1. */
    public int component(KnownComponent component) {
        return state.client().knownComponent(component);
    }

    // ---------------------------------------------------------------- reading

    /** Every component of {@code group} (one client-thread read). Empty if not open. */
    public Optional<InterfaceTree> tree(int group) {
        if (group < 0) return Optional.empty();
        return state.client().interfaceTree(group);
    }

    public Optional<InterfaceTree> tree(KnownInterface kind) {
        return tree(group(kind));
    }

    /** The component for {@code component} as currently laid out, if its interface is open. */
    public Optional<WidgetNode> get(KnownComponent component) {
        int id = component(component);
        if (id < 0 || !isOpen(id >>> 16)) return Optional.empty();
        return state.client().component(id);
    }

    /** One component (with its children) by packed id, if its interface is open. */
    public Optional<WidgetNode> get(int packedId) {
        if (packedId < 0 || !isOpen(packedId >>> 16)) return Optional.empty();
        return state.client().component(packedId);
    }

    /** Query over one group (empty query if it is not open). */
    public WidgetQuery query(int group) {
        return new WidgetQuery(tree(group).map(List::of).orElse(List.of()));
    }

    public WidgetQuery query(KnownInterface kind) {
        return query(group(kind));
    }

    /**
     * Query over every open interface. Reads each open tree, so prefer {@link #query(int)} when
     * you know the group; use this to discover where something is.
     */
    public WidgetQuery queryOpen() {
        List<InterfaceTree> trees = new ArrayList<>();
        for (int g : open()) tree(g).ifPresent(trees::add);
        return new WidgetQuery(trees);
    }

    // ---------------------------------------------------------------- clicking

    /**
     * Clicks {@code action} on {@code node} (menu-aware: left-click if it is the hover action,
     * else right-click and pick it). {@code action == null} left-clicks without checking the menu
     * (for buttons with no listed actions). The result is ACCEPTED, not VERIFIED: use
     * {@link #clickAndWait} or a {@link Condition} to verify what the click should cause.
     */
    public ActionResult click(WidgetNode node, String action) {
        String label = (action == null ? "Click" : action) + " " + (node == null ? "<null>" : node.address());
        return actions().runResult("interface", "Interfaces.click", label, null, () -> doClick(node, action), node, action);
    }

    /** Clicks, then waits for {@code expected}: VERIFIED if it holds within {@code timeout}. */
    public ActionResult clickAndWait(WidgetNode node, String action, Condition expected, Duration timeout) {
        String label = (action == null ? "Click" : action) + " " + (node == null ? "<null>" : node.address()) + " until " + expected;
        return actions().runResult("interface", "Interfaces.clickAndWait", label, null, () -> {
            ActionResult r = doClick(node, action);
            if (!r.accepted()) return r;
            WaitResult w = Conditions.await(engine, expected, timeout);
            return w.met() ? ActionResult.verified(expected.description()) : ActionResult.notVerified(w.reason(), r.detail());
        }, node, action, timeout);
    }

    /** Finds the first visible component in {@code group} whose label is {@code label} and clicks {@code action} on it. */
    public ActionResult click(int group, String label, String action) {
        return actions().runResult("interface", "Interfaces.click", (action == null ? "Click" : action) + " '" + label + "' in " + group, null, () -> {
            if (!isOpen(group)) return ActionResult.notAttempted("interface " + group + " is not open");
            Optional<WidgetNode> n = query(group).label(label).visible().first();
            if (n.isEmpty()) {
                return ActionResult.notAttempted("no visible '" + label + "' in interface " + group
                        + " (labels: " + query(group).visible().clickable().labels() + ")");
            }
            return doClick(n.get(), action);
        }, group, label, action);
    }

    ActionResult doClick(WidgetNode node, String action) {
        if (node == null) return ActionResult.notAttempted("component is null (not found?)");
        if (!isOpen(node.group())) return ActionResult.notAttempted("interface " + node.group() + " is not open");
        if (!node.visible()) return ActionResult.notAttempted(node.address() + " is hidden or not laid out");
        if (action != null && !node.actions().isEmpty() && !node.hasAction(action)) {
            return ActionResult.notAttempted(node.address() + " has no action '" + action + "' (has " + node.actions() + ")");
        }
        Rect b = node.bounds();
        Rect aim = b.inset(Math.min(3, b.minSide() / 4));
        if (action == null || node.actions().isEmpty()) {
            interactions.leftClick(() -> aim);
            state.invalidate();
            return ActionResult.accepted("left-click " + node.address());
        }
        String target = WidgetNode.plain(node.name());
        boolean ok = interactions.click(() -> aim, action, target.isEmpty() ? null : target);
        state.invalidate();
        return ok ? ActionResult.accepted(action + " on " + node.address()) : ActionResult.rejected("'" + action + "' not accepted on " + node.address());
    }

    // ---------------------------------------------------------------- waiting

    public WaitResult waitOpen(int group, Duration timeout) {
        return Conditions.await(engine, Condition.of("interface " + group + " open", () -> isOpen(group)), timeout);
    }

    public WaitResult waitOpen(KnownInterface kind, Duration timeout) {
        return Conditions.await(engine, Condition.of(kind + " open", () -> isOpen(kind)), timeout);
    }

    public WaitResult waitClosed(int group, Duration timeout) {
        return Conditions.await(engine, Condition.of("interface " + group + " closed", () -> !isOpen(group)), timeout);
    }

    public WaitResult waitClosed(KnownInterface kind, Duration timeout) {
        return Conditions.await(engine, Condition.of(kind + " closed", () -> !isOpen(kind)), timeout);
    }

    /** Waits until any interface not in {@code before} opens; returns its group, or -1. */
    public int waitForNewInterface(Set<Integer> before, Duration timeout) {
        int[] found = {-1};
        Conditions.await(engine, Condition.of("a new interface opens", () -> {
            for (int g : state.client().openInterfaces()) {
                if (!before.contains(g)) {
                    found[0] = g;
                    return true;
                }
            }
            return false;
        }), timeout);
        return found[0];
    }
}
