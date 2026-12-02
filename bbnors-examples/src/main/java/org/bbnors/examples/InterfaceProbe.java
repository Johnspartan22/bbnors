package org.bbnors.examples;

import org.bbnors.api.game.Dialogue;
import org.bbnors.api.game.Production;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;

import java.util.HashSet;
import java.util.Set;

/**
 * Read-only check of the 2026-12-02 interface API in the live client. Never clicks. Every 1.5 s
 * it logs: newly opened interface groups (with a full component dump the first time each one
 * opens), the dialogue state, production options and the "Use" selection.
 *
 * <p>How to verify: talk to an NPC, open a Make-X menu (e.g. knife on logs), the tanner, a shop,
 * an "Enter amount" prompt, and select an item with Use; compare the log with the screen.
 */
@ScriptManifest(id = "interface-probe", name = "Interface probe", version = "1.0", author = "bbnors",
        category = Category.UTILITY,
        description = "Logs open interfaces, dialogue, production options and item selection. Does not click.")
public final class InterfaceProbe implements Script {

    private Set<Integer> lastOpen = Set.of();
    private final Set<Integer> dumped = new HashSet<>();
    private String lastDialogue = "";
    private String lastSelection = "";

    @Override
    public void onStart(ScriptContext ctx) {
        lastOpen = ctx.interfaces().open();
        ctx.log().info("interface-probe started; open: " + lastOpen);
    }

    @Override
    public int loop(ScriptContext ctx) {
        ctx.status("Probing interfaces");
        Set<Integer> open = ctx.interfaces().open();
        if (!open.equals(lastOpen)) {
            Set<Integer> added = new HashSet<>(open);
            added.removeAll(lastOpen);
            Set<Integer> removed = new HashSet<>(lastOpen);
            removed.removeAll(open);
            ctx.log().info("interfaces opened " + added + " closed " + removed + " -> " + open);
            for (int g : added) {
                if (dumped.add(g)) {
                    ctx.log().info(ctx.interfaces().tree(g).map(InterfaceTree::dump).orElse("group " + g + ": no tree"));
                }
            }
            lastOpen = open;
        }
        Dialogue.State d = ctx.dialogue().state();
        if (!d.toString().equals(lastDialogue)) {
            ctx.log().info("dialogue: " + d);
            lastDialogue = d.toString();
        }
        if (ctx.production().isOpen()) {
            ctx.log().info("production (group " + ctx.production().openGroup() + "): "
                    + ctx.production().options().stream().map(Production.Option::label).toList());
        }
        String sel = ctx.inventory().selected().map(i -> i.name() + " (slot " + i.slot() + ")")
                .orElse(ctx.inventory().hasSelection() ? "a spell" : "none");
        if (!sel.equals(lastSelection)) {
            ctx.log().info("selected: " + sel);
            lastSelection = sel;
        }
        return 1500;
    }
}
