package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;

import org.bbnors.api.model.Npc;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Adapts a RuneLite {@link NPC} to bbnors's {@link Npc}. Constructed on the client thread only.
 *
 * <p>{@link #valid()} is live and turns false as soon as the NPC dies (death animation) or leaves
 * the scene, so {@code waitUntil(() -> !npc.valid())} returns the moment the kill happens.
 */
final class RuneLiteNpc extends RuneLiteActor implements Npc {

    private final int cachedId;
    private final int cachedIndex;
    private final String cachedName;
    private final List<String> cachedActions;

    RuneLiteNpc(NPC npc, Client client, RuneLiteGameClient gameClient, Rectangle viewport) {
        super(npc, client, gameClient, viewport);
        this.cachedId = npc.getId();
        this.cachedIndex = npc.getIndex();

        NPCComposition comp = npc.getTransformedComposition();
        String name = comp != null ? comp.getName() : null;
        if (name == null || name.equals("null")) name = npc.getName();
        this.cachedName = name != null ? name.replaceAll("<[^>]+>", "") : "Unknown";

        List<String> out = new ArrayList<>();
        if (comp != null && comp.getActions() != null) {
            for (String a : comp.getActions()) {
                if (a != null) out.add(a);
            }
        }
        this.cachedActions = Collections.unmodifiableList(out);
    }

    @Override
    public int id() {
        return cachedId;
    }

    @Override
    public int index() {
        return cachedIndex;
    }

    @Override
    public String name() {
        return cachedName;
    }

    @Override
    public List<String> actions() {
        return cachedActions;
    }

    @Override
    public boolean dead() {
        RuneLiteNpc now = gameClient.latest(actor) instanceof RuneLiteNpc n ? n : this;
        return now.deadNow();
    }

    @Override
    public boolean interactingWithMe() {
        return interactingWithLocal();
    }

    /** Live: false once the NPC has died or despawned. */
    @Override
    public boolean valid() {
        Object now = gameClient.latest(actor);
        return now instanceof RuneLiteNpc n && !n.deadNow();
    }
}
