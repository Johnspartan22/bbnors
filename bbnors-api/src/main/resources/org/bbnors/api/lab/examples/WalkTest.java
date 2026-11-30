import org.bbnors.api.lab.LabTestScript;
import org.bbnors.api.model.Tile;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptManifest;
import org.bbnors.api.web.Place;
import org.bbnors.api.web.Places;
import org.bbnors.api.web.WebGraph;

import java.time.Duration;
import java.util.List;

/**
 * Walking API test: local walking, web walking to a named place, re-planning, and walking back.
 * EDIT WEB_TARGET to a place a few hundred tiles away on the web (see Places).
 * Watch the status overlay (destination) and the action-queue overlay (remaining route).
 */
@ScriptManifest(id = "lab-walk-test", name = "Walk test", author = "notkashez", category = "Test",
        description = "Tests local walking, web walking, route planning and doors, then walks back.")
public class WalkTest extends LabTestScript {

    static final Place WEB_TARGET = Places.DRAYNOR_BANK;
    static final boolean TEST_DOORS = true;

    @Override
    protected void run(ScriptContext c) {
        if (c.player() == null) {
            check(c, "logged in", false, "no player snapshot yet");
            return;
        }
        Tile start = c.player().tile();
        note(c, "start " + start);

        section(c, "Local walking");
        Tile near = findWalkable(c, start, 6);
        if (check(c, "found a reachable tile ~6 away", near != null, String.valueOf(near))) {
            boolean ok = c.walking().walkTo(near, 1, Duration.ofSeconds(30));
            check(c, "walk to coordinate " + near, ok && c.player().tile().steps(near) <= 1, "at " + c.player().tile());
        }

        section(c, "Route planning");
        List<WebGraph.Step> route = c.web().route(WEB_TARGET.tile());
        note(c, "route to " + WEB_TARGET.name() + ": " + route.size() + " steps");
        for (WebGraph.Step s : route) note(c, "   " + s.tile() + (s.via() != null ? "  via " + s.via() : ""));
        check(c, "web route exists", !route.isEmpty(), route.size() + " steps");

        section(c, "Web walking to a named place");
        boolean webOk = c.walking().walkTo(WEB_TARGET);
        check(c, "arrived at " + WEB_TARGET.name(), webOk && WEB_TARGET.area().contains(c.player().tile()),
                "at " + c.player().tile());

        section(c, "Re-planning (change destination mid-way)");
        // Walk part of the way back, then pick a new destination: the walker re-plans each leg.
        Tile half = new Tile((start.x() + c.player().tile().x()) / 2, (start.y() + c.player().tile().y()) / 2, start.plane());
        c.walking().walkTo(half, 6, Duration.ofSeconds(90));
        note(c, "now at " + c.player().tile() + ", re-routing to start");

        if (TEST_DOORS) {
            section(c, "Doors");
            boolean opened = c.walking().openDoorTowards(start);
            note(c, opened ? "opened a door/gate on the way" : "no closed door on the way (not a failure)");
        }

        section(c, "Walk back");
        boolean back = c.walking().walkTo(start, 2, Duration.ofMinutes(6));
        check(c, "back at start", back && c.player().tile().steps(start) <= 2, "at " + c.player().tile());
    }

    private static Tile findWalkable(ScriptContext c, Tile from, int dist) {
        for (int dx = -dist; dx <= dist; dx++) {
            for (int dy = -dist; dy <= dist; dy++) {
                Tile t = from.translate(dx, dy);
                if (Math.max(Math.abs(dx), Math.abs(dy)) == dist && c.walking().reachable(t)) return t;
            }
        }
        return null;
    }
}
