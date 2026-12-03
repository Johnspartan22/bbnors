package org.bbnors.api.game;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.Player;
import org.bbnors.engine.InteractionEngine;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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
 *       e.g. by walking away, does not count);</li>
 *   <li>{@link Kind#MESSAGE}: any other game message (public / clan / private chat never counts);</li>
 *   <li>{@link Kind#ANIMATION}: the player's animation changed from the baseline to a non-idle one
 *       (an animation that was already running does not count).</li>
 * </ol>
 * Walking towards a target extends the wait, but only up to a hard cap, so a stuck "moving"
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
    }

    private final GameState state;
    private final List<Item> items;
    private final Set<Integer> open;
    private final long chatSeq;
    private final int animation;

    private GameReaction(GameState state) {
        this.state = state;
        this.items = List.copyOf(state.client().inventory());
        this.open = Set.copyOf(state.client().openInterfaces());
        this.chatSeq = lastSeq(state.client().chatMessages());
        Player p = state.localPlayer();
        this.animation = p == null ? -1 : p.animation();
    }

    static GameReaction capture(GameState state) {
        return new GameReaction(state);
    }

    /** What has happened since the baseline (NONE if nothing yet). Cheap: no client-thread reads. */
    Observed now() {
        for (ChatMessage m : state.client().chatMessages()) {
            if (m.seq() > chatSeq && m.type() == ChatMessage.Type.GAME && isRefusal(m.text())) {
                return new Observed(Kind.REFUSAL, "game: " + m.text());
            }
        }
        if (!state.client().inventory().equals(items)) return new Observed(Kind.INVENTORY, "inventory changed");
        List<Integer> opened = newGroups();
        if (!opened.isEmpty()) return new Observed(Kind.INTERFACE, "interface opened " + opened);
        for (ChatMessage m : state.client().chatMessages()) {
            if (m.seq() > chatSeq && m.type() == ChatMessage.Type.GAME) return new Observed(Kind.MESSAGE, "game message: " + m.text());
        }
        Player p = state.localPlayer();
        if (p != null && p.animation() != -1 && p.animation() != animation) {
            return new Observed(Kind.ANIMATION, "player animating (" + p.animation() + ")");
        }
        return new Observed(Kind.NONE, "");
    }

    /**
     * Result of {@link #await}: what was seen, plus enough about the wait to explain a failure.
     *
     * @param waitedMs     total time waited
     * @param walkedMs     time the player spent walking during the wait
     * @param stillWalking the player was still walking when the walk cap ended the wait: the use
     *                     may still happen after this returns, so do not blindly retry
     */
    record Waited(Observed observed, long waitedMs, long walkedMs, boolean stillWalking) {
        /** Why nothing was seen, worded for an ActionResult reason. */
        String noReactionReason(Duration timeout, Duration walkCap) {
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
        Awaits.until(engine, () -> {
            long t = engine.clock().nanos();
            if (lastMoving[0]) walked[0] += t - lastPoll[0];
            lastPoll[0] = t;
            seen[0] = now();
            if (seen[0].reacted()) return true;
            Player p = state.localPlayer();
            boolean moving = p != null && p.moving();
            lastMoving[0] = moving;
            if (moving) {
                if (t >= capEnd) {
                    capped[0] = true;
                    return true;
                }
                windowEnd[0] = t + timeout.toNanos();
            }
            return t >= windowEnd[0];
        }, walkCap.plus(timeout).plusMillis(200));
        long waited = (engine.clock().nanos() - start) / 1_000_000;
        return new Waited(seen[0], waited, walked[0] / 1_000_000, capped[0] && !seen[0].reacted());
    }

    /** The inventory as it was at capture time. */
    List<Item> baselineInventory() {
        return items;
    }

    List<Integer> newGroups() {
        return state.client().openInterfaces().stream().filter(g -> !open.contains(g)).sorted().toList();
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
