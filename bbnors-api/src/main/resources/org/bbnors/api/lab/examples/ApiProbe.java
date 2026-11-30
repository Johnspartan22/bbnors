import org.bbnors.api.actions.ActionView;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;

import java.util.List;

/**
 * API diagnostics example: makes a few harmless calls (including ones that fail on purpose) and
 * prints what the action tracker recorded for each: method, parameters, result, state, duration,
 * error. The same data is in the Lab's "API log" tab.
 */
@ScriptManifest(id = "lab-api-probe", name = "API probe", author = "notkashez", category = "Test",
        description = "Calls a few API methods and prints the tracked results.")
public class ApiProbe implements Script {

    @Override
    public int loop(ScriptContext ctx) {
        ctx.inventory().interact("Item That Does Not Exist", "Eat");     // FAILED: no such item
        ctx.interact(null, "Attack");                                     // FAILED: target is null
        ctx.npcs().name("Chicken").nearest().ifPresent(n -> ctx.interact(n, "Juggle")); // FAILED: no such action
        boolean open = ctx.bank().isOpen();                               // a query, not an action: not tracked
        ctx.log().info("bank open: " + open);

        List<ActionView> log = ctx.actions().history();
        ctx.log().info("Last " + Math.min(10, log.size()) + " tracked actions (newest first):");
        log.stream().limit(10).forEach(a -> ctx.log().info("  " + a.summary()));
        return -1; // run once
    }
}
