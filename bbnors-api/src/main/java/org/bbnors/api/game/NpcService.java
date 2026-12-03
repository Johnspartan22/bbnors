package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.game.InventorySnapshot.InventoryDelta;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Npc;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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

        /** Interacts with the nearest {@code npcName} (e.g. "Trade", "Talk-to", "Exchange"). VERIFIED when the game reacts. */
        public Flow interact(String npcName, String action) {
            return step(action + " " + npcName, () -> {
                Optional<Npc> npc = state.npcs().name(npcName).action(action).nearest();
                if (npc.isEmpty()) return ActionResult.notAttempted("no '" + npcName + "' with action '" + action + "' nearby");
                GameReaction before = GameReaction.capture(state);
                if (!interactions.interact(npc.get(), action)) return ActionResult.rejected("'" + action + "' on " + npcName + " not accepted");
                // The NPC answers with a dialogue or an interface (dialogues are interfaces too).
                GameReaction.Observed[] seen = {null};
                boolean ok = Awaits.until(engine, () -> {
                    GameReaction.Observed o = before.now();
                    if (o.refused() || o.kind() == GameReaction.Kind.INTERFACE) {
                        seen[0] = o;
                        return true;
                    }
                    return false;
                }, Duration.ofSeconds(8));
                if (ok && seen[0].refused()) return ActionResult.notVerified(seen[0].detail(), action + " clicked");
                return ok ? ActionResult.verified(npcName + " responded: " + seen[0].detail())
                        : ActionResult.notVerified("no dialogue or interface opened within 8000 ms", action + " clicked");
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
