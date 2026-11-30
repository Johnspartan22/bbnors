package org.bbnors.api.lab;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Base class for Script Lab <i>test</i> scripts: run a sequence of real API calls once, check the
 * results against the game state, print a PASS/FAIL report, stop.
 *
 * <pre>{@code
 * public class MyTest extends LabTestScript {
 *     protected void run(ScriptContext c) {
 *         section(c, "Inventory");
 *         check(c, "inventory is not full", !c.inventory().isFull(), c.inventory().usedSlots() + "/28 used");
 *     }
 * }
 * }</pre>
 * Every check is also recorded in the action tracker (category "check"), so it appears in the
 * API log and the overlays next to the API calls it verifies. This is reporting only: the test
 * uses the normal {@link ScriptContext} API, nothing else.
 */
public abstract class LabTestScript implements Script {

    /** One check result. */
    public record Check(String section, String name, boolean passed, String detail) { }

    private final List<Check> checks = new ArrayList<>();
    private String section = "";
    private boolean done;

    /** The test body. Runs once. Exceptions are reported as a failed check, then the script stops. */
    protected abstract void run(ScriptContext ctx);

    @Override
    public final int loop(ScriptContext ctx) {
        if (done) return -1;
        done = true;
        try {
            run(ctx);
        } catch (java.util.concurrent.CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            check(ctx, "no exception", false, ScriptCompiler.describeRuntimeError(e, getClass().getName()));
        }
        report(ctx);
        return -1;
    }

    /** Starts a named group of checks (shown in the log and the status line). */
    protected void section(ScriptContext ctx, String name) {
        section = name;
        ctx.status(name);
        ctx.log().info("──── " + name + " ────");
    }

    /** Records a check. Returns {@code passed} so tests can stop early: {@code if (!check(...)) return;} */
    protected boolean check(ScriptContext ctx, String name, boolean passed, String detail) {
        checks.add(new Check(section, name, passed, detail));
        ActionTracker a = ctx.actions();
        ActionTracker.Action act = a.begin("check", "check", (passed ? "PASS " : "FAIL ") + name, detail);
        a.executing(act);
        if (passed) a.complete(act, detail, true);
        else a.fail(act, detail == null || detail.isBlank() ? "check failed" : detail);
        String line = (passed ? "PASS  " : "FAIL  ") + name + (detail == null || detail.isBlank() ? "" : "  — " + detail);
        if (passed) ctx.log().info(line);
        else ctx.log().warn(line);
        return passed;
    }

    /** Logs a value without judging it (e.g. the planned route). */
    protected void note(ScriptContext ctx, String text) {
        ctx.log().info("      " + text);
    }

    public List<Check> checks() {
        return List.copyOf(checks);
    }

    public long passed() {
        return checks.stream().filter(Check::passed).count();
    }

    @Override
    public String status() {
        return passed() + "/" + checks.size() + " checks passed" + (done ? " (finished)" : "");
    }

    private void report(ScriptContext ctx) {
        long failed = checks.size() - passed();
        ctx.log().info("════ " + getClass().getSimpleName() + ": " + passed() + " passed, " + failed + " failed ════");
        for (Check c : checks) {
            if (!c.passed()) ctx.log().warn("  FAILED [" + c.section() + "] " + c.name() + " — " + c.detail());
        }
        ctx.status(status());
    }
}
