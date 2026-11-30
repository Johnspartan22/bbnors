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
 *    ├── fight    a free goblin nearby                 → Attack, wait for the kill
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
@ScriptManifest(id = "goblins", name = "Goblin burier", version = "1.1", author = "notkashez",
        category = Category.COMBAT,
        description = "Kills goblins, picks up the bones and buries them for Prayer XP.",
        requirements = {"Combat level ~5+ recommended"},
        startLocation = "Goblins east of the River Lum, Lumbridge",
        tags = {"combat", "prayer", "bones", "f2p"})
public final class GoblinBurier extends TreeScript {

    private int buried;

    private final Node root = branch("root", c -> true,
            leaf("bury", c -> !ChickenFighter.inCombat(c) && c.inventory().contains("Bones"), this::bury),
            leaf("loot", c -> !ChickenFighter.inCombat(c) && bones(c).isPresent() && !c.inventory().isFull(), GoblinBurier::loot),
            leaf("fight", c -> !ChickenFighter.inCombat(c) && target(c).isPresent(), GoblinBurier::fight),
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
        return c.groundItems().name("Bones").within(6).nearest();
    }

    private static Optional<Npc> target(ScriptContext c) {
        return c.npcs().name("Goblin").action("Attack").within(10)
                .where(n -> !n.dead() && (!n.interacting() || n.interactingWithMe()))
                .nearest();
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

    private static int loot(ScriptContext c) {
        c.status("Picking up bones");
        GroundItem b = bones(c).orElseThrow();
        if (c.interact(b, "Take")) {
            c.waitUntil(() -> !b.valid()).timeout(Duration.ofSeconds(6))
                    .resetWhile(() -> c.player().moving()).await();
        }
        return 150;
    }

    private static int fight(ScriptContext c) {
        Npc goblin = target(c).orElse(null);
        if (goblin == null) return 300;
        c.status("Fighting goblin");
        c.actions().target(goblin);
        if (c.interact(goblin, "Attack")) {
            c.waitUntil(() -> c.player().interacting() || !goblin.valid())
                    .timeout(Duration.ofSeconds(3))
                    .resetWhile(() -> c.player().moving())
                    .await();
            c.waitUntil(() -> !goblin.valid() || (!c.player().interacting() && c.idleTicks() >= 4))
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
