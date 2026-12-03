package org.bbnors.api.game;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.KnownComponent;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.WidgetNode;
import org.bbnors.core.random.Rng;
import org.bbnors.engine.InteractionEngine;

import java.awt.event.KeyEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * State-aware chat dialogue: NPC and player speech, option menus, item/message boxes, level-ups
 * and the "Enter amount:" input. Every action waits for the dialogue to actually change and
 * reports VERIFIED only when it did; nothing relies on fixed delays.
 * <pre>{@code
 *   ctx.interact(tanner, "Talk-to");
 *   ctx.dialogue().waitForOpen(Duration.ofSeconds(5));
 *   ctx.dialogue().continueUntilOptions(Duration.ofSeconds(10));
 *   ctx.dialogue().select("Can I buy some leather?");
 *   ActionResult r = ctx.dialogue().continueUntilClosed(Duration.ofSeconds(10));
 *   // r.detail() says "interface 324 opened" if an interface replaced the dialogue
 * }</pre>
 * Reads use {@link KnownInterface}/{@link KnownComponent}, which each backend maps to its own ids.
 */
public final class Dialogue {

    /** What kind of dialogue is showing. */
    public enum Type {
        NONE, NPC, PLAYER, OPTIONS, SPRITE, DOUBLE_SPRITE, MESSAGE, LEVEL_UP,
        /** The game is asking for typed input ("Enter amount:"). */
        INPUT;

        /** A "Click here to continue" kind of dialogue. */
        public boolean continuable() {
            return this == NPC || this == PLAYER || this == SPRITE || this == DOUBLE_SPRITE || this == MESSAGE || this == LEVEL_UP;
        }
    }

    /**
     * Immutable reading of the dialogue.
     *
     * @param speaker NPC or player name (NPC/PLAYER types), else empty
     * @param text    spoken / message text, or the input prompt for INPUT
     * @param options option texts for OPTIONS (title excluded), else empty
     * @param title   options title ("Select an Option") for OPTIONS, else empty
     */
    public record State(Type type, String speaker, String text, List<String> options, String title) {
        public static final State NONE = new State(Type.NONE, "", "", List.of(), "");

        public State {
            options = List.copyOf(options);
        }

        public boolean open() {
            return type != Type.NONE;
        }

        /** Changes whenever anything a player would notice changes (used to detect advancing). */
        public String signature() {
            return type + "|" + speaker + "|" + text + "|" + options + "|" + title;
        }

        @Override
        public String toString() {
            if (type == Type.NONE) return "Dialogue[none]";
            if (type == Type.OPTIONS) return "Dialogue[OPTIONS '" + title + "' " + options + "]";
            return "Dialogue[" + type + (speaker.isEmpty() ? "" : " " + speaker + ":") + " '" + text + "']";
        }
    }

    private static final Duration STEP_TIMEOUT = Duration.ofSeconds(4);

    private final GameState state;
    private final Interfaces interfaces;
    private final InteractionEngine engine;
    private final Rng rng;
    private final ActionTracker actions;

    public Dialogue(GameState state, Interfaces interfaces, InteractionEngine engine, Rng rng, ActionTracker actions) {
        this.state = state;
        this.interfaces = interfaces;
        this.engine = engine;
        this.rng = rng;
        this.actions = actions;
    }

    // ---------------------------------------------------------------- reading

    /** Reads the current dialogue (cheap when none is open: one set lookup per kind). */
    public State state() {
        Set<Integer> open = state.client().openInterfaces();
        if (inputVisible(open)) {
            return new State(Type.INPUT, "", text(KnownComponent.INPUT_PROMPT), List.of(), "");
        }
        if (isOpen(open, KnownInterface.DIALOGUE_OPTIONS)) {
            return readOptions().state();
        }
        if (isOpen(open, KnownInterface.DIALOGUE_NPC)) {
            return new State(Type.NPC, text(KnownComponent.NPC_NAME), text(KnownComponent.NPC_TEXT), List.of(), "");
        }
        if (isOpen(open, KnownInterface.DIALOGUE_PLAYER)) {
            return new State(Type.PLAYER, text(KnownComponent.PLAYER_NAME), text(KnownComponent.PLAYER_TEXT), List.of(), "");
        }
        if (isOpen(open, KnownInterface.DIALOGUE_SPRITE)) {
            return new State(Type.SPRITE, "", text(KnownComponent.SPRITE_TEXT), List.of(), "");
        }
        if (isOpen(open, KnownInterface.DIALOGUE_DOUBLE_SPRITE)) {
            return new State(Type.DOUBLE_SPRITE, "", text(KnownComponent.DOUBLE_SPRITE_TEXT), List.of(), "");
        }
        if (isOpen(open, KnownInterface.DIALOGUE_MESSAGE)) {
            return new State(Type.MESSAGE, "", text(KnownComponent.MESSAGE_TEXT), List.of(), "");
        }
        if (isOpen(open, KnownInterface.LEVEL_UP)) {
            return new State(Type.LEVEL_UP, "", text(KnownComponent.LEVEL_UP_TEXT), List.of(), "");
        }
        return State.NONE;
    }

