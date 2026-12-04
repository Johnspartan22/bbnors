package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.game.InventorySnapshot.InventoryDelta;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Reusable NPC service flows (trading, note exchange, shops, tanning, any dialogue-driven
 * service) with <b>transaction verification</b>: the inventory is snapshotted before and after,
 * and the flow succeeds only when the expected change is observed.
 * <pre>{@code
 *   NpcService.Result r = ctx.services().flow("Unnote iron ore")
 *       .requireFreeSlots(5)
 *       .requireItem("Coins", 25)
 *       .useItemOn("Iron ore", true, "Phials")     // noted ore on the NPC
 *       .selectOption("Exchange 5")                   // waits for the options, then picks
 *       .expectGain("Iron ore", false, 5)             // 5 unnoted ore
 *       .expectLoss("Iron ore", true, 5)              // 5 notes gone
 *       .run(Duration.ofSeconds(10));
 *   if (!r.success()) ctx.log().warn(r.reason());     // e.g. "game: You don't have enough coins."
 * }</pre>
 * Steps run in order and stop at the first that fails. Game messages that usually mean failure
 * ("not enough", "inventory space", "you need"...) end the wait early with that message as the
 * reason. Every flow and step is tracked by {@link ActionTracker}.
 */
public final class NpcService {

    /** Fragments of game messages that mean a service refused (same list as {@link Chat#REFUSAL_HINTS}). */
    public static final List<String> FAILURE_MESSAGES = Chat.REFUSAL_HINTS;

    /** Ticks a changed-but-incomplete inventory must stay unchanged before a flow is called partial. */
    private static final int STABLE_TICKS = 3;

    private final GameState state;
    private final Inventory inventory;
    private final Interfaces interfaces;
    private final Dialogue dialogue;
    private final Production production;
    private final Interactions interactions;
    private final Chat chat;
    private final InteractionEngine engine;
    private final ActionTracker actions;

    public NpcService(GameState state, Inventory inventory, Interfaces interfaces, Dialogue dialogue, Production production,
                      Interactions interactions, Chat chat, InteractionEngine engine) {
        this.state = state;
        this.inventory = inventory;
        this.interfaces = interfaces;
        this.dialogue = dialogue;
        this.production = production;
        this.interactions = interactions;
        this.chat = chat;
        this.engine = engine;
        this.actions = interactions.actions();
    }

    /** Current inventory as a snapshot. */
    public InventorySnapshot snapshot() {
        state.invalidate();
        return InventorySnapshot.of(state.inventoryList(), state.client().inventoryCapacity());
    }

    /** Starts describing a flow. Nothing happens until {@link Flow#run}. */
    public Flow flow(String name) {
        return new Flow(name);
    }

    // ================================================================ result

    /**
     * @param success   the expected inventory change was observed
     * @param reason    why not (first failed step, a refusal message, or a timeout); empty on success
     * @param delta     inventory change between the start and the end of the flow
     * @param steps     result of each step that ran, in order
     * @param messages  game messages received during the flow
     */
    public record Result(boolean success, String reason, InventoryDelta delta, List<StepResult> steps, List<ChatMessage> messages) {
        public Result {
            steps = List.copyOf(steps);
            messages = List.copyOf(messages);
        }

        /** Failed, but the inventory did change: some of the transaction happened (e.g. 3 of 5 notes exchanged). */
        public boolean partial() {
            return !success && !delta.isEmpty();
        }

        @Override
        public String toString() {
            return (success ? "OK " : (partial() ? "PARTIAL: " : "FAILED: ") + reason + " ") + delta;
        }
    }

    public record StepResult(String step, ActionResult result) {
        @Override
        public String toString() {
            return step + ": " + result;
        }
    }

    /** A named, verifiable expectation about the inventory change. */
    public record Expectation(String description, Predicate<InventoryDelta> test) { }

