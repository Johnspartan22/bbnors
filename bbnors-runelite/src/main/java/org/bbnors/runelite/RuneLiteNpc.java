package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;

import org.bbnors.api.model.Npc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Adapts a RuneLite {@link NPC} to bbnors's {@link Npc}.
 *
 * <p><b>Learning notes:</b> NPC data in OSRS comes from two sources: the live NPC instance
 * (position, animation, health) and the NPC's "composition" (definition data: name, actions,
 * combat level). The composition is static data loaded from the game cache; the instance is
 * the live entity in the game world.
 *
 * <p><b>Thread safety:</b> All data is eagerly cached at construction time. Must only be
 * constructed on the client thread (see {@link RuneLiteActor}).
 */
final class RuneLiteNpc extends RuneLiteActor implements Npc {

    private final int cachedId;
    private final String cachedName;
    private final List<String> cachedActions;
    private final boolean cachedValid;

    RuneLiteNpc(NPC npc, Client client) {
        super(npc, client);

        // Cache everything eagerly — we're on the client thread
        this.cachedId = npc.getId();
        this.cachedValid = npc.getIndex() >= 0;

        // Name from composition (may call into obfuscated client)
        NPCComposition comp = npc.getTransformedComposition();
        if (comp != null) {
            String compName = comp.getName();
            this.cachedName = compName != null ? compName
                    : (npc.getName() != null ? npc.getName() : "Unknown");
        } else {
            String fallback = npc.getName();
            this.cachedName = fallback != null ? fallback : "Unknown";
        }

        // Actions from composition
        if (comp != null) {
            String[] raw = comp.getActions();
            if (raw != null) {
                List<String> out = new ArrayList<>();
                for (String a : raw) {
                    if (a != null) out.add(a);
                }
                this.cachedActions = Collections.unmodifiableList(out);
            } else {
                this.cachedActions = Collections.emptyList();
            }
        } else {
            this.cachedActions = Collections.emptyList();
        }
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

    @Override
    public boolean valid() {
        return cachedValid;
    }
}
