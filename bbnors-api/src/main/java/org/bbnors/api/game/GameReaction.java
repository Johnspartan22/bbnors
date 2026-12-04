package org.bbnors.api.game;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Player;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "Did the game react to that click?" in one place, so use-on, production and NPC services judge
 * it the same way. Capture a baseline right before the click, then {@link #await}.
 *
 * <p>What counts, in priority order:
 * <ol>
 *   <li>{@link Kind#REFUSAL}: a <b>game</b> message matching {@link Chat#REFUSAL_HINTS} (the game
 *       answered "no"; this is a reaction, but not a success);</li>
 *   <li>{@link Kind#INVENTORY}: the inventory differs from the baseline;</li>
 *   <li>{@link Kind#INTERFACE}: an interface group opened that was not open before (closing one,
 *       e.g. by walking away, does not count; nor does the level-up box, which answers an earlier
 *       action, not this click);</li>
 *   <li>{@link Kind#MESSAGE}: any other game message (public / clan / private chat never counts);</li>
 *   <li>{@link Kind#ANIMATION}: the player's animation changed from the baseline to a non-idle one
 *       (an animation that was already running does not count, until it has ended: the same
 *       animation starting again after an idle poll is new).</li>
 * </ol>
 *
 * <p><b>Evidence vs proof</b> (Phase 4.1). With a {@link Subject} (the items / target of a
 * use-on), only evidence about the action counts at all, and only some of it proves the result:
 * <ul>
 *   <li><b>proof</b>: an inventory change that touches the subject's slots or items, or a newly
 *       opened interface (not the level-up box);</li>
 *   <li><b>evidence only</b>: a game message naming one of the subject's words, or an animation
 *       starting while the health bar is hidden. The game answered, but that does not show what
 *       happened ("the logs are too wet" names the logs too). The wait goes on for proof; if none
 *       comes the caller reports ACCEPTED, never VERIFIED;</li>
 *   <li><b>ignored</b>: anything else (unrelated messages and slots, a block animation while
 *       being hit); listed in the failure reason.</li>
 * </ul>
 *
 * <p><b>Stale evidence.</b> The server answers a click on a later game tick, never the tick it
 * was made in. After {@link #markClick()} (called right before the mouse press), a change to the
 * snapshot-published state (inventory, animation) seen in a coherent read that is still on that
 * tick is folded into the baseline instead of counted, and chat stamped with that tick or earlier
 * is ignored. Open interfaces are never folded after the press: they are published by client
 * events that may run ahead of the tick number (Phase 4.2). A late answer to an <i>earlier</i>
 * action that lands on a later tick cannot be told apart this way; the subject filter is what
 * keeps it out when the earlier action involved other items.
 *
 * <p>Walking towards a target extends the wait, but only up to a hard cap, so a stuck "moving"
 * flag cannot hang the script.
 */
final class GameReaction {

    enum Kind { NONE, REFUSAL, INVENTORY, INTERFACE, MESSAGE, ANIMATION }

    record Observed(Kind kind, String detail) {
        boolean reacted() {
            return kind != Kind.NONE;
        }

        boolean refused() {
            return kind == Kind.REFUSAL;
        }

        /** Shows what the action did: the subject's items changed, or an interface opened. */
        boolean proof() {
            return kind == Kind.INVENTORY || kind == Kind.INTERFACE;
        }

        /** The game answered, but this alone does not show the result (a message, an animation). */
        boolean evidenceOnly() {
            return kind == Kind.MESSAGE || kind == Kind.ANIMATION;
        }
    }

    /**
     * What an action is about: the names of the items / target involved and the inventory slots
     * it uses. Words of three or more letters from the names are matched as whole words in game
     * messages, singular or plural ("Logs" matches "the logs begin to burn" and "a log", not
     * "catalogue").
     */
    record Subject(List<String> names, Set<Integer> slots) {
        Subject {
            names = names == null ? List.of() : names.stream().filter(Objects::nonNull).toList();
            slots = slots == null ? Set.of() : Set.copyOf(slots);
        }

        static Subject of(List<String> names, Set<Integer> slots) {
            return new Subject(names, slots);
        }

        private static final Set<String> STOP = Set.of("the", "and", "for", "with", "from", "noted");

        /** Lower-case words to look for, with a trailing "s" dropped ("logs" -> "log"). */
        List<String> words() {
            LinkedHashSet<String> out = new LinkedHashSet<>();
            for (String n : names) {
                for (String w : n.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
                    if (w.length() < 3 || STOP.contains(w)) continue;
                    out.add(w.length() > 3 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w);
                }
            }
            return List.copyOf(out);
        }

        boolean mentionedIn(String text) {
            String t = text.toLowerCase(Locale.ROOT);
            for (String w : words()) {
                if (Pattern.compile("\\b" + Pattern.quote(w) + "(e?s)?\\b").matcher(t).find()) return true;
            }
            return false;
        }
    }

    /** What the game looked like at the baseline. Replaced as a whole, never mutated. */
    private record Baseline(List<Item> items, Set<Integer> open, long chatSeq, int animation, int tick) {
    }

    /**
     * One poll's reading of the game. {@code coherent}: the tick was the same before and after
     * the read, so the snapshot-published state (inventory, animation) belongs to {@code tick}.
     * Chat and open interfaces are published by client events, not with the tick, so they may
     * already show the next tick's answer while {@code tick} is still the old one (Phase 4.2).
     */
    private record View(int tick, boolean coherent, List<Item> items, int animation, Set<Integer> open, List<ChatMessage> chat) {
    }

    private final GameState state;
    private final Subject subject;
    private volatile Baseline base;
    /** Set by {@link #markClick()}: from then on, same-tick changes are stale. */
    private volatile boolean armed;
    /** Evidence seen but not counted, for the failure reason. */
    private final LinkedHashSet<String> ignored = new LinkedHashSet<>();

    private GameReaction(GameState state, Subject subject) {
        this.state = state;
        this.subject = subject;
        this.base = read();
    }

    /**
     * Reads a baseline from one tick: the tick is read before and after, and the read is repeated
     * if a new snapshot was published in between (clients that publish a tick's data at once, as
     * the RuneLite adapter does since Phase 4.1, make this exact).
     */
    private Baseline read() {
        View v = view();
        return new Baseline(v.items(), v.open(), lastSeq(v.chat()), v.animation(), v.tick());
    }

    /** Reads everything once, repeating (up to 3 times) if a new tick was published during the read. */
    private View view() {
        View v = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            int t = state.client().tick();
            Player p = state.localPlayer();
            List<Item> items = List.copyOf(state.client().inventory());
            int anim = p == null ? -1 : p.animation();
            Set<Integer> open = Set.copyOf(state.client().openInterfaces());
            List<ChatMessage> chat = state.client().chatMessages();
            boolean coherent = state.client().tick() == t;
            v = new View(t, coherent, items, anim, open, chat);
            if (coherent) return v;
        }
        return v;
    }

    /** Any reaction counts (production start). */
    static GameReaction capture(GameState state) {
        return new GameReaction(state, null);
    }

    /** Only evidence about {@code subject} counts, and only some of it is proof (use-on). */
    static GameReaction capture(GameState state, Subject subject) {
        return new GameReaction(state, subject);
    }

    /**
     * Call right before the mouse press: takes a fresh baseline (what changed while the mouse was
     * moving is not an answer) and from then on ignores what appears on the click's own tick.
     */
    void markClick() {
        base = read();
        armed = true;
    }

    /**
     * What has happened since the baseline (NONE if nothing yet). Cheap: no client-thread reads.
     *
     * <p>The tick check and the state it applies to come from one {@link #view()} (Phase 4.2: the
     * 4.1 code checked the tick, then read the state separately, so a tick published in between
     * folded the real answer into the baseline and it was never reported). On the click's own
     * tick only snapshot-published state from a coherent view is folded; chat is filtered by its
     * own tick stamp and interfaces are never folded after the press, because both are published
     * by client events that can run ahead of the tick number.
     */
    Observed now() {
        View v = view();
        Baseline b = base;
        if (armed && v.coherent() && v.tick() <= b.tick()) {
            // Still the click's own tick: the snapshot cannot hold the server's answer yet.
            if (!v.items().equals(b.items()) || v.animation() != b.animation()) {
                note("stale change on the click's own tick (" + b.tick() + ")");
                b = new Baseline(v.items(), b.open(), b.chatSeq(), v.animation(), b.tick());
                base = b;
            }
        }
        for (ChatMessage m : v.chat()) {
            if (fresh(m, b) && m.type() == ChatMessage.Type.GAME && isRefusal(m.text())) {
                return new Observed(Kind.REFUSAL, "game: " + m.text());
            }
        }
        List<Item> inv = v.items();
        if (!inv.equals(b.items())) {
            if (subject == null || touchesSubject(b.items(), inv)) return new Observed(Kind.INVENTORY, "inventory changed");
            note("unrelated inventory change");
        }
        List<Integer> opened = reactionGroups(b, v.open());
        if (!opened.isEmpty()) return new Observed(Kind.INTERFACE, "interface opened " + opened);
        for (ChatMessage m : v.chat()) {
            if (fresh(m, b) && m.type() == ChatMessage.Type.GAME) {
                if (subject == null || subject.mentionedIn(m.text())) return new Observed(Kind.MESSAGE, "game message: " + m.text());
                note("unrelated game message '" + m.text() + "'");
            }
        }
        int anim = v.animation();
        if (anim == -1 && b.animation() != -1) {
            // The animation running at the baseline has ended: if it starts again, that is new.
            base = new Baseline(b.items(), b.open(), b.chatSeq(), -1, b.tick());
        }
        if (anim != -1 && anim != b.animation()) {
            Player p = state.localPlayer();
            if (subject == null || p == null || p.health() < 0) return new Observed(Kind.ANIMATION, "player animating (" + anim + ")");
            note("animation " + anim + " while the health bar shows (being hit?)");
        }
        return new Observed(Kind.NONE, "");
    }

    /** After the baseline's chat sequence, and (once a click is marked) not stamped with the click's tick. */
    private boolean fresh(ChatMessage m, Baseline b) {
        return m.seq() > b.chatSeq() && (!armed || m.tick() > b.tick());
    }

    /** With a subject: a subject slot changed, or the total of a subject-named item changed. */
    private boolean touchesSubject(List<Item> before, List<Item> inv) {
        for (int slot : subject.slots()) {
            if (!Objects.equals(inSlot(before, slot), inSlot(inv, slot))) return true;
        }
        for (String n : subject.names()) {
            if (total(before, n) != total(inv, n)) return true;
        }
        return false;
    }

    private static Item inSlot(List<Item> l, int slot) {
        for (Item i : l) if (i.slot() == slot) return i;
        return null;
    }

    private static long total(List<Item> l, String name) {
        long n = 0;
        for (Item i : l) if (i.name().equalsIgnoreCase(name)) n += i.quantity();
        return n;
    }

    private synchronized void note(String what) {
        if (ignored.size() < 8) ignored.add(what);
    }

    /** Evidence that was seen but did not count, e.g. "unrelated game message '...'" (empty if none). */
    synchronized List<String> ignored() {
        return List.copyOf(ignored);
    }

    /**
     * Result of {@link #await}: what was seen, plus enough about the wait to explain a failure.
     *
     * @param waitedMs     total time waited
     * @param walkedMs     time the player spent walking during the wait
     * @param stillWalking the player was still walking when the walk cap ended the wait: the use
     *                     may still happen after this returns, so do not blindly retry
     */
    record Waited(Observed observed, long waitedMs, long walkedMs, boolean stillWalking, List<String> ignored) {
        Waited {
            ignored = ignored == null ? List.of() : List.copyOf(ignored);
        }

        Waited(Observed observed, long waitedMs, long walkedMs, boolean stillWalking) {
            this(observed, waitedMs, walkedMs, stillWalking, List.of());
        }

        /** Why nothing was seen, worded for an ActionResult reason (lists ignored evidence). */
        String noReactionReason(Duration timeout, Duration walkCap) {
            return withIgnored(baseReason(timeout, walkCap));
        }

        /** Why evidence that was seen does not prove the result (for an ACCEPTED result). */
        String noProofReason() {
            return withIgnored("the game answered (" + observed.detail() + ") but nothing proved the result"
                    + " (no change to the items used, no interface) within " + waitedMs + " ms");
        }

        private String withIgnored(String base) {
            return ignored.isEmpty() ? base : base + "; ignored: " + String.join("; ", ignored);
        }

        private String baseReason(Duration timeout, Duration walkCap) {
            if (stillWalking) {
                return "player still walking when the " + walkCap.toMillis() + " ms walk cap ran out (walked " + walkedMs
                        + " ms): the use may still happen, check before retrying";
            }
            if (walkedMs > 0) {
                return "no reaction (inventory, interface, game message or animation) within " + timeout.toMillis()
                        + " ms after the player stopped walking (walked " + walkedMs + " ms, waited " + waitedMs + " ms)";
            }
            return "no reaction (inventory, interface, game message or animation) within " + timeout.toMillis() + " ms";
        }
    }

    /**
     * Waits for a reaction. The window is {@code timeout}, restarted while the player walks, so a
     * reaction right after a long walk still gets a full window. Walking itself is limited to
     * {@code walkCap}; at most {@code walkCap + timeout} in total.
     *
     * <p>With a subject, evidence that is not proof does not end the wait: it gets a full window
     * of its own (extended while the player keeps animating, within the same overall limit) for
     * proof to follow, and is returned only if none does.
     */
    Waited await(InteractionEngine engine, Duration timeout, Duration walkCap) {
        long start = engine.clock().nanos();
        long capEnd = start + walkCap.toNanos();
        long[] windowEnd = {start + timeout.toNanos()};
        long[] walked = {0};
        long[] lastPoll = {start};
        boolean[] lastMoving = {false};
        boolean[] capped = {false};
        Observed[] seen = {new Observed(Kind.NONE, "")};
        Observed[] evidence = {null};
        Awaits.until(engine, () -> {
            long t = engine.clock().nanos();
            if (lastMoving[0]) walked[0] += t - lastPoll[0];
            lastPoll[0] = t;
            seen[0] = now();
            if (seen[0].reacted() && (subject == null || !seen[0].evidenceOnly())) return true;
            Player p = state.localPlayer();
            if (seen[0].evidenceOnly()) {
                if (evidence[0] == null) {
                    evidence[0] = seen[0];
                    windowEnd[0] = Math.max(windowEnd[0], t + timeout.toNanos());
                }
                if (p != null && p.animation() != -1) windowEnd[0] = Math.max(windowEnd[0], t + timeout.toNanos());
            }
            boolean moving = p != null && p.moving();
            lastMoving[0] = moving;
            if (moving) {
                if (t >= capEnd) {
                    capped[0] = true;
                    return true;
                }
                windowEnd[0] = Math.max(windowEnd[0], t + timeout.toNanos());
            }
            return t >= windowEnd[0];
        }, walkCap.plus(timeout).plusMillis(200));
        Observed result = seen[0].reacted() && !seen[0].evidenceOnly() ? seen[0]
                : evidence[0] != null ? evidence[0] : seen[0];
        long waited = (engine.clock().nanos() - start) / 1_000_000;
        return new Waited(result, waited, walked[0] / 1_000_000, capped[0] && !result.reacted(), ignored());
    }

    /** The inventory as it was at the baseline. */
    List<Item> baselineInventory() {
        return base.items();
    }

    /** Every group opened since the baseline (production uses this: a level-up interrupts it). */
    List<Integer> newGroups() {
        Set<Integer> open = base.open();
        return state.client().openInterfaces().stream().filter(g -> !open.contains(g)).sorted().toList();
    }

    /** Groups opened since the baseline that answer a click: the level-up box answers an earlier action. */
    private List<Integer> reactionGroups(Baseline b, Set<Integer> open) {
        int levelUp = state.client().knownGroup(org.bbnors.api.model.KnownInterface.LEVEL_UP);
        return open.stream().filter(g -> !b.open().contains(g) && g != levelUp).sorted().toList();
    }

    boolean interfaceOpened() {
        return !newGroups().isEmpty();
    }

    static boolean isRefusal(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        for (String hint : Chat.REFUSAL_HINTS) {
            if (t.contains(hint)) return true;
        }
        return false;
    }

    static long lastSeq(List<ChatMessage> m) {
        return m.isEmpty() ? 0 : m.get(m.size() - 1).seq();
    }
}
