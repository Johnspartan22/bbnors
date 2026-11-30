package org.bbnors.examples;

import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;
import org.bbnors.api.script.TreeScript;
import org.bbnors.api.web.Places;
import org.bbnors.engine.timing.TimingProfiles;

import java.time.Duration;
import java.util.Optional;

/**
 * Attacks chickens and loots feathers.
 *
 * <p><b>How it decides it's "done" with a chicken (DreamBot-style):</b> after clicking Attack it
 * waits until the chicken is dead ({@code valid()} turns false the moment it dies) <i>or</i> the
 * player has stopped fighting for a few ticks (chicken stolen, out of reach). It does not use a
 * single {@code idle()} check: in OSRS the attack animation drops to -1 between swings, so
 * "idle for one tick" happens all the time mid-fight. {@code idleTicks()} counts consecutive idle
 * ticks, which is the reliable signal.
 */
@ScriptManifest(id = "chickens", name = "Chicken fighter", version = "1.1", author = "notkashez",
        category = Category.COMBAT,
        description = "Attacks chickens and picks up the feathers they drop. Walks to the Lumbridge chickens if none are nearby.",
        requirements = {"Nothing - any combat level"},
        startLocation = "Lumbridge chicken pen (or anywhere connected to the web)",
        tags = {"combat", "feathers", "f2p", "starter"})
public final class ChickenFighter extends TreeScript {

    private int kills;

    private final Node root = branch("root", c -> true,
            leaf("loot", c -> !inCombat(c) && feathers(c).isPresent() && !c.inventory().isFull(), this::loot),
            leaf("fight", c -> !inCombat(c) && target(c).isPresent(), this::fight),
            leaf("travel", c -> !inCombat(c) && !c.npcs().name("Chicken").within(15).exists(), ChickenFighter::travel),
            leaf("wait", c -> {
                c.sleepProfile(TimingProfiles.ACTION_REACTION);
                return 300;
            }));

    @Override
    protected Node root() {
        return root;
    }

    @Override
    public String status() {
        return kills + " chickens killed";
    }

    static boolean inCombat(ScriptContext c) {
        Player me = c.player();
        if (me == null) return true; // no snapshot yet: do nothing this loop
        if (me.interacting() && c.idleTicks() < 4) return true;
        // Something is attacking us (e.g. we got aggro'd while looting).
        return c.npcs().where(n -> n.interactingWithMe() && n.valid()).within(2).exists();
    }

    /** Nearest chicken that is alive and not already fighting someone else. */
    private static Optional<Npc> target(ScriptContext c) {
        return c.npcs().name("Chicken").action("Attack").within(10)
                .where(n -> !n.dead() && (!n.interacting() || n.interactingWithMe()))
                .nearest();
    }

    private static Optional<GroundItem> feathers(ScriptContext c) {
        return c.groundItems().name("Feather").within(6).nearest();
    }

    private int loot(ScriptContext c) {
        c.status("Looting feathers");
        GroundItem f = feathers(c).orElseThrow();
        if (c.interact(f, "Take")) {
            // valid() is live: returns as soon as the feathers are picked up.
            c.waitUntil(() -> !f.valid()).timeout(Duration.ofSeconds(6))
                    .resetWhile(() -> c.player().moving()).await();
        }
        return 150;
    }

    private int fight(ScriptContext c) {
        Npc chicken = target(c).orElse(null);
        if (chicken == null) return 300;
        c.status("Attacking chicken");
        c.actions().target(chicken); // highlight it for the whole fight, not just the click
        if (c.interact(chicken, "Attack")) {
            // 1) wait for the fight to actually start (walking there counts as progress)
            c.waitUntil(() -> c.player().interacting() || !chicken.valid())
                    .timeout(Duration.ofSeconds(3))
                    .resetWhile(() -> c.player().moving())
                    .await();
            // 2) wait for the kill, or for us to have stopped fighting for ~2.4 s
            c.status("Fighting chicken");
            c.waitUntil(() -> !chicken.valid() || (!c.player().interacting() && c.idleTicks() >= 4))
                    .timeout(Duration.ofSeconds(30))
                    .await();
            if (!chicken.valid()) kills++;
            c.sleepProfile(TimingProfiles.ACTION_REACTION); // short human pause, not a fixed 15 s
        }
        return 100;
    }

    private static int travel(ScriptContext c) {
        c.status("Walking to the chickens");
        c.walking().walkTo(Places.LUMBRIDGE_CHICKENS);
        return 300;
    }
}
