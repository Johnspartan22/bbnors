package org.bbnors.runelite;

import net.runelite.api.ChatMessageType;
import org.bbnors.api.model.ChatMessage;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Which RuneLite chat types count as GAME (responses to the player's own actions). No live client. */
public class ChatTypeTest {

    @Test
    public void responsesToThePlayerAreGame() {
        assertEquals(ChatMessage.Type.GAME, RuneLiteGameClient.chatType(ChatMessageType.GAMEMESSAGE));
        assertEquals(ChatMessage.Type.GAME, RuneLiteGameClient.chatType(ChatMessageType.SPAM));
        assertEquals(ChatMessage.Type.GAME, RuneLiteGameClient.chatType(ChatMessageType.ITEM_EXAMINE));
        assertEquals(ChatMessage.Type.GAME, RuneLiteGameClient.chatType(ChatMessageType.MESBOX));
    }

    @Test
    public void broadcastsAndWelcomeAreNotGame() {
        // A world broadcast is not a reaction to the script's click, and must not read as a refusal.
        assertEquals(ChatMessage.Type.OTHER, RuneLiteGameClient.chatType(ChatMessageType.BROADCAST));
        assertEquals(ChatMessage.Type.OTHER, RuneLiteGameClient.chatType(ChatMessageType.WELCOME));
    }

    @Test
    public void playerChatKeepsItsCategory() {
        assertEquals(ChatMessage.Type.PUBLIC, RuneLiteGameClient.chatType(ChatMessageType.PUBLICCHAT));
        assertEquals(ChatMessage.Type.PRIVATE, RuneLiteGameClient.chatType(ChatMessageType.PRIVATECHAT));
        assertEquals(ChatMessage.Type.CLAN, RuneLiteGameClient.chatType(ChatMessageType.CLAN_CHAT));
        assertEquals(ChatMessage.Type.TRADE, RuneLiteGameClient.chatType(ChatMessageType.TRADEREQ));
        assertEquals(ChatMessage.Type.OTHER, RuneLiteGameClient.chatType(null));
    }
}
