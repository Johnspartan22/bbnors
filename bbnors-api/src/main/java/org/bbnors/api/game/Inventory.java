package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.core.geom.Rect;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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

    private static final Duration REACTION_TIMEOUT = Duration.ofSeconds(3);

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
        if (cur.isPresent() && cur.get().slot() == item.slot()) return ActionResult.verified(item.name() + " already selected");
        if (hasSelection()) {
            ActionResult d = doDeselect();
            if (!d.verified()) return ActionResult.notAttempted("could not clear the current selection: " + d.reason());
        }
        if (!interactItem(item, "Use")) return ActionResult.rejected("'Use' not accepted on " + item.name() + " (slot " + item.slot() + ")");
        boolean ok = engine.waitUntil(() -> selected().map(i -> i.slot() == item.slot()).orElse(false))
                .timeout(Duration.ofMillis(1200)).poll(Duration.ofMillis(30)).test();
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
        boolean ok = engine.waitUntil(() -> !hasSelection()).timeout(Duration.ofMillis(1200)).poll(Duration.ofMillis(30)).test();
        return ok ? ActionResult.verified("selection cleared") : ActionResult.notVerified("still selected after clicking it", "clicked selected item");
    }

    /**
     * Uses {@code item} on another inventory item (tinderbox on logs, needle on leather...).
     * VERIFIED when the game reacts: inventory change, an interface or dialogue opening, a game
     * message, or the player starting to animate. The detail says which.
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
        Reaction before = new Reaction();
        ActionResult sel = doSelect(src.get());
        if (!sel.verified()) return sel.attempted() ? ActionResult.rejected("select failed: " + sel.reason()) : sel;
        Rect slot = state.client().layout().inventorySlot(dst.get().slot());
        if (slot == null) return ActionResult.notAttempted("inventory slot " + dst.get().slot() + " not visible");
        Rect aim = slot.inset(Math.min(6, slot.minSide() / 4));
        // While an item is selected the menu entry is "Use" with target "Tinderbox -> Logs".
        boolean ok = interactions.click(() -> aim, "Use", src.get().name() + " -> " + dst.get().name());
        state.invalidate();
        if (!ok) return ActionResult.rejected("'Use " + src.get().name() + " -> " + dst.get().name() + "' not accepted");
        return before.await("used " + src.get().name() + " on " + dst.get().name());
    }

    /** Uses {@code item} on a world object (ore on a furnace, logs on a fire...). VERIFIED when the game reacts. */
    public ActionResult useOnObject(String item, GameObject target) {
        return useOnEntity(item, false, target, "Inventory.useOnObject");
    }

    /** Uses {@code item} on an NPC. VERIFIED when the game reacts (often a dialogue opens). */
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
        Reaction before = new Reaction();
        ActionResult sel = doSelect(src.get());
        if (!sel.verified()) return sel.attempted() ? ActionResult.rejected("select failed: " + sel.reason()) : sel;
        boolean ok = interactions.click(() -> {
            Rect r = state.client().refresh(target).screenBounds();
            return r != null ? r : b;
        }, "Use", src.get().name() + " -> " + cur.name());
        state.invalidate();
        if (!ok) return ActionResult.rejected("'Use " + src.get().name() + " -> " + cur.name() + "' not accepted");
        return before.await("used " + src.get().name() + " on " + cur.name());
    }

    /** Examines the first {@code name} stack. VERIFIED with the examine text as detail. */
    public ActionResult examine(String name) {
        return actions().runResult("inventory", "Inventory.examine", "Examine " + name, null,
                () -> first(name).map(this::doExamine).orElseGet(() -> ActionResult.notAttempted("no '" + name + "' in inventory")), name);
    }

    public ActionResult examine(int id) {
        return actions().runResult("inventory", "Inventory.examine", "Examine item " + id, null,
                () -> first(id).map(this::doExamine).orElseGet(() -> ActionResult.notAttempted("no item " + id + " in inventory")), id);
    }

    /** Examine text of the first {@code name} stack, if the game answered. */
    public Optional<String> examineText(String name) {
        ActionResult r = examine(name);
        return r.verified() ? Optional.of(r.detail()) : Optional.empty();
    }

    private ActionResult doExamine(Item item) {
        long mark = lastChatSeq();
        if (!interactItem(item, "Examine")) return ActionResult.rejected("'Examine' not accepted on " + item.name());
        String[] text = {null};
        boolean ok = engine.waitUntil(() -> {
            for (ChatMessage m : state.client().chatMessages()) {
                if (m.seq() > mark && m.type() == ChatMessage.Type.GAME) {
                    text[0] = m.text();
                    return true;
                }
            }
            return false;
        }).timeout(REACTION_TIMEOUT).poll(Duration.ofMillis(50)).test();
        return ok ? ActionResult.verified(text[0]) : ActionResult.notVerified("no examine message within " + REACTION_TIMEOUT.toMillis() + " ms", "clicked Examine");
    }

    // ---------------------------------------------------------------- reaction detection

    private long lastChatSeq() {
        List<ChatMessage> m = state.client().chatMessages();
        return m.isEmpty() ? 0 : m.get(m.size() - 1).seq();
    }

    private static String name(Item i) {
        return i == null ? "<null>" : i.name();
    }

    /**
     * What the game looked like before a use-click; {@link #await} waits for any visible reaction.
     * Walking towards a target counts only once the walk is followed by something else, so a
     * long walk is not mistaken for the use having worked.
     */
    private final class Reaction {
        private final List<Item> items = items();
        private final Set<Integer> open = Set.copyOf(state.client().openInterfaces());
        private final long chat = lastChatSeq();

        ActionResult await(String what) {
            String[] seen = {null};
            boolean ok = engine.waitUntil(() -> {
                state.invalidate();
                if (!items().equals(items)) seen[0] = "inventory changed";
                else if (!newGroups().isEmpty()) seen[0] = "interface opened " + newGroups();   // closing one (e.g. by walking) is not a reaction
                else if (lastChatSeq() > chat) seen[0] = "game message: " + lastGameText();
                else if (animating()) seen[0] = "player animating";
                return seen[0] != null;
            }).timeout(REACTION_TIMEOUT).poll(Duration.ofMillis(50)).resetWhile(this::moving).test();
            return ok ? ActionResult.verified(what + " -> " + seen[0])
                    : ActionResult.notVerified("no reaction (inventory, interface, message or animation) within "
                            + REACTION_TIMEOUT.toMillis() + " ms", what);
        }

        private List<Integer> newGroups() {
            return state.client().openInterfaces().stream().filter(g -> !open.contains(g)).sorted().toList();
        }

        private String lastGameText() {
            List<ChatMessage> m = state.client().chatMessages();
            return m.isEmpty() ? "" : m.get(m.size() - 1).text();
        }

        private boolean animating() {
            Player p = state.localPlayer();
            return p != null && p.animation() != -1;
        }

        private boolean moving() {
            Player p = state.localPlayer();
            return p != null && p.moving();
        }
    }
}
