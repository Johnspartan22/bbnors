package org.bbnors.examples;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.model.Item;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;

import java.time.Duration;
import java.util.Optional;

/**
 * One-shot, harmless click test of the 2026-12-02 API in the live client: examines the first
 * inventory item, selects it with "Use", deselects it, and, if a dialogue is already open when
 * started, continues it once. Logs every {@link ActionResult} and stops. Nothing is used,
 * dropped or traded.
 */
@ScriptManifest(id = "api-smoke", name = "API smoke test", version = "1.0", author = "bbnors",
        category = Category.UTILITY,
        description = "Examines, selects and deselects one inventory item (and continues an open dialogue once), logging results.")
public final class ApiSmoke implements Script {

    @Override
    public int loop(ScriptContext ctx) {
        ctx.status("API smoke test");
        if (ctx.dialogue().isOpen()) {
            ctx.log().info("dialogue before: " + ctx.dialogue().state());
            if (ctx.dialogue().canContinue()) {
                log(ctx, "dialogue.continueDialogue", ctx.dialogue().continueDialogue());
                ctx.log().info("dialogue after: " + ctx.dialogue().state());
            }
        }
        Optional<Item> first = ctx.inventory().items().stream().findFirst();
        if (first.isEmpty()) {
            ctx.log().warn("inventory is empty: put any item in it and start again");
            return -1;
        }
        Item item = first.get();
        log(ctx, "inventory.examine(" + item.name() + ")", ctx.inventory().examine(item.id()));
        ctx.sleep(600);
        log(ctx, "inventory.select(" + item.name() + ")", ctx.inventory().select(item));
        ctx.log().info("selected() = " + ctx.inventory().selected().map(Item::toString).orElse("none")
                + ", hasSelection() = " + ctx.inventory().hasSelection());
        ctx.sleep(600);
        log(ctx, "inventory.deselect()", ctx.inventory().deselect());
        ctx.log().info("after deselect: hasSelection() = " + ctx.inventory().hasSelection());
        ctx.log().info("wait check: " + ctx.waitFor(ctx.conditions().ticksPassed(2), Duration.ofSeconds(3)));
        ctx.log().info("api-smoke done");
        return -1;
    }

    private static void log(ScriptContext ctx, String what, ActionResult r) {
        String line = what + " -> " + r + " [attempted=" + r.attempted() + " accepted=" + r.accepted() + " verified=" + r.verified() + "]";
        if (r.verified()) ctx.log().info(line);
        else ctx.log().warn(line);
    }
}
