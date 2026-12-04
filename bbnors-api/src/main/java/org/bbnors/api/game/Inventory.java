package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Npc;
import org.bbnors.core.geom.Rect;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Inventory queries and actions. Item clicks are menu-aware via {@link Interactions}.
 *
 * <p><b>Important timing fact:</b> the inventory you read is the snapshot from the last game tick.
 * After you click "Bury" or "Drop", the item is still listed until the server processes the
 * click (next tick or two). That is why every action here has a {@code ...AndWait} variant, and
 * why {@link #dropAll} clicks each slot once and then waits, instead of clicking slot 0 again and
 * again (which the old version did).
 */
public final class Inventory {

    private final GameState state;
    private final Interactions interactions;
    private final InteractionEngine engine;

    private ActionTracker actions() {
        return interactions.actions();
    }

    public Inventory(GameState state, Interactions interactions, InteractionEngine engine) {
        this.state = state;
        this.interactions = interactions;
        this.engine = engine;
    }

    // ---------------------------------------------------------------- queries

    public List<Item> items() {
        return state.inventoryList();
    }

    public Optional<Item> first(String name) {
        return first(i -> i.name().equalsIgnoreCase(name));
    }

    public Optional<Item> first(int id) {
        return first(i -> i.id() == id);
    }

    public Optional<Item> first(Predicate<Item> filter) {
        return items().stream().filter(filter).findFirst();
    }

    /** All stacks matching any of {@code names}, in slot order. */
    public List<Item> all(String... names) {
        List<String> n = Arrays.stream(names).map(String::toLowerCase).toList();
        return items().stream().filter(i -> n.contains(i.name().toLowerCase())).toList();
    }

    public boolean contains(String name) {
        return first(name).isPresent();
    }

    public boolean contains(int id) {
        return first(id).isPresent();
    }

    public boolean containsAll(String... names) {
        return Arrays.stream(names).allMatch(this::contains);
    }

    public boolean containsAny(String... names) {
        return Arrays.stream(names).anyMatch(this::contains);
    }

    /** True if every item in the inventory is one of {@code names} (e.g. "only axe + logs"). */
    public boolean onlyContains(String... names) {
        List<String> n = Arrays.stream(names).map(String::toLowerCase).toList();
        return items().stream().allMatch(i -> n.contains(i.name().toLowerCase()));
    }

    /** Total quantity of {@code name} across stacks. */
    public int count(String name) {
        return items().stream().filter(i -> i.name().equalsIgnoreCase(name)).mapToInt(Item::quantity).sum();
    }

    public int count(int id) {
        return items().stream().filter(i -> i.id() == id).mapToInt(Item::quantity).sum();
    }

    /** First unnoted {@code name} stack (e.g. the ore you can actually smelt, not the note). */
    public Optional<Item> firstUnnoted(String name) {
        return first(i -> !i.noted() && i.name().equalsIgnoreCase(name));
    }

    /** First noted {@code name} stack. */
    public Optional<Item> firstNoted(String name) {
        return first(i -> i.noted() && i.name().equalsIgnoreCase(name));
    }

    /** Quantity of unnoted {@code name} ({@link #count(String)} counts notes too). */
    public int countUnnoted(String name) {
        return items().stream().filter(i -> !i.noted() && i.name().equalsIgnoreCase(name)).mapToInt(Item::quantity).sum();
    }

    /** Quantity of noted {@code name}. */
    public int countNoted(String name) {
        return items().stream().filter(i -> i.noted() && i.name().equalsIgnoreCase(name)).mapToInt(Item::quantity).sum();
    }

    /**
     * Whether {@code name} could be added without a free slot: a stackable item (or note) of the
     * same name and notedness is already in the inventory.
     */
    public boolean canStack(String name, boolean noted) {
        return items().stream().anyMatch(i -> i.stackable() && i.noted() == noted && i.name().equalsIgnoreCase(name));
    }

    public int usedSlots() {
        return items().size();
    }

    public int emptySlots() {
        return state.client().inventoryCapacity() - usedSlots();
    }

    public boolean isFull() {
        return emptySlots() <= 0;
    }

    public boolean isEmpty() {
        return items().isEmpty();
    }

    // ---------------------------------------------------------------- actions

    /** Clicks {@code action} on the first {@code name} stack. Returns once the click is done (does not wait for the game). */
    public boolean interact(String name, String action) {
        return actions().run("inventory", "Inventory.interact", action + " " + name, null, false,
                () -> interactByName(name, action), name, action);
    }

    private boolean interactByName(String name, String action) {
        Optional<Item> item = first(name);
        if (item.isEmpty()) {
            actions().reason("no '" + name + "' in inventory");
            return false;
        }
        return interactItem(item.get(), action);
    }

    /** Clicks {@code action} on a specific stack (slot). */
    public boolean interact(Item item, String action) {
        return actions().run("inventory", "Inventory.interact", action + " " + (item == null ? "<null>" : item.name() + " (slot " + item.slot() + ")"),
                null, false, () -> interactItem(item, action), item, action);
    }

    private boolean interactItem(Item item, String action) {
        // "Use" and "Examine" are added by the client to every item; they are not in the item's own action list.
        boolean builtIn = action.equalsIgnoreCase("Use") || action.equalsIgnoreCase("Examine");
        if (item == null) {
            actions().reason("item is null");
            return false;
        }
        if (!builtIn && !item.hasAction(action)) {
            actions().reason("'" + item.name() + "' has no action '" + action + "' (has " + item.actions() + ")");
            return false;
        }
        Rect slot = state.client().layout().inventorySlot(item.slot());
        if (slot == null) {
            actions().reason("inventory slot " + item.slot() + " not visible (inventory tab closed?)");
            return false;
        }
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        boolean ok = interactions.click(() -> aim, action, item.name());
        state.invalidate();
        return ok;
    }

    /**
     * Clicks {@code action} on {@code name} and waits until the inventory actually changes
     * (item consumed, moved, equipped...). Use for Bury, Eat, Drink, Wield, Drop.
     */
    public boolean interactAndWait(String name, String action, Duration timeout) {
        return actions().run("inventory", "Inventory.interactAndWait", action + " " + name + " (wait for change)", null, true,
                () -> interactAndWaitImpl(name, action, timeout), name, action, timeout);
    }

    private boolean interactAndWaitImpl(String name, String action, Duration timeout) {
        List<Item> before = items();
        int countBefore = count(name);
        if (!interact(name, action)) {
            return false;
        }
        boolean changed = waitForChange(before, timeout);
        actions().result(name + " " + countBefore + " -> " + count(name));
        if (!changed) actions().reason("inventory did not change within " + timeout.toMillis() + " ms");
        return changed;
    }

    /** Waits until the inventory differs from {@code before}. */
    public boolean waitForChange(List<Item> before, Duration timeout) {
        return engine.waitUntil(() -> {
                    state.invalidate();
                    return !items().equals(before);
                })
                .timeout(timeout).poll(Duration.ofMillis(50)).test();
    }

    /** "Use" {@code item} on another inventory item (e.g. tinderbox on logs, knife on logs). */
    public boolean use(String item, String onItem) {
        return actions().run("inventory", "Inventory.use", "Use " + item + " -> " + onItem, null, false,
                () -> useImpl(item, onItem), item, onItem);
    }

    private boolean useImpl(String item, String onItem) {
        Optional<Item> src = first(item);
        Optional<Item> dst = first(i -> i.name().equalsIgnoreCase(onItem) && (src.isEmpty() || i.slot() != src.get().slot()));
        if (src.isEmpty() || dst.isEmpty() || !interact(src.get(), "Use")) {
            return false;
        }
        Rect slot = state.client().layout().inventorySlot(dst.get().slot());
        if (slot == null) {
            return false;
        }
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        // While an item is selected the menu entry is "Use" with target "Bones -> Altar".
        boolean ok = interactions.click(() -> aim, "Use", src.get().name() + " -> " + dst.get().name());
        state.invalidate();
        return ok;
    }

    /** "Use" {@code item} on a world entity (e.g. bones on an altar, ore on a furnace). */
    public boolean useOn(String item, Entity target) {
        return actions().run("inventory", "Inventory.useOn", "Use " + item + " -> " + (target == null ? "<null>" : target.name()),
                target, false, () -> useOnImpl(item, target), item, target);
    }

    private boolean useOnImpl(String item, Entity target) {
        Optional<Item> src = first(item);
        if (src.isEmpty() || target == null || !interact(src.get(), "Use")) {
            return false;
        }
        Entity cur = state.client().refresh(target);
        Rect b = cur.screenBounds();
        if (b == null) {
            return false;
        }
        boolean ok = interactions.click(() -> {
            Rect r = state.client().refresh(target).screenBounds();
            return r != null ? r : b;
        }, "Use", src.get().name() + " -> " + cur.name());
        state.invalidate();
        return ok;
    }

    public boolean drop(String name) {
        return interact(name, "Drop");
    }

    /**
     * Drops every {@code name} stack: clicks each slot once (in slot order, like a player would),
     * then waits for the server to remove them. Repeats up to 3 passes for missed clicks.
     *
     * @return number of drop clicks performed
     */
    public int dropAll(String... names) {
        int[] clicks = new int[1];
        actions().run("inventory", "Inventory.dropAll", "Drop all " + String.join(", ", names), null, true, () -> {
            clicks[0] = dropAllImpl(names);
            boolean gone = all(names).isEmpty();
            actions().result(clicks[0] + " drop clicks, " + (gone ? "none left" : all(names).size() + " stacks left"));
            if (!gone) actions().reason("still in inventory after 3 passes");
            return gone;
        }, (Object) names);
        return clicks[0];
    }

    private int dropAllImpl(String... names) {
        int clicks = 0;
        for (int pass = 0; pass < 3; pass++) {
            List<Item> targets = new ArrayList<>(all(names));
            if (targets.isEmpty()) {
                break;
            }
            List<Item> before = items();
            for (Item it : targets) {
                if (interact(it, "Drop")) {
                    clicks++;
                }
            }
            waitForChange(before, Duration.ofSeconds(2));
            engine.waitUntil(() -> {
                state.invalidate();
                return all(names).isEmpty();
            }).timeout(Duration.ofMillis(1500)).poll(Duration.ofMillis(100)).test();
        }
        return clicks;
    }

    /** Drops everything except {@code keep} (e.g. keep the axe, drop logs). */
    public int dropAllExcept(String... keep) {
        List<String> k = Arrays.stream(keep).map(String::toLowerCase).toList();
        String[] drop = items().stream().map(Item::name).filter(n -> !k.contains(n.toLowerCase()))
                .distinct().toArray(String[]::new);
        return drop.length == 0 ? 0 : dropAll(drop);
    }

    // ================================================================ added 2026-12-02: selection, use-on, examine
    //
    // These return an ActionResult: attempted / accepted (the client took the click) / verified
    // (a state change was observed). The older boolean methods above are unchanged.
    // Phase 3: reactions are judged by GameReaction (game messages only, refusals fail, an animation
    // must start, walking extends the wait only up to a cap); slots are re-checked right before each
    // click; a stop request cancels instead of continuing; a leftover selection is cleared.
    // Phase 4 review: use-on passes its items / target as the reaction's subject, so an unrelated
    // game message, inventory change or block animation no longer verifies it.

    private static final Duration REACTION_TIMEOUT = Duration.ofSeconds(3);
    /** Longest a use-on waits while the player walks to its target. */
    private static final Duration WALK_CAP = Duration.ofSeconds(20);
    private static final Duration SELECT_TIMEOUT = Duration.ofMillis(1200);

    /** The item currently selected with "Use", read live (empty if none, or a spell is selected). */
    public Optional<Item> selected() {
        return state.client().selectedItem();
    }

    /** True while an item or spell is selected: the next click will "use" it. */
    public boolean hasSelection() {
        return state.client().selectionActive();
    }

    public boolean isSelected(String name) {
        return selected().map(i -> i.name().equalsIgnoreCase(name)).orElse(false);
    }

    public boolean isSelected(int id) {
        return selected().map(i -> i.id() == id).orElse(false);
    }

    /** Selects the first {@code name} stack with "Use". VERIFIED once the client shows it selected. */
    public ActionResult select(String name) {
        return actions().runResult("inventory", "Inventory.select", "Select " + name, null,
                () -> first(name).map(this::doSelect).orElseGet(() -> ActionResult.notAttempted("no '" + name + "' in inventory")), name);
    }

    public ActionResult select(int id) {
        return actions().runResult("inventory", "Inventory.select", "Select item " + id, null,
                () -> first(id).map(this::doSelect).orElseGet(() -> ActionResult.notAttempted("no item " + id + " in inventory")), id);
    }

    public ActionResult select(Item item) {
        return actions().runResult("inventory", "Inventory.select", "Select " + (item == null ? "<null>" : item.name() + " (slot " + item.slot() + ")"),
                null, () -> doSelect(item), item);
    }

    private ActionResult doSelect(Item item) {
        if (item == null) return ActionResult.notAttempted("item is null");
        Optional<Item> cur = selected();
        if (cur.isPresent() && cur.get().slot() == item.slot() && cur.get().id() == item.id()) {
            return ActionResult.verified(item.name() + " already selected");
        }
        if (hasSelection()) {
            ActionResult d = doDeselect();
            if (!d.verified()) return ActionResult.notAttempted("could not clear the current selection: " + d.reason());
        }
        Optional<Item> live = stillInSlot(item);
        if (live.isEmpty()) return ActionResult.notAttempted(item.name() + " is no longer in slot " + item.slot() + " (inventory changed)");
        if (!interactItem(live.get(), "Use")) return ActionResult.rejected("'Use' not accepted on " + item.name() + " (slot " + item.slot() + ")");
        boolean ok = Awaits.until(engine, () -> selected().map(i -> i.slot() == item.slot()).orElse(false), SELECT_TIMEOUT, Duration.ofMillis(30));
        return ok ? ActionResult.verified(item.name() + " selected (slot " + item.slot() + ")")
                : ActionResult.notVerified("client does not show " + item.name() + " as selected", "clicked Use");
    }

    /** Clears the "Use" selection by clicking the selected item again. VERIFIED once nothing is selected. */
    public ActionResult deselect() {
        return actions().runResult("inventory", "Inventory.deselect", "Deselect", null, this::doDeselect);
    }

    private ActionResult doDeselect() {
        if (!hasSelection()) return ActionResult.verified("nothing selected");
        Optional<Item> sel = selected();
        if (sel.isEmpty()) return ActionResult.notAttempted("a spell (not an item) is selected");
        Rect slot = state.client().layout().inventorySlot(sel.get().slot());
        if (slot == null) return ActionResult.notAttempted("selected item's slot is not visible (inventory tab closed?)");
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        interactions.leftClick(() -> aim);
        boolean ok = Awaits.until(engine, () -> !hasSelection(), SELECT_TIMEOUT, Duration.ofMillis(30));
        return ok ? ActionResult.verified("selection cleared") : ActionResult.notVerified("still selected after clicking it", "clicked selected item");
    }

    /**
     * Uses {@code item} on another inventory item (tinderbox on logs, needle on leather...).
     * VERIFIED when the game reacts to <i>this</i> use: a change to the two items' slots or
     * counts, an interface or dialogue opening (not the level-up box), a game message naming one
     * of them, or an animation starting while not being hit. NOT_VERIFIED when it refuses
     * ("Nothing interesting happens.", "You need...") or does nothing; unrelated evidence seen in
     * the meantime is listed in the reason. The detail says what was observed.
     */
    public ActionResult useOnItem(String item, String target) {
        return actions().runResult("inventory", "Inventory.useOnItem", "Use " + item + " -> " + target, null,
                () -> doUseOnItem(first(item), src -> first(i -> i.name().equalsIgnoreCase(target) && i.slot() != src.slot()), item, target),
                item, target);
    }

    public ActionResult useOnItem(int itemId, int targetId) {
        return actions().runResult("inventory", "Inventory.useOnItem", "Use item " + itemId + " -> item " + targetId, null,
                () -> doUseOnItem(first(itemId), src -> first(i -> i.id() == targetId && i.slot() != src.slot()), "item " + itemId, "item " + targetId),
                itemId, targetId);
    }

    public ActionResult useOnItem(Item item, Item target) {
        return actions().runResult("inventory", "Inventory.useOnItem", "Use " + name(item) + " -> " + name(target), null,
                () -> doUseOnItem(Optional.ofNullable(item), src -> Optional.ofNullable(target), name(item), name(target)), item, target);
    }

    private ActionResult doUseOnItem(Optional<Item> src, java.util.function.Function<Item, Optional<Item>> dstFor, String srcName, String dstName) {
        if (src.isEmpty()) return ActionResult.notAttempted("no '" + srcName + "' in inventory");
        Optional<Item> dst = dstFor.apply(src.get());
        if (dst.isEmpty()) return ActionResult.notAttempted("no '" + dstName + "' in inventory to use it on");
        ActionResult sel = doSelect(src.get());
        if (!sel.verified()) return sel.attempted() ? ActionResult.rejected("select failed: " + sel.reason()) : sel;
        Optional<Item> target = stillInSlot(dst.get());
        if (target.isEmpty()) return finish(ActionResult.notAttempted(dstName + " is no longer in slot " + dst.get().slot()));
        Rect slot = state.client().layout().inventorySlot(target.get().slot());
        if (slot == null) return finish(ActionResult.notAttempted("inventory slot " + target.get().slot() + " not visible"));
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        GameReaction before = GameReaction.capture(state, GameReaction.Subject.of(
                List.of(src.get().name(), target.get().name()), java.util.Set.of(src.get().slot(), target.get().slot())));
        // While an item is selected the menu entry is "Use" with target "Tinderbox -> Logs".
        boolean ok = interactions.click(() -> aim, "Use", src.get().name() + " -> " + target.get().name(), before::markClick);
        state.invalidate();
        if (!ok) return finish(ActionResult.rejected("'Use " + src.get().name() + " -> " + target.get().name() + "' not accepted"));
        return finish(judge(before.await(engine, REACTION_TIMEOUT, REACTION_TIMEOUT), REACTION_TIMEOUT,
                "used " + src.get().name() + " on " + target.get().name()));
    }

    /** Uses {@code item} on a world object (ore on a furnace, logs on a fire...). Verified as for {@link #useOnItem(String, String)}. */
    public ActionResult useOnObject(String item, GameObject target) {
        return useOnEntity(item, false, target, "Inventory.useOnObject");
    }

    /** Uses {@code item} on an NPC. Verified as for {@link #useOnItem(String, String)} (often a dialogue opens). */
    public ActionResult useOnNpc(String item, Npc target) {
        return useOnEntity(item, false, target, "Inventory.useOnNpc");
    }

    /** Uses the noted (or unnoted) {@code item} on an NPC, e.g. notes on a note exchanger. */
    public ActionResult useOnNpc(String item, boolean noted, Npc target) {
        return useOnEntity(item, noted, target, "Inventory.useOnNpc");
    }

    /** Uses item {@code itemId} on any entity. */
    public ActionResult useOn(int itemId, Entity target) {
        return actions().runResult("inventory", "Inventory.useOn", "Use item " + itemId + " -> " + (target == null ? "<null>" : target.name()),
                target, () -> doUseOnEntity(first(itemId), "item " + itemId, target), itemId, target);
    }

    private ActionResult useOnEntity(String item, boolean noted, Entity target, String method) {
        return actions().runResult("inventory", method, "Use " + (noted ? "noted " : "") + item + " -> " + (target == null ? "<null>" : target.name()),
                target, () -> doUseOnEntity(first(i -> i.noted() == noted && i.name().equalsIgnoreCase(item)), (noted ? "noted " : "") + item, target),
                item, noted, target);
    }

    private ActionResult doUseOnEntity(Optional<Item> src, String srcName, Entity target) {
        if (src.isEmpty()) return ActionResult.notAttempted("no '" + srcName + "' in inventory");
        if (target == null) return ActionResult.notAttempted("target is null (nothing found?)");
        Entity cur = state.client().refresh(target);
        if (!cur.valid()) return ActionResult.notAttempted("target no longer exists");
        Rect b = cur.screenBounds();
        if (b == null) return ActionResult.notAttempted("'" + cur.name() + "' is not on screen");
        ActionResult sel = doSelect(src.get());
        if (!sel.verified()) return sel.attempted() ? ActionResult.rejected("select failed: " + sel.reason()) : sel;
        GameReaction before = GameReaction.capture(state, GameReaction.Subject.of(
                List.of(src.get().name(), cur.name()), java.util.Set.of(src.get().slot())));
        boolean ok = interactions.click(() -> {
            Rect r = state.client().refresh(target).screenBounds();
            return r != null ? r : b;
        }, "Use", src.get().name() + " -> " + cur.name(), before::markClick);
        state.invalidate();
        if (!ok) return finish(ActionResult.rejected("'Use " + src.get().name() + " -> " + cur.name() + "' not accepted"));
        return finish(judge(before.await(engine, REACTION_TIMEOUT, WALK_CAP), WALK_CAP, "used " + src.get().name() + " on " + cur.name()));
    }

    /**
     * Examines the first {@code name} stack. VERIFIED with the examine text as detail, when the
     * client marks examine answers ({@link org.bbnors.api.model.GameClient#marksExamineMessages()}):
     * other game messages arriving meanwhile are skipped. A client that cannot mark them gets
     * ACCEPTED with the first new game message as an <i>unconfirmed</i> detail: it may be unrelated
     * (Phase 4.1).
     */
    public ActionResult examine(String name) {
        return actions().runResult("inventory", "Inventory.examine", "Examine " + name, null,
                () -> first(name).map(this::doExamine).orElseGet(() -> ActionResult.notAttempted("no '" + name + "' in inventory")), name);
    }

    public ActionResult examine(int id) {
        return actions().runResult("inventory", "Inventory.examine", "Examine item " + id, null,
                () -> first(id).map(this::doExamine).orElseGet(() -> ActionResult.notAttempted("no item " + id + " in inventory")), id);
    }

    /** Examine text of the first {@code name} stack, if the game answered and it is known to be the examine answer. */
    public Optional<String> examineText(String name) {
        ActionResult r = examine(name);
        return r.verified() ? Optional.of(r.detail()) : Optional.empty();
    }

    private ActionResult doExamine(Item item) {
        long mark = GameReaction.lastSeq(state.client().chatMessages());
        if (!interactItem(item, "Examine")) return ActionResult.rejected("'Examine' not accepted on " + item.name());
        boolean marks = state.client().marksExamineMessages();
        String[] text = {null};
        List<String> skipped = new java.util.ArrayList<>();
        boolean ok = Awaits.until(engine, () -> {
            for (ChatMessage m : state.client().chatMessages()) {
                if (m.seq() <= mark || m.type() != ChatMessage.Type.GAME) continue;
                if (!marks || state.client().isExamineMessage(m)) {
                    text[0] = m.text();
                    return true;
                }
                if (!skipped.contains(m.text()) && skipped.size() < 5) skipped.add(m.text());
            }
            return false;
        }, REACTION_TIMEOUT);
        String also = skipped.isEmpty() ? "" : "; skipped other game messages: " + skipped;
        if (!ok) return ActionResult.notVerified("no examine message within " + REACTION_TIMEOUT.toMillis() + " ms" + also, "clicked Examine");
        if (marks) return ActionResult.verified(text[0]);
        return new ActionResult(ActionResult.Status.ACCEPTED, "this client cannot tell examine answers from other game messages:"
                + " the text may be unrelated", text[0]);
    }

    // ---------------------------------------------------------------- helpers

    /** The item in {@code item}'s slot right now, if it is still the same item (snapshots go stale). */
    private Optional<Item> stillInSlot(Item item) {
        for (Item i : state.client().inventory()) {
            if (i.slot() == item.slot() && i.id() == item.id()) return Optional.of(i);
        }
        return Optional.empty();
    }

    /**
     * Proof (the items used changed, an interface opened) is VERIFIED; a refusal or silence is
     * NOT_VERIFIED; evidence that the game answered without proof of the result (a message naming
     * the items, an animation) is ACCEPTED: the click landed, the outcome is unknown (Phase 4.1).
     */
    private static ActionResult judge(GameReaction.Waited w, Duration walkCap, String what) {
        GameReaction.Observed o = w.observed();
        if (o.refused()) return ActionResult.notVerified(o.detail(), what);
        if (o.proof()) return ActionResult.verified(what + " -> " + o.detail());
        if (o.evidenceOnly()) return new ActionResult(ActionResult.Status.ACCEPTED, w.noProofReason(), what + " -> " + o.detail());
        return ActionResult.notVerified(w.noReactionReason(REACTION_TIMEOUT, walkCap), what);
    }

    /** A use click normally consumes the selection; if one is still active, clear it so the next click is not a "use". */
    private ActionResult finish(ActionResult r) {
        if (hasSelection() && selected().isPresent()) {
            ActionResult d = doDeselect();
            String note = d.verified() ? " (leftover selection cleared)" : " (leftover selection could NOT be cleared: " + d.reason() + ")";
            return new ActionResult(r.status(), r.reason(), r.detail() + note);
        }
        return r;
    }

    private static String name(Item i) {
        return i == null ? "<null>" : i.name();
    }
}
