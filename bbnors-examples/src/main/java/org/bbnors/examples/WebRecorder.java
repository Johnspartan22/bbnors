package org.bbnors.examples;

import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.script.ScriptManifest.Category;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Records a walking-web road while YOU walk. It never clicks anything.
 *
 * <ol>
 *   <li>Stand at the start of a road (e.g. Lumbridge courtyard) and start "Web recorder".</li>
 *   <li>Walk the route yourself (e.g. to Varrock west bank).</li>
 *   <li>Stop the script. The console prints a {@code road ...} line; paste it into
 *       {@code bbnors-api/src/main/resources/org/bbnors/api/web/f2p.web} and rebuild.</li>
 * </ol>
 * A point is recorded every ~15 tiles and at every change of direction > 45°. A plane change
 * (stairs/ladder) ends the road and prints a {@code transport} line template for you to finish
 * with the object name and action.
 *
 * <p>While running it also prints your exact tile every few seconds, which is the easiest way to
 * get coordinates for a new {@code Place}.
 */
@ScriptManifest(id = "web-recorder", name = "Web recorder", version = "1.0", author = "notkashez",
        category = Category.UTILITY,
        description = "Records the road you walk as a web line for the web walker. Does not click.",
        startLocation = "Wherever the road should start",
        tags = {"web", "walking", "tool", "developer"})
public final class WebRecorder implements Script {

    private static final int SPACING = 15;

    private final List<Tile> road = new ArrayList<>();
    private final List<String> output = new ArrayList<>();
    private int loops;
    private Tile prev;

    @Override
    public void onStart(ScriptContext ctx) {
        ctx.log().info("Web recorder: walk your route, then stop the script to print it.");
    }

    @Override
    public int loop(ScriptContext ctx) {
        Player p = ctx.player();
        if (p == null) return 600;
        Tile t = p.tile();
        if (road.isEmpty()) {
            road.add(t);
        } else {
            Tile last = road.get(road.size() - 1);
            if (t.plane() != last.plane()) {
                if (prev != null && !prev.equals(last)) road.add(prev);
                flush();
                Tile from = prev != null ? prev : last;
                output.add("transport " + fmt(from, true) + " -> " + fmt(t, true) + " | <Object name> | <Action>");
                road.add(t);
            } else if (last.steps(t) >= SPACING || (road.size() >= 2 && last.steps(t) >= 5 && turned(road.get(road.size() - 2), last, t))) {
                road.add(t);
            }
        }
        prev = t;
        if (++loops % 5 == 0) {
            ctx.log().info("at " + fmt(t, true) + "   (" + road.size() + " points)");
        }
        ctx.status(road.size() + " points recorded, at " + fmt(t, true));
        return 600;
    }

    @Override
    public void onStop(ScriptContext ctx) {
        Player p = ctx.player();
        if (p != null && (road.isEmpty() || !road.get(road.size() - 1).equals(p.tile()))) {
            road.add(p.tile());
        }
        flush();
        ctx.log().info("==== web recorder output (paste into f2p.web) ====");
        output.forEach(ctx.log()::info);
        ctx.log().info("==================================================");
    }

    private void flush() {
        if (road.size() >= 2) {
            output.add("road " + road.stream().map(t -> fmt(t, false)).collect(Collectors.joining(" ")));
        }
        road.clear();
    }

    private static boolean turned(Tile a, Tile b, Tile c) {
        double h1 = Math.atan2(b.y() - a.y(), b.x() - a.x());
        double h2 = Math.atan2(c.y() - b.y(), c.x() - b.x());
        double d = Math.abs(h1 - h2);
        if (d > Math.PI) d = 2 * Math.PI - d;
        return d > Math.PI / 4;
    }

    private static String fmt(Tile t, boolean alwaysPlane) {
        return t.x() + "," + t.y() + (alwaysPlane || t.plane() != 0 ? "," + t.plane() : "");
    }
}
