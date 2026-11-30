package org.bbnors.api.lab;

import org.bbnors.api.script.Script;
import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScriptCompilerTest {

    private final ScriptCompiler compiler = new ScriptCompiler();

    @Test
    public void compilesARealScriptAndCreatesFreshInstances() {
        assertTrue("these tests need a JDK", ScriptCompiler.available());
        ScriptCompiler.Result r = compiler.compile("Hello", ScriptTemplates.newScript("Hello"));
        assertTrue(r.problems().toString(), r.success());
        assertEquals("Hello", r.scriptName());
        assertEquals("lab-hello", r.manifest().id());
        Script a = r.factory().get();
        Script b = r.factory().get();
        assertTrue(a != b);
    }

    @Test
    public void reportsErrorsWithLineNumbers() {
        String src = "import org.bbnors.api.script.*;\n"
                + "public class Broken implements Script {\n"
                + "    public int loop(ScriptContext ctx) {\n"
                + "        int x = \"text\";\n"
                + "        return 1;\n"
                + "    }\n"
                + "}\n";
        ScriptCompiler.Result r = compiler.compile("Broken", src);
        assertFalse(r.success());
        assertEquals(4, r.errors().get(0).line());
    }

    @Test
    public void runeliteAndAdapterClassesAreNotVisible() {
        ScriptCompiler.Result r = compiler.compile("Sneaky", "import net.runelite.api.Client;\n"
                + "public class Sneaky implements org.bbnors.api.script.Script {\n"
                + "  public int loop(org.bbnors.api.script.ScriptContext c) { return -1; }\n}\n");
        assertFalse("compile classpath excludes RuneLite", r.success());

        assertFalse(ScriptCompiler.FilteringClassLoader.allowed("net.runelite.api.Client"));
        assertFalse(ScriptCompiler.FilteringClassLoader.allowed("org.bbnors.runelite.BbnorsPlugin"));
        assertTrue(ScriptCompiler.FilteringClassLoader.allowed("org.bbnors.api.script.Script"));
        assertTrue(ScriptCompiler.FilteringClassLoader.allowed("java.util.List"));
    }

    @Test
    public void runtimeReflectionIntoHiddenPackagesFails() throws Exception {
        String src = "public class Probe implements org.bbnors.api.script.Script {\n"
                + "  public String loaded;\n"
                + "  public Probe() {\n"
                + "    try { Class.forName(\"org.junit.Assert\"); loaded = \"yes\"; }\n"
                + "    catch (ClassNotFoundException e) { loaded = \"no\"; }\n"
                + "  }\n"
                + "  public int loop(org.bbnors.api.script.ScriptContext c) { return -1; }\n}\n";
        ScriptCompiler.Result r = compiler.compile("Probe", src);
        assertTrue(r.problems().toString(), r.success());
        Script s = r.factory().get();
        assertEquals("no", s.getClass().getField("loaded").get(s));
    }

    @Test
    public void classWithoutScriptIsRejected() {
        ScriptCompiler.Result r = compiler.compile("Plain", "public class Plain { }\n");
        assertFalse(r.success());
        assertTrue(r.errors().get(0).message().contains("no script class"));
    }

    @Test
    public void runtimeErrorsPointAtTheScriptLine() {
        String src = "public class Npe implements org.bbnors.api.script.Script {\n"
                + "  public int loop(org.bbnors.api.script.ScriptContext c) {\n"
                + "    String s = null;\n"
                + "    return s.length();\n"
                + "  }\n}\n";
        ScriptCompiler.Result r = compiler.compile("Npe", src);
        try {
            r.factory().get().loop(null);
        } catch (NullPointerException e) {
            String d = ScriptCompiler.describeRuntimeError(e, r.className());
            assertTrue(d, d.contains("line 4"));
            return;
        }
        throw new AssertionError("expected NPE");
    }

    @Test
    public void everyBundledExampleCompiles() throws IOException {
        for (String name : ScriptStorage.bundledExampleNames()) {
            ScriptCompiler.Result r = compiler.compile(name, ScriptStorage.bundledExample(name));
            assertTrue(name + ": " + r.problems(), r.success());
        }
    }
}
