package org.bbnors.api.game;

import org.bbnors.api.model.ChatMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Recent chatbox messages (a bounded history kept by the adapter, newest last). Mostly useful
 * for server feedback that has no other signal:
 * <pre>{@code
 *   long mark = ctx.chat().mark();
 *   ctx.interact(rock, "Mine");
 *   ctx.waitUntil(() -> ctx.player().animating() || ctx.chat().gameSince(mark, "no ore", "need a pickaxe"))
 *      .timeout(Duration.ofSeconds(3)).await();
 * }</pre>
 */
public final class Chat {

    /**
     * Lower-case fragments of game messages that mean "the game refused / nothing happened". Used by
     * use-on, production and NPC services to fail fast with the game's own words as the reason.
     */
    public static final List<String> REFUSAL_HINTS = List.of(
            "nothing interesting happens", "not enough", "don't have enough", "do not have enough",
            "inventory space", "free inventory", "you need", "you can't", "you cannot", "can't afford",
            "cannot afford", "not have the", "don't have any", "haven't got");

    private final GameState state;

    public Chat(GameState state) {
        this.state = state;
    }

    /** All retained messages, oldest first. */
    public List<ChatMessage> messages() {
        List<ChatMessage> m = state.client().chatMessages();
        return m != null ? m : List.of();
    }

    /** Sequence number of the newest message (0 if none). Messages after a mark have {@code seq > mark}. */
    public long mark() {
        List<ChatMessage> m = messages();
        return m.isEmpty() ? 0 : m.get(m.size() - 1).seq();
    }

    /** Messages that arrived after {@code mark}, oldest first. */
    public List<ChatMessage> since(long mark) {
        List<ChatMessage> m = messages();
        List<ChatMessage> out = new ArrayList<>();
        for (int i = m.size() - 1; i >= 0 && m.get(i).seq() > mark; i--) {
            out.add(0, m.get(i));
        }
        return out;
    }

    public Optional<ChatMessage> last() {
        List<ChatMessage> m = messages();
        return m.isEmpty() ? Optional.empty() : Optional.of(m.get(m.size() - 1));
    }

    /** Newest game (server) message. */
    public Optional<ChatMessage> lastGame() {
        List<ChatMessage> m = messages();
        for (int i = m.size() - 1; i >= 0; i--) {
            if (m.get(i).type() == ChatMessage.Type.GAME) return Optional.of(m.get(i));
        }
        return Optional.empty();
    }

    /** True if a game message after {@code mark} contains any of {@code fragments} (case-insensitive). */
    public boolean gameSince(long mark, String... fragments) {
        return firstGameSince(mark, fragments).isPresent();
    }

    /** First game message after {@code mark} containing any of {@code fragments}. */
    public Optional<ChatMessage> firstGameSince(long mark, String... fragments) {
        for (ChatMessage c : since(mark)) {
            if (c.type() != ChatMessage.Type.GAME) continue;
            for (String f : fragments) {
                if (c.contains(f)) return Optional.of(c);
            }
        }
        return Optional.empty();
    }

    /** Newest message (any type) whose text matches {@code regex}. */
    public Optional<ChatMessage> lastMatching(Pattern regex) {
        List<ChatMessage> m = messages();
        for (int i = m.size() - 1; i >= 0; i--) {
            if (regex.matcher(m.get(i).text()).find()) return Optional.of(m.get(i));
        }
        return Optional.empty();
    }
}
