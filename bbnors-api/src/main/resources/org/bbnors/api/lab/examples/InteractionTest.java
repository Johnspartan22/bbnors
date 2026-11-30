import org.bbnors.api.lab.LabTestScript;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Npc;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;

import java.time.Duration;
import java.util.Optional;

/**
 * Interaction API test: find an NPC and an object by name, interact, verify the effect from game
 * state, and check that invalid targets fail cleanly. EDIT the names/actions for where you stand.
 * The target highlight should outline each target while it is being acted on.
 */
@ScriptManifest(id = "lab-interaction-test", name = "Interaction test", author = "notkashez", category = "Test",
        description = "Finds and interacts with an NPC and a game object, then tests invalid targets.")
public class InteractionTest extends LabTestScript {

    static final String NPC_NAME = "Chicken";
    static final String NPC_ACTION = "Attack";
    static final String OBJECT_NAME = "Tree";
    static final String OBJECT_ACTION = "Chop down";

    @Override
    protected void run(ScriptContext c) {
        section(c, "Find NPC '" + NPC_NAME + "'");
        Optional<Npc> npc = c.npcs().name(NPC_NAME).action(NPC_ACTION).within(15).nearest();
        if (check(c, "NPC found", npc.isPresent(), npc.map(n -> n.name() + " at " + n.tile()).orElse("none within 15 tiles"))) {
            c.actions().target(npc.get());
            boolean clicked = c.interact(npc.get(), NPC_ACTION);
            check(c, NPC_ACTION + " click delivered", clicked, "");
            boolean effect = c.waitUntil(() -> c.player().interacting() || !npc.get().valid())
                    .timeout(Duration.ofSeconds(5)).resetWhile(() -> c.player().moving()).await().satisfied();
            check(c, "player is interacting (game confirmed)", effect, "interacting with " + c.player().interactingName());
            c.waitUntil(() -> !npc.get().valid() || c.idleTicks() >= 4).timeout(Duration.ofSeconds(30)).await();
        }

        section(c, "Find object '" + OBJECT_NAME + "'");
        Optional<GameObject> obj = c.objects().name(OBJECT_NAME).action(OBJECT_ACTION).within(15).nearest();
        if (check(c, "object found", obj.isPresent(), obj.map(o -> o.name() + " at " + o.tile()).orElse("none within 15 tiles"))) {
            c.actions().target(obj.get());
            boolean clicked = c.interact(obj.get(), OBJECT_ACTION);
            check(c, OBJECT_ACTION + " click delivered", clicked, "");
            boolean anim = c.waitUntil(() -> c.player().animating())
                    .timeout(Duration.ofSeconds(6)).resetWhile(() -> c.player().moving()).await().satisfied();
            check(c, "player started animating (game confirmed)", anim, "animation " + c.player().animation());
        }

        section(c, "Invalid targets");
        check(c, "interact(null) fails", !c.interact(null, "Attack"), "");
        npc.ifPresent(n -> check(c, "unknown action fails", !c.interact(n, "Juggle"), "reason in API log"));
        check(c, "query for a missing name is empty", c.npcs().name("No Such Npc 123").nearest().isEmpty(), "");
    }
}
