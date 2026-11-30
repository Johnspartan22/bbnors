package org.bbnors.runelite;

import net.runelite.api.Client;

import org.bbnors.api.model.Player;

import java.awt.Rectangle;
import java.util.List;

/** Adapts a RuneLite {@link net.runelite.api.Player}. Constructed on the client thread only. */
final class RuneLitePlayer extends RuneLiteActor implements Player {

    private final int cachedId;
    private final String cachedName;
    private final List<String> cachedActions;

    RuneLitePlayer(net.runelite.api.Player player, Client client, RuneLiteGameClient gameClient, Rectangle viewport) {
        super(player, client, gameClient, viewport);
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
