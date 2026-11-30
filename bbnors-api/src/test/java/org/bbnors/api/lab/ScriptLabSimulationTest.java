package org.bbnors.api.lab;

import org.bbnors.api.actions.ActionState;
import org.bbnors.api.actions.ActionView;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptRunner;
import org.bbnors.api.script.ScriptSettings;
import org.bbnors.api.sim.Simulation;
import org.bbnors.core.config.Config;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.CancellationException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Lab scripts compiled from source and run against the simulated game with the real API:
 * execution, pause/resume/stop, errors, the watchdog, and what the action tracker reports.
 */
public class ScriptLabSimulationTest {

    private final ScriptCompiler compiler = new ScriptCompiler();

    private Script compile(String name, String body) {
        String src = "import org.bbnors.api.script.*;\nimport java.time.Duration;\n"
                + "public class " + name + " implements Script {\n" + body + "\n}\n";
        ScriptCompiler.Result r = compiler.compile(name, src);
        assertTrue(r.problems().toString(), r.success());
        return r.factory().get();
    }

    private static ActionView find(List<ActionView> h, String method, String labelPart) {
        return h.stream().filter(v -> v.method().equals(method) && v.label().contains(labelPart)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + method + " '" + labelPart + "' in " + h.stream().limit(12).map(ActionView::summary).toList()));
    }

    @Test
    public void compiledScriptUsesTheRealApiAndResultsAreReportedHonestly() {
        Simulation sim = Simulation.create(11);
        Script s = compile("BankProbe", """
                public int loop(ScriptContext c) {
                    c.inventory().interact("Bronze axe", "Wield");           // click only -> not verified
                    c.inventory().interact("Unicorn horn", "Eat");           // not in inventory -> FAILED
                    c.bank().open();
                    c.bank().depositAll("Logs");                             // nothing to deposit -> COMPLETED
                    c.bank().withdraw("Dragon bones", 1);                    // not in bank -> FAILED
                    c.bank().close();
                    return -1;
                }""");
        ScriptRunner r = sim.runner(s);
        assertEquals(ScriptRunner.State.STOPPED, r.runInline(5));
        List<ActionView> h = sim.context().actions().history();

        ActionView wield = find(h, "Inventory.interact", "Wield Bronze axe");
        assertEquals(ActionState.COMPLETED, wield.state());
        assertFalse("a click alone is never reported as verified", wield.verified());

        ActionView eat = find(h, "Inventory.interact", "Unicorn horn");
        assertEquals(ActionState.FAILED, eat.state());
        assertTrue(eat.error(), eat.error().contains("no 'Unicorn horn'"));

        ActionView open = find(h, "Bank.open", "Open bank");
        assertEquals(ActionState.COMPLETED, open.state());
        assertTrue(open.verified());

        ActionView nothing = find(h, "Bank.deposit", "Logs");
        assertEquals(ActionState.COMPLETED, nothing.state());
        assertTrue(nothing.result(), nothing.result().contains("nothing to deposit"));

        ActionView missing = find(h, "Bank.withdraw", "Dragon bones");
        assertEquals(ActionState.FAILED, missing.state());
        assertEquals("bank has no Dragon bones", missing.error());

        assertEquals(ActionState.COMPLETED, find(h, "Bank.close", "Close").state());
        assertTrue("nothing left running", sim.context().actions().snapshot().active().isEmpty());
    }

    @Test
    public void depositsAndWithdrawalsAreVerifiedAgainstTheInventory() {
        Simulation sim = Simulation.create(12);
        // Chop a few logs with the real API, then bank them and take one back.
        Script s = compile("ChopBank", """
                int phase;
                public int loop(ScriptContext c) {
                    if (phase == 0) {
                        if (c.inventory().count("Logs") >= 3) { phase = 1; return 10; }
                        c.objects().name("Tree").action("Chop down").nearest().ifPresent(t -> {
                            if (!t.onScreen()) c.walking().walkTo(t.tile(), 3, Duration.ofSeconds(30));
                            if (c.interact(t, "Chop down")) {
                                c.waitUntil(() -> !t.valid() || c.idleTicks() >= 3).timeout(Duration.ofSeconds(30)).await();
                            }
                        });
                        return 100;
                    }
                    c.bank().open();
                    c.bank().depositAll("Logs");
                    c.bank().withdraw("Logs", 1);
                    c.bank().close();
                    return -1;
                }""");
        assertEquals(ScriptRunner.State.STOPPED, sim.runner(s).runInline(400));
        List<ActionView> h = sim.context().actions().history();
        ActionView dep = find(h, "Bank.deposit", "all Logs");
        assertEquals(dep.summary(), ActionState.COMPLETED, dep.state());
        assertTrue(dep.verified());
        assertTrue(dep.result(), dep.result().matches("Logs in inventory \\d+ -> 0"));
        ActionView wd = find(h, "Bank.withdraw", "1 Logs");
        assertEquals(wd.summary(), ActionState.COMPLETED, wd.state());
        assertTrue(wd.result(), wd.result().contains("0 -> 1"));
        assertEquals(1, sim.context().inventory().count("Logs"));
        // the tree interaction carried the tree as its target while it ran
        assertTrue(h.stream().anyMatch(v -> v.method().equals("Interactions.interact") && "Tree".equals(v.targetName())));
    }

    @Test
    public void pauseResumeAndStopAThreadedLabScript() throws Exception {
        Simulation sim = Simulation.create(13);
        Script s = compile("Ticker", """
                public int loop(ScriptContext c) { c.sleep(30); return 20; }""");
        ScriptRunner r = sim.runner(s);
        r.start();
        waitFor(() -> r.loops() > 5, "running");
        r.pause();
        waitFor(() -> r.state() == ScriptRunner.State.PAUSED, "paused");
        long frozen = r.loops();
        Thread.sleep(150);
        assertEquals("no loops while paused", frozen, r.loops());
        r.resume();
        waitFor(() -> r.loops() > frozen + 3, "resumed");
        r.stop();
        assertTrue(r.join(3000));
        assertEquals(ScriptRunner.State.STOPPED, r.state());
        try {
            sim.context().inventory().interact("Bronze axe", "Wield");
            fail("a stopped script must not be able to start actions");
        } catch (CancellationException expected) {
            // ok
        }
    }

    @Test
    public void repeatedLoopErrorsFailTheScriptWithTheSourceLine() {
        Simulation sim = Simulation.create(14);
        ScriptCompiler.Result res = compiler.compile("Thrower", """
                public class Thrower implements org.bbnors.api.script.Script {
                    public int loop(org.bbnors.api.script.ScriptContext c) {
                        String s = null;
                        return s.length();
                    }
                }
                """);
        ScriptRunner r = sim.runner(res.factory().get());
        assertEquals(ScriptRunner.State.FAILED, r.runInline(50));
        assertEquals(5, r.errors());
        String d = ScriptCompiler.describeRuntimeError(r.failure(), res.className());
        assertTrue(d, d.contains("NullPointerException") && d.contains("line 4"));
    }

    @Test
    public void watchdogStopsABusyLoop() throws Exception {
        Simulation sim = Simulation.create(15, Config.defaults(Simulation.schema()).with(ScriptSettings.WATCHDOG_MS, 300));
        Script s = compile("Spinner", """
                public static volatile boolean release;
                public int loop(ScriptContext c) { while (!release) { Thread.onSpinWait(); } return -1; }""");
        ScriptRunner r = sim.runner(s);
        r.start();
        try {
            waitFor(r::watchdogFired, "watchdog");
        } finally {
            s.getClass().getField("release").setBoolean(null, true); // let the thread finish
        }
        assertTrue(r.join(3000));
        assertEquals(ScriptRunner.State.FAILED, r.state());
        assertTrue(r.failure() instanceof ScriptRunner.WatchdogException);
    }

    @Test
    public void scriptStepsAndTargetsAreTrackedForTreeScripts() {
        Simulation sim = Simulation.create(16);
        Script s = compile("Steps", """
                int n;
                public int loop(ScriptContext c) {
                    return c.actions().step("look around", () -> {
                        c.npcs().first().ifPresent(npc -> c.actions().target(npc));
                        n++;
                        return n < 3 ? 50 : -1;
                    });
                }""");
        sim.runner(s).runInline(10);
        List<ActionView> h = sim.context().actions().history();
        assertEquals(3, h.stream().filter(v -> v.label().equals("look around") && v.state() == ActionState.COMPLETED).count());
        assertTrue(sim.context().actions().snapshot().target() == null);
    }

    private static void waitFor(java.util.function.BooleanSupplier c, String what) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!c.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("timed out waiting for " + what);
            Thread.sleep(10);
        }
    }
}
