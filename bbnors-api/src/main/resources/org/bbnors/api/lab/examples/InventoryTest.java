import org.bbnors.api.lab.LabTestScript;
import org.bbnors.api.model.Item;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Inventory API test. EDIT: DROP_ITEM is dropped (use something cheap, e.g. Logs);
 * USE_A/USE_B are used on each other if both are present (e.g. Tinderbox -> Logs lights a fire;
 * leave empty to skip).
 */
@ScriptManifest(id = "lab-inventory-test", name = "Inventory test", author = "notkashez", category = "Test",
        description = "Queries, finds by name/id, uses and drops items, verifying each change.")
public class InventoryTest extends LabTestScript {

    static final String DROP_ITEM = "Logs";
    static final String USE_A = "";
    static final String USE_B = "";

    @Override
    protected void run(ScriptContext c) {
        section(c, "Queries");
        List<Item> items = c.inventory().items();
        note(c, items.size() + " stacks: " + items.stream().map(i -> i.name() + "#" + i.id() + "x" + i.quantity()).toList());
        check(c, "isFull matches slot count", c.inventory().isFull() == (c.inventory().usedSlots() >= 28),
                c.inventory().usedSlots() + "/28");
        if (!items.isEmpty()) {
            Item first = items.get(0);
            check(c, "find by name", c.inventory().first(first.name()).isPresent(), first.name());
            check(c, "find by id", c.inventory().first(first.id()).map(i -> i.name().equals(first.name())).orElse(false),
                    "id " + first.id());
            check(c, "count by name", c.inventory().count(first.name()) >= first.quantity(), "");
        }

        if (!USE_A.isBlank() && c.inventory().containsAll(USE_A, USE_B)) {
            section(c, "Use " + USE_A + " -> " + USE_B);
            List<Item> before = c.inventory().items();
            boolean clicked = c.inventory().use(USE_A, USE_B);
            check(c, "use click delivered", clicked, "");
            check(c, "inventory changed", c.inventory().waitForChange(before, Duration.ofSeconds(8)), "");
        }

        section(c, "Drop " + DROP_ITEM);
        Optional<Item> drop = c.inventory().first(DROP_ITEM);
        if (drop.isEmpty()) {
            note(c, "no " + DROP_ITEM + " in inventory: skipping drop test");
            return;
        }
        int before = c.inventory().count(DROP_ITEM);
        boolean ok = c.inventory().interactAndWait(DROP_ITEM, "Drop", Duration.ofSeconds(3));
        check(c, "drop one " + DROP_ITEM, ok && c.inventory().count(DROP_ITEM) < before,
                before + " -> " + c.inventory().count(DROP_ITEM));
        int clicks = c.inventory().dropAll(DROP_ITEM);
        check(c, "drop all " + DROP_ITEM, !c.inventory().contains(DROP_ITEM), clicks + " clicks");
    }
}