    public boolean isOpen() { return state().open(); }

    public Type type() { return state().type(); }

    public String speaker() { return state().speaker(); }

    public String text() { return state().text(); }

    public List<String> options() { return state().options(); }

    public boolean canContinue() { return type().continuable(); }

    public boolean isInputOpen() { return type() == Type.INPUT; }

    /** True if an option equal to (or else containing) {@code text} is showing. */
    public boolean hasOption(String text) {
        return findOption(options(), text) >= 0;
    }

    // ---------------------------------------------------------------- acting

    /** Clicks "Click here to continue" (or presses space) and waits for the dialogue to change. VERIFIED when it did. */
    public ActionResult continueDialogue() {
        return actions.runResult("dialogue", "Dialogue.continueDialogue", "Continue dialogue", null, this::doContinue);
    }

    private ActionResult doContinue() {
        State before = state();
        if (!before.type().continuable()) {
            return ActionResult.notAttempted(before.open() ? "dialogue is " + before.type() + ", not continuable" : "no dialogue open");
        }
        Condition advanced = advancedFrom(before);
        Optional<WidgetNode> button = continueButton(before.type()).filter(WidgetNode::visible);
        String how;
        if (button.isPresent()) {
            ActionResult c = interfaces.doClick(button.get(), null);
            if (!c.accepted()) return c;
            how = "clicked continue";
        } else {
            engine.keyboard().tap(KeyEvent.VK_SPACE).await();
            how = "pressed space";
        }
        WaitResult w = Conditions.await(engine, advanced, STEP_TIMEOUT);
        return w.met() ? ActionResult.verified(how + ": " + before.type() + " -> " + describeNow())
                : ActionResult.notVerified(w.reason(), how);
    }

    /** Selects the option equal to {@code text} (case-insensitive), else the first one containing it. */
    public ActionResult select(String text) {
        return actions.runResult("dialogue", "Dialogue.select", "Select '" + text + "'", null, () -> {
            if (type() != Type.OPTIONS) return ActionResult.notAttempted("no options showing (dialogue is " + type() + ")");
            Options o = readOptions();   // one read: the text matched is the row clicked
            int i = findOption(o.state().options(), text);
            if (i < 0) return ActionResult.notAttempted("no option '" + text + "' (options: " + o.state().options() + ")");
            return doSelect(o, i);
        }, text);
    }

    /** Selects option number {@code number} (1 = first option, as shown in game). */
    public ActionResult select(int number) {
        return actions.runResult("dialogue", "Dialogue.select", "Select option " + number, null, () -> {
            if (type() != Type.OPTIONS) return ActionResult.notAttempted("no options showing (dialogue is " + type() + ")");
            Options o = readOptions();
            if (number < 1 || number > o.rows().size()) {
                return ActionResult.notAttempted("option " + number + " out of range (" + o.rows().size() + " options)");
            }
            return doSelect(o, number - 1);
        }, number);
    }

    /** @param i position in {@code o.rows()} (0 = first option shown) */
    private ActionResult doSelect(Options o, int i) {
        Condition advanced = advancedFrom(o.state());
        String chosen = o.state().options().get(i);
        WidgetNode row = o.rows().get(i);
        if (row.visible()) {
            ActionResult c = interfaces.doClick(row, null);
            if (!c.accepted()) return c;
        } else {
            // Row not laid out: number keys select the n-th option shown in every option menu.
            engine.keyboard().type(Integer.toString(i + 1)).await();
        }
        WaitResult w = Conditions.await(engine, advanced, STEP_TIMEOUT);
        return w.met() ? ActionResult.verified("'" + chosen + "' -> " + describeNow())
                : ActionResult.notVerified(w.reason(), "'" + chosen + "' clicked");
    }

