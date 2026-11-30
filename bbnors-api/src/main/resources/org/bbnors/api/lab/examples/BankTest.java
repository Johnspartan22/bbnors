import org.bbnors.api.game.Bank;
import org.bbnors.api.lab.LabTestScript;
import org.bbnors.api.model.Entity;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;

import java.util.Optional;

/**
 * Banking API test. Stand near (or within web-walking distance of) a bank.
 *
 * EDIT the constants: ITEM must be in your bank (at least 20, non-stackable is best, e.g. Logs),
 * KEEP is an item in your inventory that must never be deposited (your axe).
 * DEPOSIT_INVENTORY = true also tests the deposit-inventory button (it banks KEEP too, then
 * withdraws it again).
 */
@ScriptManifest(id = "lab-bank-test", name = "Bank test", author = "notkashez", category = "Test",
        description = "Opens the nearest bank and tests deposit/withdraw variants against the real inventory.")
public class BankTest extends LabTestScript {

    static final String ITEM = "Logs";
    static final String KEEP = "Bronze axe";
    static final boolean DEPOSIT_INVENTORY = false;

    @Override
    protected void run(ScriptContext c) {
        section(c, "Locate bank");
        Optional<? extends Entity> booth = c.bank().nearestBankEntity();
        note(c, booth.isPresent() ? "loaded bank: " + booth.get().name() + " at " + booth.get().tile()
                : "no bank loaded; web says nearest is " + c.web().nearestBank().map(p -> p.name()).orElse("(none)"));
        check(c, "a bank is reachable", booth.isPresent() || c.web().nearestBank().isPresent(), "");

        section(c, "Open");
        if (!check(c, "bank opens", c.bank().openNearest(), "isOpen=" + c.bank().isOpen())) return;
        check(c, "bank has " + ITEM, c.bank().contains(ITEM), "bank count " + c.bank().count(ITEM));

        section(c, "Deposit all except " + KEEP);
        boolean hadKeep = c.inventory().contains(KEEP);
        c.bank().depositAllExcept(KEEP);
        check(c, "only " + KEEP + " left", c.inventory().onlyContains(KEEP), "inventory " + names(c));
        check(c, KEEP + " was kept", !hadKeep || c.inventory().contains(KEEP), "");

        section(c, "Withdraw quantities");
        withdraw(c, 1);
        withdraw(c, 5);
        withdraw(c, 3);    // not 1/5/10/all: uses Withdraw-X and types the number
        withdraw(c, 10);

        section(c, "Deposit selected items");
        int before = c.inventory().count(ITEM);
        c.bank().deposit(ITEM, 5);
        check(c, "deposit 5 " + ITEM, c.inventory().count(ITEM) == Math.max(0, before - 5),
                before + " -> " + c.inventory().count(ITEM));
        c.bank().depositAll(ITEM);
        check(c, "deposit all " + ITEM, c.inventory().count(ITEM) == 0, "left " + c.inventory().count(ITEM));

        if (DEPOSIT_INVENTORY) {
            section(c, "Deposit inventory");
            c.bank().withdraw(ITEM, 2);
            c.bank().depositInventory();
            check(c, "inventory empty", c.inventory().isEmpty(), "inventory " + names(c));
            if (hadKeep) {
                c.bank().withdraw(KEEP, 1);
                check(c, KEEP + " withdrawn back", c.inventory().contains(KEEP), "");
            }
        }

        section(c, "Close");
        c.bank().close();
        check(c, "bank closed", !c.bank().isOpen(), "");
    }

    private void withdraw(ScriptContext c, int amount) {
        int before = c.inventory().count(ITEM);
        int free = c.inventory().emptySlots();
        boolean ok = c.bank().withdraw(ITEM, amount);
        int got = c.inventory().count(ITEM) - before;
        int expected = Math.min(amount, free);
        check(c, "withdraw " + amount + " " + ITEM, ok && got == expected,
                "returned " + ok + ", got " + got + " (expected " + expected + ")");
        c.bank().depositAll(ITEM); // reset for the next check
    }

    private static String names(ScriptContext c) {
        return c.inventory().items().stream().map(i -> i.name() + "x" + i.quantity()).toList().toString();
    }
}
