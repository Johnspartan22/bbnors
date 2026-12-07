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
 *
 * <p><b>Fences:</b> chickens and feathers are picked by walking distance ({@link Reach}), so one
 * on the far side of a fence is ignored, and one the game says it can't reach is skipped for 30 s.
 */
@ScriptManifest(id = "chickens", name = "Chicken fighter", version = "1.2", author = "notkashez",
        category = Category.COMBAT,
        description = "Attacks chickens and picks up the feathers they drop. Walks to the Lumbridge chickens if none are nearby.",
        requirements = {"Nothing - any combat level"},
        startLocation = "Lumbridge chicken pen (or anywhere connected to the web)",
        tags = {"combat", "feathers", "f2p", "starter"})
public final class ChickenFighter extends TreeScript {

    private int kills;
    /** Chickens wander, so an unreachable one is skipped for 30 s, not minutes. */
    private final Reach reach = new Reach(Duration.ofSeconds(30), Duration.ofSeconds(15));
    private final Reach lootReach = new Reach(Duration.ofSeconds(60), Duration.ofSeconds(30));

    private final Node root = branch("root", c -> true,
            leaf("loot", c -> !inCombat(c) && feathers(c).isPresent() && !c.inventory().isFull(), this::loot),
            leaf("fight", c -> !inCombat(c) && target(c).isPresent(), this::fight),
            // Chickens around, but all behind a fence or gate: walk towards one (opens the right gate).
            leaf("approach", c -> !inCombat(c) && chickens(c).exists(), this::approach),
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

    /** Chickens that are alive and not already fighting someone else. */
    private static org.bbnors.api.query.EntityQuery<Npc> chickens(ScriptContext c) {
        return c.npcs().name("Chicken").action("Attack").within(10)
                .where(n -> !n.dead() && (!n.interacting() || n.interactingWithMe()));
    }

    /** Nearest free chicken by walking distance: one behind a fence doesn't count. */
    private static Optional<Npc> target(ScriptContext c) {
        return Reach.nearest(c, chickens(c));
    }

    private static Optional<GroundItem> feathers(ScriptContext c) {
        return Reach.nearest(c, c.groundItems().name("Feather").within(6));
    }

    private int approach(ScriptContext c) {
        if (!reach.approach(c, chickens(c), "chicken")) {
            c.status("Waiting for a chicken we can reach");
            return 600;
        }
        return 100;
    }

    private int loot(ScriptContext c) {
        c.status("Looting feathers");
        GroundItem f = feathers(c).orElse(null);
        if (f == null) return 100;
        long mark = c.chat().mark();
        if (c.interact(f, "Take")) {
            // valid() is live: true until the feathers are picked up.
            lootReach.started(c, f, mark, () -> !f.valid(), "feathers");
        }
        return 150;
    }

    private int fight(ScriptContext c) {
        Npc chicken = target(c).orElse(null);
        if (chicken == null) return 300;
        c.status("Attacking chicken");
        c.actions().target(chicken); // highlight it for the whole fight, not just the click
        long mark = c.chat().mark();
        if (c.interact(chicken, "Attack")) {
            // 1) wait for the fight to actually start (walking there counts as progress). On
            //    "I can't reach that!" (or two clicks that do nothing) skip this chicken for a bit.
            if (!reach.started(c, chicken, mark, () -> c.player().interacting() || !chicken.valid(), "chicken")) {
                return 100;
            }
            // 2) wait for the kill, or for us to have stopped fighting for ~2.4 s
            c.status("Fighting chicken");
            c.waitUntil(() -> !chicken.valid() || (!c.player().interacting() && c.idleTicks() >= 4)
                            || c.walking().unreachableSince(mark))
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
