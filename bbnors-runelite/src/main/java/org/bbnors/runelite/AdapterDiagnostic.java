package org.bbnors.runelite;

import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.MenuEntry;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.Tile;
import org.bbnors.api.model.Widget;
import org.bbnors.core.geom.Rect;
import org.bbnors.core.geom.Vec2;

import java.util.List;
import java.util.Optional;

/**
 * Diagnostic that exercises every part of the RuneLite adapter and reports what works.
 *
 * <p>Run this from {@link BbnorsPlugin#onGameTick} to verify the adapter reads real game
 * state correctly. It prints a report to the RuneLite console (stdout) every N ticks.
 *
 * <p><b>How to use:</b> In BbnorsPlugin, add to onGameTick:
 * <pre>{@code
 *   if (currentTick % 10 == 0) {  // every 10 ticks (~6 seconds)
 *       AdapterDiagnostic.run(gameClient);
 *   }
 * }</pre>
 *
 * <p>Each section tests one part of the GameClient contract. If something throws or returns
 * unexpected data, the report says exactly which adapter method failed and why.
 */
public final class AdapterDiagnostic {

    private AdapterDiagnostic() { }

    /**
     * Runs the full diagnostic and prints results to stdout.
     * Safe to call every tick — it's read-only and fast.
     */
    public static void run(GameClient gc) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n========== bbnors adapter diagnostic ==========\n");

        testSession(gc, sb);
        testLocalPlayer(gc, sb);
        testStats(gc, sb);
        testChat(gc, sb);
        testInterfaces(gc, sb);
        testNpcs(gc, sb);
        testPlayers(gc, sb);
        testObjects(gc, sb);
        testGroundItems(gc, sb);
        testInventory(gc, sb);
        testEquipment(gc, sb);
        testBank(gc, sb);
        testMenu(gc, sb);
        testCollision(gc, sb);
        testCamera(gc, sb);
        testProjection(gc, sb);
        testLayout(gc, sb);