    /**
     * What an NPC is expected to open when clicked, for {@link Flow#interact(String, String, Expect)}.
     * Plain groups of known interfaces, nothing more: {@code OTHER} accepts any newly opened
     * interface except the level-up box (the pre-4.1 behaviour, now an explicit choice).
     */
    public enum Expect {
        DIALOGUE(KnownInterface.DIALOGUE_NPC, KnownInterface.DIALOGUE_PLAYER, KnownInterface.DIALOGUE_OPTIONS,
                KnownInterface.DIALOGUE_SPRITE, KnownInterface.DIALOGUE_DOUBLE_SPRITE, KnownInterface.DIALOGUE_MESSAGE),
        SHOP(KnownInterface.SHOP),
        BANK(KnownInterface.BANK),
        PRODUCTION(KnownInterface.MAKE_X, KnownInterface.SMITHING, KnownInterface.TANNING),
        OTHER();

        private final List<KnownInterface> kinds;

        Expect(KnownInterface... kinds) {
            this.kinds = List.of(kinds);
        }

        /** The known interfaces in this category (empty for OTHER: any interface). */
        public List<KnownInterface> kinds() {
            return kinds;
        }
    }

    private static Expect inferredExpect(String action) {
        if (action == null) return null;
        return switch (action.toLowerCase(java.util.Locale.ROOT)) {
            case "talk-to" -> Expect.DIALOGUE;
            case "bank" -> Expect.BANK;
            default -> null;
        };
    }

    private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(8);
    private static final Duration ANSWER_WALK_CAP = Duration.ofSeconds(20);

    /**
     * Clicks {@code action} on {@code npc} and judges the answer. Evidence (any interface opening)
     * and proof (the expected kind of interface opening) are kept apart: see {@link Expect}.
     */
    private ActionResult answer(String npcName, String action, Npc npc, Expect expect) {
        GameReaction before = GameReaction.capture(state);
        Set<Integer> wanted = new java.util.HashSet<>();
        if (expect != null) for (KnownInterface k : expect.kinds()) wanted.add(state.client().knownGroup(k));
        String[] dialogueAtClick = {null};
        Runnable mark = () -> {
            before.markClick();
            dialogueAtClick[0] = expect == Expect.DIALOGUE && dialogue.isOpen() ? dialogue.state().signature() : null;
        };
        if (!interactions.interact(npc, action, mark)) return ActionResult.rejected("'" + action + "' on " + npcName + " not accepted");
        String[] proof = {null};
        GameReaction.Observed[] refusal = {null};
        List<Integer> evidence = new ArrayList<>();
        long start = engine.clock().nanos();
        long[] windowEnd = {start + ANSWER_TIMEOUT.toNanos()};
        long capEnd = start + ANSWER_WALK_CAP.toNanos();
        Awaits.until(engine, () -> {
            long t = engine.clock().nanos();
            GameReaction.Observed o = before.now();   // also folds the click's own tick into the baseline
            if (o.refused()) {
                refusal[0] = o;
                return true;
            }
            // Always look at the interfaces: now() ranks an inventory change above an interface, so
            // asking only when it reports INTERFACE let any inventory change hide the answer (Phase 4.2).
            List<Integer> opened = before.newGroups();
            int levelUp = state.client().knownGroup(KnownInterface.LEVEL_UP);
            for (int g : opened) {
                if (g == levelUp) continue;
                if (expect == Expect.OTHER || wanted.contains(g)) {
                    proof[0] = (expect == null ? "interface" : expect.name().toLowerCase(java.util.Locale.ROOT) + " interface") + " opened [" + g + "]";
                    if (expect != null) return true;
                }
                if (!evidence.contains(g)) evidence.add(g);
            }
            if (expect == null && !evidence.isEmpty()) return true;   // evidence is all there can be
            if (dialogueAtClick[0] != null && dialogue.isOpen() && !dialogue.state().signature().equals(dialogueAtClick[0])) {
                proof[0] = "dialogue changed to '" + dialogue.text() + "'";
                return true;
            }
            Player p = state.localPlayer();
            if (p != null && p.moving() && t < capEnd) windowEnd[0] = Math.max(windowEnd[0], t + ANSWER_TIMEOUT.toNanos());
            return t >= windowEnd[0];
        }, ANSWER_WALK_CAP.plus(ANSWER_TIMEOUT).plusMillis(200), Duration.ofMillis(60));
        long waited = (engine.clock().nanos() - start) / 1_000_000;
        if (refusal[0] != null) return ActionResult.notVerified(refusal[0].detail(), action + " clicked");
        if (expect != null && proof[0] != null) return ActionResult.verified(npcName + " responded: " + proof[0]);
        if (expect == null && !evidence.isEmpty()) {
            return new ActionResult(ActionResult.Status.ACCEPTED, "interface " + evidence + " opened, but no category was expected"
                    + " for '" + action + "', so it is evidence, not proof (pass an Expect to verify)",
                    npcName + " responded: interface opened " + evidence);
        }
        String what = expect == null ? "no dialogue or interface opened" : "no " + expect.name().toLowerCase(java.util.Locale.ROOT) + " interface opened";
        String also = evidence.isEmpty() ? "" : "; other interface(s) opened instead: " + evidence;
        List<String> ignored = before.ignored();
        return ActionResult.notVerified(what + " within " + waited + " ms" + also
                + (ignored.isEmpty() ? "" : "; ignored: " + String.join("; ", ignored)), action + " clicked");
    }