    /**
     * Types {@code amount} into the "Enter amount:" input and presses Enter. Waits for the input to
     * appear first (it opens a frame or two after the X click). VERIFIED when the input closed.
     */
    public ActionResult enterAmount(int amount) {
        return enterText(Integer.toString(amount));
    }

    /** Types {@code text} into the chatbox input and presses Enter. VERIFIED when the input closed. */
    public ActionResult enterText(String text) {
        return actions.runResult("dialogue", "Dialogue.enterText", "Enter '" + text + "'", null, () -> {
            WaitResult shown = Conditions.await(engine, Condition.of("input prompt shown", this::isInputOpen), STEP_TIMEOUT);
            if (!shown.met()) return ActionResult.notAttempted("no input prompt: " + shown.reason());
            sleepMs(150 + rng.nextInt(250));        // read the prompt
            engine.keyboard().type(text).await();
            // Do not submit what we cannot see: a dropped key would enter the wrong amount.
            if (interfaces.component(KnownComponent.INPUT_TEXT) >= 0) {
                boolean shows = Awaits.until(engine, () -> typedText().equals(text), Duration.ofMillis(1500));
                if (!shows) {
                    return ActionResult.notVerified("input shows '" + typedText() + "', expected '" + text + "': not submitted", "typed '" + text + "'");
                }
            }
            sleepMs(80 + rng.nextInt(150));
            engine.keyboard().tap(KeyEvent.VK_ENTER).await();
            WaitResult closed = Conditions.await(engine, Condition.of("input closed", () -> !isInputOpen()), STEP_TIMEOUT);
            return closed.met() ? ActionResult.verified("entered '" + text + "' -> " + describeNow())
                    : ActionResult.notVerified(closed.reason(), "typed '" + text + "'");
        }, text);
    }

    /**
     * Continues until an option menu shows. Stops (NOT_VERIFIED) if the dialogue closes, asks for
     * input, or a step does not advance.
     */
    public ActionResult continueUntilOptions(Duration timeout) {
        return actions.runResult("dialogue", "Dialogue.continueUntilOptions", "Continue until options", null,
                () -> continueWhile(timeout, true), timeout);
    }

    /**
     * Continues until the dialogue is gone. VERIFIED when it closed; the detail names any
     * interface that opened in its place (e.g. a shop or the tanning menu). Stops at options or
     * input, which need a decision.
     */
    public ActionResult continueUntilClosed(Duration timeout) {
        return actions.runResult("dialogue", "Dialogue.continueUntilClosed", "Continue until closed", null,
                () -> continueWhile(timeout, false), timeout);
    }

    private ActionResult continueWhile(Duration timeout, boolean untilOptions) {
        long deadline = engine.clock().nanos() + timeout.toNanos();
        Set<Integer> before = interfaces.open();
        int steps = 0;
        while (engine.clock().nanos() < deadline) {
            State s = state();
            if (untilOptions && s.type() == Type.OPTIONS) return ActionResult.verified("options after " + steps + " steps: " + s.options());
            if (!s.open()) {
                String opened = newlyOpened(before);
                if (untilOptions) return ActionResult.notVerified("dialogue closed before any options" + opened, steps + " steps");
                return ActionResult.verified("closed after " + steps + " steps" + opened);
            }
            if (!s.type().continuable()) {
                return untilOptions ? ActionResult.notVerified("dialogue needs " + s.type() + " (not options)", steps + " steps")
                        : ActionResult.notVerified("dialogue needs a decision: " + s, steps + " steps");
            }
            ActionResult r = doContinue();
            if (!r.verified()) return ActionResult.notVerified("step " + (steps + 1) + " did not advance: " + r.reason(), steps + " steps");
            steps++;
            sleepMs(120 + rng.nextInt(260));        // read the new line
        }
        return ActionResult.notVerified("timed out after " + timeout.toMillis() + " ms (" + state() + ")", steps + " steps");
    }