        sb.append("================================================\n");
        System.out.println(sb);
    }

    // ------------------------------------------------------------------ tests

    private static void testStats(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Stats ---\n");
        try {
            org.bbnors.api.model.PlayerStats st = gc.stats();
            sb.append("  stats() = ").append(st).append('\n');
            check(sb, "stats.known", st.known(), "should be true when logged in");
            check(sb, "stats.hp", st.maxHitpoints() >= 10, "max HP should be >= 10");
            check(sb, "stats.world", st.world() > 300, "world should be > 300");
        } catch (Exception e) {
            fail(sb, "Stats", e);
        }
    }

    private static void testChat(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Chat ---\n");
        try {
            java.util.List<org.bbnors.api.model.ChatMessage> m = gc.chatMessages();
            sb.append("  chatMessages().size() = ").append(m.size()).append('\n');
            if (!m.isEmpty()) sb.append("  last = ").append(m.get(m.size() - 1)).append('\n');
        } catch (Exception e) {
            fail(sb, "Chat", e);
        }
    }

    private static void testInterfaces(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Interfaces ---\n");
        try {
            java.util.Set<Integer> open = gc.openInterfaces();
            sb.append("  openInterfaces() = ").append(new java.util.TreeSet<>(open)).append('\n');
            int chatbox = gc.knownGroup(org.bbnors.api.model.KnownInterface.CHATBOX);
            check(sb, "chatbox open", open.contains(chatbox), "the chatbox (" + chatbox + ") is always loaded in game");
            int inv = gc.knownGroup(org.bbnors.api.model.KnownInterface.INVENTORY);
            java.util.Optional<org.bbnors.api.model.InterfaceTree> t = gc.interfaceTree(inv);
            sb.append("  interfaceTree(inventory) = ").append(t.map(Object::toString).orElse("empty")).append('\n');
            check(sb, "inventory tree", t.isPresent() && t.get().all().size() >= 28, "should list the 28 slots");
            java.util.Optional<org.bbnors.api.model.WidgetNode> input = gc.component(
                    gc.knownComponent(org.bbnors.api.model.KnownComponent.INPUT_LAYER));
            sb.append("  input layer = ").append(input.map(Object::toString).orElse("missing")).append('\n');
            if (gc instanceof RuneLiteGameClient rl) {
                sb.append("  interface structure (exact read vs id probing):\n").append(rl.interfaceReport());
                sb.append("  client-thread bridge: ").append(rl.bridgeStats()).append('\n');
            }
            org.bbnors.api.model.InterfaceTree optionsTree = null;
            for (int g : open) {
                if (g == gc.knownGroup(org.bbnors.api.model.KnownInterface.DIALOGUE_OPTIONS)) {
                    optionsTree = gc.interfaceTree(g).orElse(null);
                }
            }
            if (optionsTree != null) sb.append("  options menu open:\n").append(optionsTree.dump());
            sb.append("  selectionActive() = ").append(gc.selectionActive())
              .append(", selectedItem() = ").append(gc.selectedItem().map(Object::toString).orElse("none")).append('\n');
        } catch (Exception e) {
            fail(sb, "Interfaces", e);
        }
    }

    private static void testSession(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Session ---\n");
        try {
            boolean logged = gc.loggedIn();
            int tick = gc.tick();
            sb.append("  loggedIn() = ").append(logged).append('\n');
            sb.append("  tick()     = ").append(tick).append('\n');
            check(sb, "loggedIn", logged, "should be true when in-game");
            check(sb, "tick", tick > 0, "should be positive");
        } catch (Exception e) {
            fail(sb, "Session", e);
        }
    }

    private static void testLocalPlayer(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Local player ---\n");
        try {
            Player p = gc.localPlayer();
            if (p == null) {
                sb.append("  FAIL: localPlayer() returned null\n");
                return;
            }
            Tile t = p.tile();
            sb.append("  name()      = ").append(p.name()).append('\n');
            sb.append("  tile()      = ").append(t).append('\n');
            sb.append("  animation() = ").append(p.animation()).append('\n');
            sb.append("  moving()    = ").append(p.moving()).append('\n');
            sb.append("  idle()      = ").append(p.idle()).append('\n');
            sb.append("  health()    = ").append(p.health()).append('\n');
            Rect bounds = p.screenBounds();
            sb.append("  bounds      = ").append(bounds != null ? bounds : "null (off screen?)").append('\n');
            check(sb, "tile.x", t.x() > 0, "world x should be positive");
            check(sb, "tile.y", t.y() > 0, "world y should be positive");
        } catch (Exception e) {
            fail(sb, "Local player", e);
        }
    }

    private static void testNpcs(GameClient gc, StringBuilder sb) {
        sb.append("\n--- NPCs ---\n");
        try {
            List<Npc> npcs = gc.npcs();
            sb.append("  count = ").append(npcs.size()).append('\n');
            int shown = 0;
            for (Npc n : npcs) {
                if (shown < 3) {
                    sb.append("  [").append(n.id()).append("] ")
                      .append(n.name())
                      .append(" at ").append(n.tile())
                      .append(" actions=").append(n.actions())
                      .append(" anim=").append(n.animation())
                      .append('\n');
                    shown++;
                }
            }
            if (npcs.size() > 3) {
                sb.append("  ... and ").append(npcs.size() - 3).append(" more\n");
            }
            check(sb, "npcs", !npcs.isEmpty(), "should find NPCs if you're near any");
        } catch (Exception e) {
            fail(sb, "NPCs", e);
        }
    }

    private static void testPlayers(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Players ---\n");
        try {
            List<Player> players = gc.players();
            sb.append("  count = ").append(players.size()).append('\n');
            check(sb, "players", !players.isEmpty(), "should include at least the local player");
        } catch (Exception e) {
            fail(sb, "Players", e);
        }
    }

    private static void testObjects(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Game objects ---\n");
        try {
            List<GameObject> objs = gc.objects();
            sb.append("  count = ").append(objs.size()).append('\n');
            int shown = 0;
            for (GameObject o : objs) {
                String name = o.name();
                // Only show interesting objects (skip "null" / "Unknown")
                if (shown < 3 && name != null && !name.equals("null") && !name.equals("Unknown")) {
                    sb.append("  [").append(o.id()).append("] ")
                      .append(name)
                      .append(" at ").append(o.tile())
                      .append(" actions=").append(o.actions())
                      .append('\n');
                    shown++;
                }
            }
            check(sb, "objects", !objs.isEmpty(), "should find scene objects");
        } catch (Exception e) {
            fail(sb, "Game objects", e);
        }
    }

    private static void testGroundItems(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Ground items ---\n");
        try {
            List<GroundItem> items = gc.groundItems();
            sb.append("  count = ").append(items.size()).append('\n');
            for (int i = 0; i < Math.min(3, items.size()); i++) {
                GroundItem g = items.get(i);
                sb.append("  [").append(g.id()).append("] ")
                  .append(g.name())
                  .append(" x").append(g.quantity())
                  .append(" at ").append(g.tile())
                  .append('\n');
            }
            // Ground items may legitimately be empty
            sb.append("  (empty is normal if nothing is on the ground)\n");
        } catch (Exception e) {
            fail(sb, "Ground items", e);
        }
    }

    private static void testInventory(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Inventory ---\n");
        try {
            List<Item> inv = gc.inventory();
            int cap = gc.inventoryCapacity();
            sb.append("  items    = ").append(inv.size()).append('\n');
            sb.append("  capacity = ").append(cap).append('\n');
            for (int i = 0; i < Math.min(5, inv.size()); i++) {
                Item it = inv.get(i);
                sb.append("  slot ").append(it.slot()).append(": ")
                  .append(it.name())
                  .append(" x").append(it.quantity())
                  .append(" (id=").append(it.id()).append(")\n");
            }
            if (inv.size() > 5) {
                sb.append("  ... and ").append(inv.size() - 5).append(" more items\n");
            }
            check(sb, "capacity", cap == 28, "should be 28");
        } catch (Exception e) {
            fail(sb, "Inventory", e);
        }
    }

    private static void testEquipment(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Equipment ---\n");
        try {
            List<Item> eq = gc.equipment();
            sb.append("  equipped = ").append(eq.size()).append('\n');
            for (Item it : eq) {
                sb.append("  slot ").append(it.slot()).append(": ")
                  .append(it.name())
                  .append(" (id=").append(it.id()).append(")\n");
            }
        } catch (Exception e) {
            fail(sb, "Equipment", e);
        }
    }

    private static void testBank(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Bank ---\n");
        try {
            boolean open = gc.bankOpen();
            sb.append("  bankOpen() = ").append(open).append('\n');
            if (open) {
                List<Item> bank = gc.bank();
                sb.append("  bank items = ").append(bank.size()).append('\n');
            } else {
                sb.append("  (open a bank to test bank contents)\n");
            }
        } catch (Exception e) {
            fail(sb, "Bank", e);
        }
    }

    private static void testMenu(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Menu ---\n");
        try {
            boolean open = gc.menu().isOpen();
            sb.append("  isOpen()  = ").append(open).append('\n');
            Optional<MenuEntry> hover = gc.menu().hovered();
            sb.append("  hovered() = ").append(hover.map(e -> e.action() + " " + e.target()).orElse("none")).append('\n');
            if (open) {
                List<MenuEntry> entries = gc.menu().entries();
                sb.append("  entries   = ").append(entries.size()).append('\n');
                for (int i = 0; i < Math.min(5, entries.size()); i++) {
                    sb.append("    ").append(entries.get(i).action())
                      .append(" → ").append(entries.get(i).target()).append('\n');
                }
            }
        } catch (Exception e) {
            fail(sb, "Menu", e);
        }
    }

    private static void testCollision(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Collision ---\n");
        try {
            Player p = gc.localPlayer();
            if (p == null) {
                sb.append("  SKIP: no local player\n");
                return;
            }
            Tile t = p.tile();
            boolean here = gc.collision().walkable(t.x(), t.y(), t.plane());
            boolean north = gc.collision().walkable(t.x(), t.y() + 1, t.plane());
            boolean south = gc.collision().walkable(t.x(), t.y() - 1, t.plane());
            boolean east = gc.collision().walkable(t.x() + 1, t.y(), t.plane());
            boolean west = gc.collision().walkable(t.x() - 1, t.y(), t.plane());
            sb.append("  current tile  = ").append(here).append('\n');
            sb.append("  north/south   = ").append(north).append(" / ").append(south).append('\n');
            sb.append("  east/west     = ").append(east).append(" / ").append(west).append('\n');
            check(sb, "standing tile", here, "current tile should be walkable");
        } catch (Exception e) {
            fail(sb, "Collision", e);
        }
    }

    private static void testCamera(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Camera ---\n");
        try {
            var cam = gc.camera();
            sb.append("  yawRange   = ").append(cam.yawRange()).append('\n');
            sb.append("  minPitch   = ").append(cam.minPitch()).append('\n');
            sb.append("  maxPitch   = ").append(cam.maxPitch()).append('\n');
            check(sb, "yawRange", cam.yawRange() == 2048, "OSRS uses 2048 units per revolution");
        } catch (Exception e) {
            fail(sb, "Camera", e);
        }
    }

    private static void testProjection(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Projection ---\n");
        try {
            Player p = gc.localPlayer();
            if (p == null) {
                sb.append("  SKIP: no local player\n");
                return;
            }
            Tile t = p.tile();
            Vec2 screen = gc.tileToScreen(t);
            Vec2 minimap = gc.tileToMinimap(t);
            sb.append("  player tile → screen  = ").append(screen != null ? screen : "null (off screen)").append('\n');
            sb.append("  player tile → minimap = ").append(minimap != null ? minimap : "null (off minimap)").append('\n');
            check(sb, "tileToScreen", screen != null, "player's own tile should be on screen");
            check(sb, "tileToMinimap", minimap != null, "player's own tile should be on minimap");

            // Test a tile that should be off-screen (far away)
            Tile far = new Tile(t.x() + 100, t.y() + 100, t.plane());
            Vec2 farScreen = gc.tileToScreen(far);
            sb.append("  far tile → screen     = ").append(farScreen != null ? farScreen : "null (correctly off screen)").append('\n');
        } catch (Exception e) {
            fail(sb, "Projection", e);
        }
    }

    private static void testLayout(GameClient gc, StringBuilder sb) {
        sb.append("\n--- Interface layout ---\n");
        try {
            var layout = gc.layout();
            sb.append("  viewport()      = ").append(layout.viewport()).append('\n');
            sb.append("  minimap()       = ").append(layout.minimap()).append('\n');
            sb.append("  invSlot(0)      = ").append(layout.inventorySlot(0)).append('\n');
            sb.append("  invSlot(27)     = ").append(layout.inventorySlot(27)).append('\n');
            sb.append("  bankDeposit     = ").append(layout.bankDepositInventory()).append('\n');
            sb.append("  bankClose       = ").append(layout.bankClose()).append('\n');
            check(sb, "viewport width", layout.viewport().width() > 0, "should have positive width");
        } catch (Exception e) {
            fail(sb, "Interface layout", e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void check(StringBuilder sb, String label, boolean ok, String explanation) {
        sb.append("  ").append(ok ? "  OK" : "WARN").append(": ").append(label);
        if (!ok) sb.append(" — ").append(explanation);
        sb.append('\n');
    }

    private static void fail(StringBuilder sb, String section, Exception e) {
        sb.append("  FAIL: ").append(e.getClass().getSimpleName())
          .append(": ").append(e.getMessage()).append('\n');
    }
}