    // ================================================================ flow

    public final class Flow {
        private final String name;
        private final List<String> labels = new ArrayList<>();
        private final List<Supplier<ActionResult>> steps = new ArrayList<>();
        private final List<Supplier<String>> requirements = new ArrayList<>();
        private final List<Expectation> expectations = new ArrayList<>();
        private final List<String> failureMessages = new ArrayList<>(FAILURE_MESSAGES);

        private Flow(String name) {
            this.name = name;
        }

        // ------------------------------------------------ requirements (checked before anything is clicked)

        public Flow requireFreeSlots(int n) {
            requirements.add(() -> inventory.emptySlots() >= n ? null
                    : "needs " + n + " free inventory slots, have " + inventory.emptySlots());
            return this;
        }

        public Flow requireItem(String item, int quantity) {
            requirements.add(() -> inventory.count(item) >= quantity ? null
                    : "needs " + quantity + " " + item + ", have " + inventory.count(item));
            return this;
        }

        public Flow requireItem(String item, boolean noted, int quantity) {
            requirements.add(() -> {
                int have = noted ? inventory.countNoted(item) : inventory.countUnnoted(item);
                return have >= quantity ? null : "needs " + quantity + (noted ? " noted " : " ") + item + ", have " + have;
            });
            return this;
        }

        public Flow require(String description, java.util.function.BooleanSupplier check) {
            requirements.add(() -> check.getAsBoolean() ? null : "requirement not met: " + description);
            return this;
        }

        // ------------------------------------------------ steps

        /**
         * Interacts with the nearest {@code npcName} (e.g. "Trade", "Talk-to", "Exchange").
         * The expected answer is inferred from the action: "Talk-to" expects a dialogue, "Bank"
         * the bank; for anything else no category is known, so a newly opened interface is only
         * <i>evidence</i> (ACCEPTED: the NPC answered with something), not proof that it is the
         * right one. Use {@link #interact(String, String, Expect)} to get VERIFIED.
         */
        public Flow interact(String npcName, String action) {
            return interact(npcName, action, inferredExpect(action));
        }

        /**
         * Interacts with the nearest {@code npcName}. VERIFIED only when an interface of the
         * {@code expect}ed category opens after the click (a dialogue may also change its line, if
         * one was already open); an unrelated interface, or the level-up box, does not count and
         * is named in the reason. {@code null} = no expectation (see {@link #interact(String, String)}).
         */
        public Flow interact(String npcName, String action, Expect expect) {
            return step(action + " " + npcName, () -> {
                Optional<Npc> npc = state.npcs().name(npcName).action(action).nearest();
                if (npc.isEmpty()) return ActionResult.notAttempted("no '" + npcName + "' with action '" + action + "' nearby");
                return answer(npcName, action, npc.get(), expect);
            });
        }

        /** Uses an inventory item (noted or not) on the nearest {@code npcName}. */
        public Flow useItemOn(String item, boolean noted, String npcName) {
            return step("Use " + (noted ? "noted " : "") + item + " on " + npcName, () -> {
                Optional<Npc> npc = state.npcs().name(npcName).nearest();
                if (npc.isEmpty()) return ActionResult.notAttempted("no '" + npcName + "' nearby");
                return inventory.useOnNpc(item, noted, npc.get());
            });
        }