    // ---------------------------------------------------------------- waiting

    public WaitResult waitForOpen(Duration timeout) {
        return Conditions.await(engine, Condition.of("dialogue open", this::isOpen), timeout);
    }

    public WaitResult waitForClose(Duration timeout) {
        return Conditions.await(engine, Condition.of("dialogue closed", () -> !isOpen()), timeout);
    }

    public WaitResult waitForOptions(Duration timeout) {
        return Conditions.await(engine, Condition.of("dialogue options", () -> type() == Type.OPTIONS), timeout);
    }

    /** Waits until the dialogue differs from how it is now (advanced, changed type, or closed). */
    public WaitResult waitForChange(Duration timeout) {
        return Conditions.await(engine, advancedFrom(state()), timeout);
    }

    // ---------------------------------------------------------------- helpers

    private Condition advancedFrom(State before) {
        String sig = before.signature();
        return Condition.of("dialogue advances from " + before, () -> !state().signature().equals(sig));
    }

    private String describeNow() {
        State s = state();
        return s.open() ? s.type().toString() : "closed";
    }

    private String newlyOpened(Set<Integer> before) {
        List<Integer> opened = new ArrayList<>();
        for (int g : interfaces.open()) if (!before.contains(g)) opened.add(g);
        return opened.isEmpty() ? "" : "; interface " + opened + " opened";
    }

    private boolean isOpen(Set<Integer> open, KnownInterface kind) {
        int g = state.client().knownGroup(kind);
        return g >= 0 && open.contains(g);
    }

    private boolean inputVisible(Set<Integer> open) {
        if (!isOpen(open, KnownInterface.CHATBOX)) return false;
        return interfaces.get(KnownComponent.INPUT_LAYER).map(WidgetNode::visible).orElse(false);
    }

    private String text(KnownComponent c) {
        return interfaces.get(c).filter(n -> !n.hidden()).map(WidgetNode::plainText).orElse("");
    }

    /** One read of the options list: its state and the exact rows behind each option text. */
    private record Options(State state, List<WidgetNode> rows) { }

    /** Title = dynamic child 0; options = the following dynamic children with text, in client order. */
    private Options readOptions() {
        Optional<WidgetNode> list = interfaces.get(KnownComponent.OPTIONS_LIST);
        String title = "";
        List<String> texts = new ArrayList<>();
        List<WidgetNode> rows = new ArrayList<>();
        if (list.isPresent()) {
            for (WidgetNode n : list.get().children()) {
                if (!n.dynamic() || n.plainText().isEmpty()) continue;
                if (n.index() == 0) {
                    title = n.plainText();
                } else {
                    texts.add(n.plainText());
                    rows.add(n);
                }
            }
        }
        return new Options(new State(Type.OPTIONS, "", "", texts, title), rows);
    }

    /** What the input box shows, without the trailing caret. */
    private String typedText() {
        String t = interfaces.get(KnownComponent.INPUT_TEXT).map(WidgetNode::plainText).orElse("");
        return t.endsWith("*") ? t.substring(0, t.length() - 1) : t;
    }

    private Optional<WidgetNode> continueButton(Type type) {
        KnownComponent c = switch (type) {
            case NPC -> KnownComponent.NPC_CONTINUE;
            case PLAYER -> KnownComponent.PLAYER_CONTINUE;
            case MESSAGE -> KnownComponent.MESSAGE_CONTINUE;
            case LEVEL_UP -> KnownComponent.LEVEL_UP_CONTINUE;
            default -> null;
        };
        if (c != null) return interfaces.get(c);
        // Sprite boxes: look for any "continue" text in the dialogue's own interface.
        KnownInterface k = type == Type.SPRITE ? KnownInterface.DIALOGUE_SPRITE : KnownInterface.DIALOGUE_DOUBLE_SPRITE;
        return interfaces.query(k).textContains("continue").visible().first();
    }

    static int findOption(List<String> options, String text) {
        String want = WidgetNode.plain(text).toLowerCase();
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).equalsIgnoreCase(want)) return i;
        }
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).toLowerCase().contains(want)) return i;
        }
        return -1;
    }

    private void sleepMs(long ms) {
        Awaits.sleep(engine, ms);
    }
}
