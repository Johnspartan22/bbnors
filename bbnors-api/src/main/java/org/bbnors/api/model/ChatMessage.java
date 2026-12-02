package org.bbnors.api.model;

/**
 * One line from the chatbox, tags stripped.
 *
 * @param seq    monotonic sequence number (unique per session, increases by 1 per message); use
 *               it with {@link org.bbnors.api.game.Chat#mark()} to ask "what arrived after my click?"
 * @param tick   game tick the message arrived on
 * @param type   coarse message category
 * @param sender player name for chat messages, empty for game messages
 * @param text   message text without colour/image tags
 */
public record ChatMessage(long seq, int tick, Type type, String sender, String text) {

    public ChatMessage {
        sender = sender == null ? "" : sender;
        text = text == null ? "" : text;
    }

    /** Coarse category. Most script logic only cares about {@link #GAME} (server feedback). */
    public enum Type {
        /** Server feedback: "You get some iron ore.", "There is no ore currently available in this rock." */
        GAME,
        PUBLIC,
        PRIVATE,
        CLAN,
        TRADE,
        OTHER
    }

    /** Case-insensitive substring check on {@link #text()}. */
    public boolean contains(String fragment) {
        return fragment != null && text.toLowerCase().contains(fragment.toLowerCase());
    }
}