        /** Waits for the dialogue to open (if not already), continues to the options and picks {@code option}. */
        public Flow selectOption(String option) {
            return step("Select '" + option + "'", () -> {
                if (!dialogue.isOpen()) {
                    WaitResult w = dialogue.waitForOpen(Duration.ofSeconds(5));
                    if (!w.met()) return ActionResult.notAttempted("no dialogue: " + w.reason());
                }
                if (dialogue.type() != Dialogue.Type.OPTIONS && dialogue.canContinue()) {
                    ActionResult c = dialogue.continueUntilOptions(Duration.ofSeconds(15));
                    if (!c.verified()) return ActionResult.notVerified("never reached options: " + c.reason(), c.detail());
                }
                return dialogue.select(option);
            });
        }

        /** Continues the dialogue until it closes (or needs a decision). */
        public Flow continueDialogue() {
            return step("Continue dialogue", () -> dialogue.isOpen() ? dialogue.continueUntilClosed(Duration.ofSeconds(20))
                    : ActionResult.verified("no dialogue open"));
        }

        /** Types an amount into the input prompt. */
        public Flow enterAmount(int amount) {
            return step("Enter " + amount, () -> dialogue.enterAmount(amount));
        }

        /** Waits for an interface to open (e.g. the shop after "Trade"). */
        public Flow waitForInterface(KnownInterface kind) {
            return step("Wait for " + kind, () -> {
                WaitResult w = interfaces.waitOpen(kind, Duration.ofSeconds(8));
                return w.met() ? ActionResult.verified(kind + " open") : ActionResult.notVerified(w.reason(), "");
            });
        }

        /** Chooses a product and quantity on the open production interface (tanner, Make-X...). */
        public Flow produce(String product, int quantity) {
            return step("Make " + (quantity == Production.ALL ? "all" : quantity) + " " + product, () -> {
                if (!production.isOpen()) {
                    WaitResult w = production.waitOpen(Duration.ofSeconds(8));
                    if (!w.met()) return ActionResult.notAttempted("no production interface: " + w.reason());
                }
                return production.make(product, quantity);
            });
        }

        /** Clicks {@code action} on the component labelled {@code label} in interface {@code kind} (shop "Buy 5", ...). */
        public Flow clickInterface(KnownInterface kind, String label, String action) {
            return step(action + " '" + label + "' in " + kind, () -> {
                if (!interfaces.isOpen(kind)) {
                    WaitResult w = interfaces.waitOpen(kind, Duration.ofSeconds(8));
                    if (!w.met()) return ActionResult.notAttempted(w.reason());
                }
                return interfaces.click(interfaces.group(kind), label, action);
            });
        }

        /** Any custom step. */
        public Flow step(String label, Supplier<ActionResult> step) {
            labels.add(label);
            steps.add(step);
            return this;
        }

        /** A game message containing this (case-insensitive) also means the service refused. */
        public Flow failOnMessage(String fragment) {
            failureMessages.add(fragment);
            return this;
        }

        // ------------------------------------------------ expectations

        /** At least {@code quantity} more of {@code item} (noted or unnoted as given). */
        public Flow expectGain(String item, boolean noted, int quantity) {
            return expect(new Expectation("+" + quantity + (noted ? " noted " : " ") + item, d -> d.change(item, noted) >= quantity));
        }

        /** At least {@code quantity} more of {@code item}, noted or not. */
        public Flow expectGain(String item, int quantity) {
            return expect(new Expectation("+" + quantity + " " + item, d -> d.change(item) >= quantity));
        }

        public Flow expectLoss(String item, boolean noted, int quantity) {
            return expect(new Expectation("-" + quantity + (noted ? " noted " : " ") + item, d -> -d.change(item, noted) >= quantity));
        }

        public Flow expectLoss(String item, int quantity) {
            return expect(new Expectation("-" + quantity + " " + item, d -> -d.change(item) >= quantity));
        }

        /** Any inventory change at all. */
        public Flow expectAnyChange() {
            return expect(new Expectation("inventory changes", d -> !d.isEmpty()));
        }

