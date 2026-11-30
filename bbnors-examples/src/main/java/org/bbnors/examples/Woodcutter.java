package org.bbnors.examples;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;
import org.bbnors.api.script.TaskScript;
import org.bbnors.engine.timing.TimingProfiles;

import java.time.Duration;
import java.util.Optional;

/**
 * Chops the nearest tree; when the inventory is full, walks to the nearest bank (via the web if
 * needed), deposits everything except the axe, and walks back to where it started.
 *
 * <p><b>Chop timing:</b> after clicking, wait for the chop animation to start (walking to the
 * tree resets the timer), then wait until the tree is gone (it turns into a stump: the old
 * object's {@code valid()} goes false), the inventory is full, or we've been idle for 3 ticks.
 */
@ScriptManifest(id = "woodcutter", name = "Woodcutter", version = "1.1", author = "notkashez",
        category = Category.SKILLING,
        description = "Chops normal trees and banks the logs at the nearest bank, then comes back.",
        requirements = {"An axe (inventory or equipped)"},
        startLocation = "Any normal trees on the web, e.g. west of Lumbridge castle or near Draynor",
        tags = {"woodcutting", "banking", "f2p", "logs"})
public final class Woodcutter extends TaskScript {

    static final String[] AXES = {"Bronze axe", "Iron axe", "Steel axe", "Black axe", "Mithril axe",
            "Adamant axe", "Rune axe", "Dragon axe"};
    private static final String TREE = "Tree";

    private int trips;
    private Tile home;

    public Woodcutter() {
        add(new Bank(), new Return(), new Chop());
    }

    @Override
    public void onStart(ScriptContext ctx) {
        home = ctx.player() != null ? ctx.player().tile() : null;
        ctx.log().info("Woodcutter starting at " + home);
    }

    @Override
    public void onStop(ScriptContext ctx) {
        ctx.log().info("Woodcutter stopped after " + trips + " bank trips");
    }

    @Override
    public String status() {
        return trips + " loads banked";
    }

    private final class Bank implements Task {
        public String name() { return "bank"; }

        public int priority() { return 10; }

        public boolean accept(ScriptContext c) {
            return c.inventory().isFull() || (c.bank().isOpen() && c.inventory().contains("Logs"));
        }

        public int execute(ScriptContext c) {
            c.status("Banking");
            if (!c.bank().isOpen()) {
                return c.bank().openNearest() ? 200 : 1500;
            }
            // Planned steps show in the action-queue overlay until they run.
            ActionTracker a = c.actions();
            ActionTracker.Action deposit = a.enqueue("bank", "Deposit everything except the axe");
            ActionTracker.Action close = a.enqueue("bank", "Close bank");
            if (a.run(deposit, () -> c.bank().depositAllExcept(AXES), true)) {
                trips++;
            }
            a.run(close, () -> c.bank().close(), true);
            c.sleepProfile(TimingProfiles.ACTION_REACTION);
            return 100;
        }
    }

    /** After banking: go back to the trees we started at. */
    private final class Return implements Task {
        public String name() { return "return"; }

        public int priority() { return 5; }

        public boolean accept(ScriptContext c) {
            Tile me = c.player() != null ? c.player().tile() : null;
            if (home == null && me != null) {
                home = me; // onStart can run before the first snapshot
            }
            return home != null && me != null && !c.inventory().isFull()
                    && !c.objects().name(TREE).action("Chop down").within(12).exists()
                    && (me.plane() != home.plane() || me.steps(home) > 12);
        }

        public int execute(ScriptContext c) {
            c.status("Walking back to the trees");
            c.walking().walkTo(home, 5, Duration.ofMinutes(5));
            return 200;
        }
    }

    private static final class Chop implements Task {
        public String name() { return "chop"; }

        public boolean accept(ScriptContext c) {
            return !c.inventory().isFull() && c.idleTicks() >= 2;
        }

        public int execute(ScriptContext c) {
            Optional<GameObject> found = c.objects().name(TREE).action("Chop down").within(20).nearest();
            if (found.isEmpty()) {
                c.status("Waiting for trees to respawn");
                return 600;
            }
            GameObject tree = found.get();
            if (!tree.onScreen() && c.player().tile().distance(tree.tile()) > 6) {
                c.walking().walkTo(tree.tile(), 3, Duration.ofSeconds(30));
            }
            c.status("Chopping");
            c.actions().target(tree);
            if (c.interact(tree, "Chop down")) {
                boolean started = c.waitUntil(() -> c.player().animating())
                        .timeout(Duration.ofSeconds(4))
                        .resetWhile(() -> c.player().moving())
                        .await().satisfied();
                if (started) {
                    int logs = c.inventory().count("Logs");
                    c.waitUntil(() -> !tree.valid() || c.inventory().isFull() || c.idleTicks() >= 3)
                            .timeout(Duration.ofSeconds(90))
                            .await();
                    if (c.inventory().count("Logs") > logs) c.log().debug(() -> "got logs");
                }
            }
            c.sleepProfile(TimingProfiles.ACTION_REACTION);
            return 100;
        }
    }
}
