package org.bbnors.examples;

import org.bbnors.api.game.Dialogue;
import org.bbnors.api.game.InventorySnapshot;
import org.bbnors.api.model.InterfaceTree;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;

import java.util.HashSet;
import java.util.Set;

/**
 * Read-only check of the interface API in the live client. Never clicks. Every 1.5 s it logs what
 * changed: newly opened / closed interface groups (with a full component dump the first time each
 * one opens: ids, text, actions, hidden and clickable state), the dialogue state, production
 * options, the "Use" selection and inventory changes (noted / unnoted kept apart).
 * Lines start with a tag (IFACE, DUMP, DIALOGUE, PRODUCTION, SELECTED, INVENTORY) for grepping.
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
    private String lastProduction = "";
    private InventorySnapshot lastInventory;

    @Override
    public void onStart(ScriptContext ctx) {
        lastOpen = ctx.interfaces().open();
        lastInventory = ctx.services().snapshot();
        ctx.log().info("IFACE start: open " + lastOpen + "; inventory " + lastInventory);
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
            ctx.log().info("IFACE opened " + added + " closed " + removed + " -> " + open);
            for (int g : added) {
                if (dumped.add(g)) {
                    ctx.log().info("DUMP " + ctx.interfaces().tree(g).map(InterfaceTree::dump).orElse("group " + g + ": no tree"));
                }
            }
            lastOpen = open;
        }
        Dialogue.State d = ctx.dialogue().state();
        if (!d.toString().equals(lastDialogue)) {
            ctx.log().info("DIALOGUE " + d);
            lastDialogue = d.toString();
        }
        String production = ctx.production().isOpen()
                ? "open (group " + ctx.production().openGroup() + "): " + ctx.production().options().stream()
                        .map(o -> o.label() + " " + o.actions()).toList()
                : "closed";
        if (!production.equals(lastProduction)) {
            ctx.log().info("PRODUCTION " + production);
            lastProduction = production;
        }
        String sel = ctx.inventory().selected().map(i -> i.name() + " (slot " + i.slot() + ")")
                .orElse(ctx.inventory().hasSelection() ? "a spell" : "none");
        if (!sel.equals(lastSelection)) {
            ctx.log().info("SELECTED " + sel);
            lastSelection = sel;
        }
        InventorySnapshot inv = ctx.services().snapshot();
        InventorySnapshot.InventoryDelta delta = inv.diff(lastInventory);
        if (!delta.isEmpty()) {
            ctx.log().info("INVENTORY " + delta + " (free slots " + delta.freeSlotsBefore() + " -> " + delta.freeSlotsAfter() + ")");
            lastInventory = inv;
        }
        return 1500;
    }
}