        public Flow expect(Expectation e) {
            expectations.add(e);
            return this;
        }

        // ------------------------------------------------ running

        /**
         * Runs the flow. Success requires every expectation to hold on the inventory change within
         * {@code timeout} after the last step (with no expectations, any change counts).
         */
        public Result run(Duration timeout) {
            Result[] out = new Result[1];
            actions.runResult("service", "NpcService.run", name, null, () -> {
                out[0] = doRun(timeout);
                return out[0].success() ? ActionResult.verified(out[0].delta().toString())
                        : ActionResult.notVerified(out[0].reason(), out[0].delta().toString());
            }, name, timeout);
            return out[0];
        }

        private Result doRun(Duration timeout) {
            long mark = chat.mark();
            InventorySnapshot before = snapshot();
            List<StepResult> done = new ArrayList<>();
            for (Supplier<String> r : requirements) {
                String why = r.get();
                if (why != null) return new Result(false, why, before.diff(before), done, List.of());
            }
            for (int i = 0; i < steps.size(); i++) {
                ActionResult r = steps.get(i).get();
                done.add(new StepResult(labels.get(i), r));
                Optional<ChatMessage> refusal = refusal(mark);
                if (refusal.isPresent()) {
                    return new Result(false, "game: " + refusal.get().text(), snapshot().diff(before), done, chat.since(mark));
                }
                // A step must be taken by the client; intermediate steps must also be confirmed. The
                // last step may stay unverified: the inventory expectation below is the real check.
                boolean last = i == steps.size() - 1;
                if (!r.accepted() || (!last && r.status() == ActionResult.Status.NOT_VERIFIED)) {
                    return new Result(false, "step '" + labels.get(i) + "' " + r, snapshot().diff(before), done, chat.since(mark));
                }
            }
            List<Expectation> exp = expectations.isEmpty() ? List.of(new Expectation("inventory changes", d -> !d.isEmpty())) : expectations;
            String[] why = {null};
            // Partial transactions (e.g. fewer notes exchanged than asked) end early once the
            // inventory has changed and then stayed the same for STABLE_TICKS ticks.
            String[] lastDelta = {""};
            int[] stableSince = {state.client().tick()};
            WaitResult w = Conditions.await(engine, Condition.of("expected change " + exp.stream().map(Expectation::description).toList(), () -> {
                Optional<ChatMessage> refusal = refusal(mark);
                if (refusal.isPresent()) {
                    why[0] = "game: " + refusal.get().text();
                    return true;
                }
                InventoryDelta d = currentDelta(before);
                if (exp.stream().allMatch(e -> e.test().test(d))) return true;
                String sig = d.toString();
                if (!sig.equals(lastDelta[0])) {
                    lastDelta[0] = sig;
                    stableSince[0] = state.client().tick();
                } else if (!d.isEmpty() && state.client().tick() - stableSince[0] >= STABLE_TICKS) {
                    List<String> missing = exp.stream().filter(e -> !e.test().test(d)).map(Expectation::description).toList();
                    why[0] = "partial: expected " + missing + " but the inventory settled at " + d + " (no change for " + STABLE_TICKS + " ticks)";
                    return true;
                }
                return false;
            }), timeout);
            InventoryDelta delta = snapshot().diff(before);
            if (why[0] != null) return new Result(false, why[0], delta, done, chat.since(mark));
            if (!w.met()) {
                List<String> missing = exp.stream().filter(e -> !e.test().test(delta)).map(Expectation::description).toList();
                return new Result(false, "expected " + missing + " but saw " + delta + " (" + w.reason() + ")", delta, done, chat.since(mark));
            }
            return new Result(true, "", delta, done, chat.since(mark));
        }

        /** Delta against the client's live snapshot (no cache invalidation in the polling loop). */
        private InventoryDelta currentDelta(InventorySnapshot before) {
            return InventorySnapshot.of(state.client().inventory(), state.client().inventoryCapacity()).diff(before);
        }

        private Optional<ChatMessage> refusal(long mark) {
            return chat.firstGameSince(mark, failureMessages.toArray(String[]::new));
        }
    }
}
