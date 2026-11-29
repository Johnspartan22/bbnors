package org.bbnors.runelite;

import net.runelite.api.Client;

import org.bbnors.api.model.Player;

import java.util.List;

/**
 * Adapts a RuneLite {@link net.runelite.api.Player} to bbnors's {@link Player}.
 *
 * <p><b>Learning notes:</b> Players are simpler than NPCs — they don't have composition data.
 * Their name comes directly from the player object. Actions on other players are context-
 * dependent (Trade, Follow, Report in most cases).
 *
 * <p><b>Thread safety:</b> All data is eagerly cached at construction time. Must only be
 * constructed on the client thread (see {@link RuneLiteActor}).
 */
final class RuneLitePlayer extends RuneLiteActor implements Player {

    private final int cachedId;
    private final String cachedName;
    private final List<String> cachedActions;

    RuneLitePlayer(net.runelite.api.Player player, Client client) {
        super(player, client);

        // Cache everything eagerly — we're on the client thread
        this.cachedId = player.getId();
        String name = player.getName();
        this.cachedName = name != null ? name : "Unknown";
        boolean isLocal = client.getLocalPlayer() == player;
        this.cachedActions = isLocal ? List.of() : List.of("Trade with", "Follow", "Report");
    }

    @Override
    public int id() {
        return cachedId;
    }

    @Override
    public String name() {
        return cachedName;
    }

    @Override
    public List<String> actions() {
        return cachedActions;
    }
}
