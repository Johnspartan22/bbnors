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
 * Fights goblins, picks up their bones and buries them.
 *
 * <pre>
 *   root
 *    ├── bury     bones in inventory and not fighting  → Bury (waits until the bones are gone)
 *    ├── loot     bones on the ground nearby           → Take
 *    ├── fight    a free goblin we can walk up to      → Attack, wait for the kill
 *    ├── approach goblins nearby, all behind a fence   → walk towards one (opens the right gate)
 *    ├── travel   no goblins around                    → walk to the Lumbridge goblins
 *    └── wait
 * </pre>
 *
 * <p><b>Why burying used to "mess up":</b> the inventory slot position was read with
 * {@code client.getWidget} on the script thread, which throws an AssertionError in RuneLite (the
 * script died), and the slot grid was offset by 10/8 px. Both are fixed in the adapter. The
 * script now also waits for the bones to actually leave the inventory before the next click,
 * instead of "until idle" (which was true immediately, before the bury animation started).
 */
@ScriptManifest(id = "goblins", name = "Goblin burier", version = "1.2", author = "notkashez",
        category = Category.COMBAT,
        description = "Kills goblins, picks up the bones and buries them for Prayer XP.",
        requirements = {"Combat level ~5+ recommended"},
        startLocation = "Goblins east of the River Lum, Lumbridge",
        tags = {"combat", "prayer", "bones", "f2p"})
public final class GoblinBurier extends TreeScript {

    private int buried;
    /** Goblins wander, so an unreachable one is skipped for 30 s, not minutes. */
    private final Reach reach = new Reach(Duration.ofSeconds(30), Duration.ofSeconds(15));
    private final Reach lootReach = new Reach(Duration.ofSeconds(60), Duration.ofSeconds(30));

    private final Node root = branch("root", c -> true,
            leaf("bury", c -> !ChickenFighter.inCombat(c) && c.inventory().contains("Bones"), this::bury),
            leaf("loot", c -> !ChickenFighter.inCombat(c) && bones(c).isPresent() && !c.inventory().isFull(), this::loot),
            leaf("fight", c -> !ChickenFighter.inCombat(c) && target(c).isPresent(), this::fight),
            // Goblins around, but all behind a fence or gate: walk towards one (opens the right gate).
            leaf("approach", c -> !ChickenFighter.inCombat(c) && goblins(c).exists(), this::approach),
            leaf("travel", c -> !ChickenFighter.inCombat(c) && !c.npcs().name("Goblin").within(15).exists(), GoblinBurier::travel),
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
        return buried + " bones buried";
    }

    private static Optional<GroundItem> bones(ScriptContext c) {
        return Reach.nearest(c, c.groundItems().name("Bones").within(6));
    }

    /** Goblins that are alive and not already fighting someone else. */
    private static org.bbnors.api.query.EntityQuery<Npc> goblins(ScriptContext c) {
        return c.npcs().name("Goblin").action("Attack").within(10)
                .where(n -> !n.dead() && (!n.interacting() || n.interactingWithMe()));
    }

    /** Nearest free goblin by walking distance: one behind a fence or wall doesn't count. */
    private static Optional<Npc> target(ScriptContext c) {
        return Reach.nearest(c, goblins(c));
    }

    private int approach(ScriptContext c) {
        if (!reach.approach(c, goblins(c), "goblin")) {
            c.status("Waiting for a goblin we can reach");
            return 600;
        }
        return 100;
    }

    private int bury(ScriptContext c) {
        c.status("Burying bones");
        // Waits until the inventory changes (the bones are gone), max 3 s.
        if (c.inventory().interactAndWait("Bones", "Bury", Duration.ofSeconds(3))) {
            buried++;
            // The bury animation is ~2 ticks; the game ignores a second bury during it.
            c.waitUntil(() -> {
                Player p = c.player();
                return p != null && !p.animating();
            }).timeout(Duration.ofMillis(1500)).await();
        }
        return 100;
    }

    private int loot(ScriptContext c) {
        c.status("Picking up bones");
        GroundItem b = bones(c).orElse(null);
        if (b == null) return 100;
        long mark = c.chat().mark();
        if (c.interact(b, "Take")) {
            lootReach.started(c, b, mark, () -> !b.valid(), "bones");
        }
        return 150;
    }

    private int fight(ScriptContext c) {
        Npc goblin = target(c).orElse(null);
        if (goblin == null) return 300;
        c.status("Fighting goblin");
        c.actions().target(goblin);
        long mark = c.chat().mark();
        if (c.interact(goblin, "Attack")) {
            // On "I can't reach that!" (or two clicks that do nothing) skip this goblin for a bit.
            if (!reach.started(c, goblin, mark, () -> c.player().interacting() || !goblin.valid(), "goblin")) {
                return 100;
            }
            c.waitUntil(() -> !goblin.valid() || (!c.player().interacting() && c.idleTicks() >= 4)
                            || c.walking().unreachableSince(mark))
                    .timeout(Duration.ofSeconds(40))
                    .await();
            // Bones appear on the tick after death: give them a moment so "loot" sees them.
            c.sleep(700);
        }
        return 100;
    }

    private static int travel(ScriptContext c) {
        c.status("Walking to the goblins");
        c.walking().walkTo(Places.LUMBRIDGE_GOBLINS);
        return 300;
    }
}
