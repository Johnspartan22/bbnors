package org.bbnors.examples;

import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Npc;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.TreeScript;
import org.bbnors.engine.timing.TimingProfiles;

import java.time.Duration;
import java.util.Optional;

/**
 * Example {@link TreeScript}: fight goblins, pick up their bones and bury them.
 *
 * <p>Decision tree:
 * <pre>
 *   root
 *    ├── bury       has "Bones" in inventory          → Bury
 *    ├── loot       bones on the ground nearby         → Take
 *    ├── fight      idle and a goblin is nearby        → Attack nearest goblin
 *    └── wait       otherwise                          → short reaction pause
 * </pre>
 *
 * <p><b>Priority order matters:</b> burying comes first so the inventory doesn't fill up
 * with bones. Looting comes before fighting so bones aren't left behind. If you want to
 * skip burying and just loot, remove the "bury" leaf — the script keeps working.
 */
@ScriptManifest(id = "goblins", name = "Goblin burier", category = "example",
        description = "Kills goblins, picks up bones and buries them for Prayer XP.")
public final class GoblinBurier extends TreeScript {

    private final Node root = branch("root", c -> true,
            // 1. Bury any bones we're holding (keeps inventory free)
            leaf("bury", c -> c.inventory().contains("Bones"), GoblinBurier::bury),
            // 2. Pick up bones on the ground before they despawn
            leaf("loot", c -> bones(c).isPresent() && !c.inventory().isFull(), GoblinBurier::loot),
            // 3. Attack a nearby goblin if we're idle
            leaf("fight", c -> c.player().idle() && c.npcs().name("Goblin").within(8).exists(), GoblinBurier::fight),
            // 4. Nothing to do — short pause before re-checking
            leaf("wait", c -> {
                c.sleepProfile(TimingProfiles.ACTION_REACTION);
                return 300;
            }));

    @Override
    protected Node root() {
        return root;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static Optional<GroundItem> bones(ScriptContext c) {
        return c.groundItems().name("Bones").within(6).nearest();
    }

    private static int bury(ScriptContext c) {
        if (c.inventory().interact("Bones", "Bury")) {
            // Wait for the bury animation to finish (~1.2 s)
            c.waitUntil(() -> c.player().idle())
                    .timeout(Duration.ofSeconds(3))
                    .await();
        }
        return 200;
    }

    private static int loot(ScriptContext c) {
        GroundItem b = bones(c).orElseThrow();
        if (c.interact(b, "Take")) {
            c.waitUntil(() -> !b.valid()).timeout(Duration.ofSeconds(6)).await();
        }
        return 200;
    }

    private static int fight(ScriptContext c) {
        Npc goblin = c.npcs().name("Goblin").action("Attack").within(8).nearest().orElse(null);
        if (goblin != null && c.interact(goblin, "Attack")) {
            // Wait until the goblin dies or we lose our target
            c.waitUntil(() -> !goblin.valid()).timeout(Duration.ofSeconds(15)).await();
        }
        return 300;
    }
}
