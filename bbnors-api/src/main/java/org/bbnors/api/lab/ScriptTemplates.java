package org.bbnors.api.lab;

/** Starting points for new Lab scripts. */
public final class ScriptTemplates {

    private ScriptTemplates() { }

    /** A minimal, runnable script: logs the player's tile every 2 seconds. */
    public static String newScript(String name) {
        String cls = toClassName(name);
        return """
                import org.bbnors.api.script.Script;
                import org.bbnors.api.script.ScriptContext;
                import org.bbnors.api.script.ScriptManifest;

                import java.time.Duration;

                /**
                 * Script Lab script. Entry point: loop(ctx) runs repeatedly; return the delay in ms
                 * before the next call, or a negative number to stop.
                 * Use ctx.sleep / ctx.waitUntil, never Thread.sleep.
                 */
                @ScriptManifest(id = "lab-%1$s", name = "%2$s", author = "notkashez",
                        description = "Script Lab script.")
                public class %2$s implements Script {

                    @Override
                    public void onStart(ScriptContext ctx) {
                        ctx.log().info("%2$s started");
                    }

                    @Override
                    public int loop(ScriptContext ctx) {
                        if (ctx.player() == null) return 600;   // not logged in / first tick
                        ctx.status("At " + ctx.player().tile());
                        ctx.log().info("player at " + ctx.player().tile()
                                + ", inventory " + ctx.inventory().usedSlots() + "/28");
                        return 2000;
                    }

                    @Override
                    public void onStop(ScriptContext ctx) {
                        ctx.log().info("%2$s stopped");
                    }
                }
                """.formatted(name.toLowerCase().replace('_', '-'), cls);
    }

    /** Turns a file name like "bank-test" into a class name like "BankTest". */
    public static String toClassName(String name) {
        StringBuilder sb = new StringBuilder();
        boolean up = true;
        for (char c : name.toCharArray()) {
            if (c == '-' || c == '_' || c == ' ') {
                up = true;
            } else if (Character.isJavaIdentifierPart(c)) {
                sb.append(up ? Character.toUpperCase(c) : c);
                up = false;
            }
        }
        if (sb.isEmpty() || !Character.isJavaIdentifierStart(sb.charAt(0))) sb.insert(0, 'S');
        return sb.toString();
    }
}
