package org.bbnors.examples;

import org.bbnors.api.actions.ActionResult;
import org.bbnors.api.game.InventorySnapshot;
import org.bbnors.api.model.Item;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * One-shot, harmless click test of the interaction API in the live client: examines the first
 * inventory item, selects it with "Use", deselects it, and, if a dialogue is already open when
 * started, continues it once. Nothing is used, dropped or traded.
 *
 * <p>Every step logs a {@code SMOKE} line with the ActionResult (attempted / accepted / verified,
 * reason, detail), the inventory change it caused (should be none) and the selection state; the
 * run ends with a {@code SMOKE SUMMARY} block. Send that block when reporting results.
 */
@ScriptManifest(id = "api-smoke", name = "API smoke test", version = "1.1", author = "bbnors",
        category = Category.UTILITY,
        description = "Examines, selects and deselects one inventory item (and continues an open dialogue once), logging results.")
public final class ApiSmoke implements Script {

    private final List<String> summary = new ArrayList<>();

    @Override
    public int loop(ScriptContext ctx) {
        ctx.status("API smoke test");
        summary.clear();
        if (ctx.dialogue().isOpen()) {
            ctx.log().info("SMOKE dialogue before: " + ctx.dialogue().state());
            if (ctx.dialogue().canContinue()) {
                step(ctx, "dialogue.continueDialogue", () -> ctx.dialogue().continueDialogue());
                ctx.log().info("SMOKE dialogue after: " + ctx.dialogue().state());
            }
        }
        Optional<Item> first = ctx.inventory().items().stream().findFirst();
        if (first.isEmpty()) {
            ctx.log().warn("SMOKE inventory is empty: put any item in it and start again");
            return -1;
        }
        Item item = first.get();
        ctx.log().info("SMOKE item under test: " + item);
        step(ctx, "inventory.examine(" + item.name() + ")", () -> ctx.inventory().examine(item.id()));
        ctx.sleep(600);
        step(ctx, "inventory.select(" + item.name() + ")", () -> ctx.inventory().select(item));
        ctx.log().info("SMOKE selected() = " + ctx.inventory().selected().map(Item::toString).orElse("none")
                + ", hasSelection() = " + ctx.inventory().hasSelection());
        ctx.sleep(600);
        step(ctx, "inventory.deselect()", () -> ctx.inventory().deselect());
        ctx.log().info("SMOKE after deselect: hasSelection() = " + ctx.inventory().hasSelection());
        ctx.log().info("SMOKE wait check: " + ctx.waitFor(ctx.conditions().ticksPassed(2), Duration.ofSeconds(3)));

        StringBuilder sb = new StringBuilder("SMOKE SUMMARY (" + summary.size() + " steps)\n");
        summary.forEach(l -> sb.append("  ").append(l).append('\n'));
        ctx.log().info(sb.toString());
        ctx.log().info("api-smoke done");
        return -1;
    }

    private void step(ScriptContext ctx, String what, Supplier<ActionResult> action) {
        InventorySnapshot before = ctx.services().snapshot();
        ActionResult r = action.get();
        InventorySnapshot.InventoryDelta delta = ctx.services().snapshot().diff(before);
        String line = (r.verified() ? "PASS " : "FAIL ") + what + " -> " + r.status()
                + " [attempted=" + r.attempted() + " accepted=" + r.accepted() + " verified=" + r.verified() + "]"
                + (r.reason().isEmpty() || r.verified() ? "" : " reason='" + r.reason() + "'")
                + (r.detail().isEmpty() ? "" : " detail='" + r.detail() + "'")
                + " inventory=" + delta + " selection=" + ctx.inventory().selected().map(Item::name).orElse("none");
        summary.add(line);
        if (r.verified()) ctx.log().info("SMOKE " + line);
        else ctx.log().warn("SMOKE " + line);
    }
}
