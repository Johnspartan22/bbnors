package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.CollisionData;
import net.runelite.api.GameState;
import net.runelite.api.IndexedObjectSet;
import net.runelite.api.NPC;
import net.runelite.api.NPCComposition;
import net.runelite.api.Scene;
import net.runelite.api.WorldView;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;

import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Tile;
import org.bbnors.core.geom.Rect;
import org.junit.Test;

import java.awt.Polygon;
import java.awt.Rectangle;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Adapter tests against the real RuneLite API <i>interfaces</i> (compiled from RuneLite's
 * source), with the game objects implemented by small in-test proxies. They exercise the
 * adapter's own logic — snapshotting, liveness, refresh, idle tracking, collision copy, widget
 * search, the client-thread bridge — without a live client.
 *
 * <p>Not covered here (needs a real, logged-in client): real widget geometry, real menus,
 * rendering of overlays and outlines, mouse input. See docs/SCRIPT_LAB.md "Real-client checklist".
 */
public class AdapterIntegrationTest {

    // ------------------------------------------------------------------ tiny proxy toolkit

    @SuppressWarnings("unchecked")
    static <T> T proxy(Class<T> type, Map<String, Object> values) {
        InvocationHandler h = (p, m, args) -> {
            String key = m.getName() + (args == null ? 0 : args.length);
            if (values.containsKey(key)) {
                Object v = values.get(key);
                if (v instanceof Fn f) return f.apply(args);
                return v;
            }
            if (values.containsKey(m.getName())) {
                Object v = values.get(m.getName());
                if (v instanceof Fn f) return f.apply(args);
                return v;
            }
            if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, args);
            if (m.getName().equals("equals")) return p == args[0];
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("toString")) return type.getSimpleName() + "@proxy";
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return false;
            if (r == int.class || r == short.class || r == byte.class) return 0;
            if (r == long.class) return 0L;
            if (r == double.class) return 0d;
            if (r == float.class) return 0f;
            return null;
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, h);
    }

    @FunctionalInterface
    interface Fn {
        Object apply(Object[] args);
    }

    static <T> IndexedObjectSet<T> set(List<T> items) {
        Map<String, Object> m = new HashMap<>();
        m.put("iterator", (Fn) a -> new ArrayList<>(items).iterator());
        @SuppressWarnings("unchecked")
        IndexedObjectSet<T> s = proxy(IndexedObjectSet.class, m);
        return s;
    }

    final class World {
        final List<NPC> npcs = new ArrayList<>();
        final int[][] flags = new int[104][104];
        int tick = 100;
        int playerAnim = -1;
        boolean clientThread = true;
        final Map<Integer, Widget> widgets = new HashMap<>();

        Client client() {
            Map<String, Object> c = new HashMap<>();
            c.put("getGameState", GameState.LOGGED_IN);
            c.put("getTickCount", (Fn) a -> tick);
            c.put("isClientThread", (Fn) a -> clientThread);
            c.put("getTopLevelWorldView", (Fn) a -> worldView());
            c.put("getLocalPlayer", (Fn) a -> player());
            c.put("getViewportWidth", 512);
            c.put("getViewportHeight", 334);
            c.put("getEnergy", 5000);
            c.put("getVarpValue", (Fn) a -> ((Integer) a[0]) == 173 ? 1 : 0);
            c.put("getWidget1", (Fn) a -> widgets.get((Integer) a[0]));
            c.put("getWidget2", (Fn) a -> widgets.get(((Integer) a[0] << 16) | (Integer) a[1]));
            return proxy(Client.class, c);
        }

        WorldView worldView() {
            Map<String, Object> w = new HashMap<>();
            w.put("npcs", (Fn) a -> set(npcs));
            w.put("players", (Fn) a -> set(List.of()));
            w.put("getBaseX", 3200);
            w.put("getBaseY", 3200);
            w.put("getPlane", 0);
            w.put("getScene", proxy(Scene.class, Map.of()));
            CollisionData cd = proxy(CollisionData.class, Map.of("getFlags", flags));
            w.put("getCollisionMaps", new CollisionData[]{cd});
            return proxy(WorldView.class, w);
        }

        private net.runelite.api.Player player;

        net.runelite.api.Player player() {
            if (player == null) {
                Map<String, Object> p = new HashMap<>();
                p.put("getWorldLocation", new WorldPoint(3210, 3210, 0));
                p.put("getAnimation", (Fn) a -> playerAnim);
                p.put("getPoseAnimation", 808);
                p.put("getIdlePoseAnimation", 808);
                p.put("getHealthRatio", -1);
                p.put("getHealthScale", -1);
                p.put("getName", "Me");
                player = proxy(net.runelite.api.Player.class, p);
            }
            return player;
        }
    }

    static NPC npc(String name, int index, boolean dead) {
        Map<String, Object> comp = new HashMap<>();
        comp.put("getName", name);
        comp.put("getActions", new String[]{"Attack", null, null, null, "Examine"});
        NPCComposition nc = proxy(NPCComposition.class, comp);
        Map<String, Object> n = new HashMap<>();
        n.put("getWorldLocation", new WorldPoint(3212, 3212, 0));
        n.put("getAnimation", -1);
        n.put("getPoseAnimation", 1);
        n.put("getIdlePoseAnimation", 1);
        n.put("getHealthRatio", dead ? 0 : -1);
        n.put("getHealthScale", dead ? 30 : -1);
        n.put("isDead", dead);
        n.put("getName", name);
        n.put("getId", 41);
        n.put("getIndex", index);
        n.put("getTransformedComposition", nc);
        n.put("getConvexHull", new Polygon(new int[]{100, 140, 140, 100}, new int[]{100, 100, 140, 140}, 4));
        return proxy(NPC.class, n);
    }

    private static RuneLiteGameClient gameClient(World w) {
        ItemManager items = null; // containers are empty in these tests, so it is never used
        return new RuneLiteGameClient(w.client(), items, new ClientThread());
    }

    // ------------------------------------------------------------------ tests

    @Test
    public void snapshotWrapsNpcsAndValidIsLiveAcrossTicks() {
        World w = new World();
        NPC chicken = npc("Chicken", 5, false);
        w.npcs.add(chicken);
        RuneLiteGameClient gc = gameClient(w);
        gc.snapshot();

        Npc held = gc.npcs().get(0);
        assertEquals("Chicken", held.name());
        assertEquals(5, held.index());
        assertEquals(new Tile(3212, 3212, 0), held.tile());
        assertTrue(held.valid());
        Rect r = held.screenBounds();
        assertNotNull(r);
        assertTrue("click rect lies inside the hull", r.x() >= 100 && r.x() + r.width() <= 140);

        w.tick++;
        gc.snapshot();
        Npc fresh = gc.npcs().get(0);
        assertSame("refresh() returns the newest snapshot of the same NPC", fresh, gc.refresh(held));
        assertTrue(held.valid());

        w.npcs.clear(); // despawned
        w.tick++;
        gc.snapshot();
        assertFalse("old wrapper turns invalid as soon as the NPC is gone", held.valid());
        assertSame("refresh of a gone entity returns it unchanged", held, gc.refresh(held));
    }

    @Test
    public void dyingNpcIsNotValid() {
        World w = new World();
        w.npcs.add(npc("Goblin", 7, true));
        RuneLiteGameClient gc = gameClient(w);
        gc.snapshot();
        Npc g = gc.npcs().get(0);
        assertTrue(g.dead());
        assertFalse(g.valid());
    }

    @Test
    public void tickIdleTicksAndRunAreTakenFromTheSnapshot() {
        World w = new World();
        RuneLiteGameClient gc = gameClient(w);
        assertEquals("no snapshot yet", -1, gc.tick());
        gc.snapshot();
        assertEquals(100, gc.tick());
        assertEquals(1, gc.idleTicks());
        w.tick++;
        gc.snapshot();
        assertEquals(2, gc.idleTicks());
        w.playerAnim = 879; // chopping
        w.tick++;
        gc.snapshot();
        assertEquals(0, gc.idleTicks());
        assertEquals(50, gc.runEnergy());
        assertTrue(gc.runEnabled());
    }

    @Test
    public void collisionIsCopiedSoLaterClientChangesDoNotLeakIn() {
        World w = new World();
        RuneLiteGameClient gc = gameClient(w);
        gc.snapshot();
        assertTrue(gc.collision().walkable(3210, 3211, 0));
        w.flags[10][11] = 0x100; // object placed after the snapshot
        assertTrue("script thread sees a consistent per-tick copy", gc.collision().walkable(3210, 3211, 0));
        gc.snapshot();
        assertFalse(gc.collision().walkable(3210, 3211, 0));
        assertTrue(gc.loaded(new Tile(3250, 3250, 0)));
        assertFalse(gc.loaded(new Tile(3400, 3250, 0)));
    }

    @Test
    public void depositInventoryButtonIsFoundByItsActionNotTheDepositWornConstant() {
        World w = new World();
        Widget worn = widget("Deposit worn items", new Rectangle(400, 300, 30, 30));
        Widget inv = widget("Deposit inventory", new Rectangle(360, 300, 30, 30));
        w.widgets.put(InterfaceID.Bankmain.DEPOSITWORN, worn);
        w.widgets.put(InterfaceID.Bankmain.DEPOSITINV, inv);
        RuneLiteGameClient gc = gameClient(w);
        Rect r = gc.layout().bankDepositInventory();
        assertNotNull(r);
        assertEquals(360, (int) r.x());
    }

    @Test
    public void bridgeRunsOnTheClientThreadAndReportsATimeoutWhenItIsStuck() throws Exception {
        World w = new World();
        w.clientThread = false;
        ExecutorService clientLoop = Executors.newSingleThreadExecutor();
        AtomicReference<Thread> loopThread = new AtomicReference<>();
        clientLoop.submit(() -> loopThread.set(Thread.currentThread())).get();
        Map<String, Object> c = new HashMap<>();
        c.put("isClientThread", (Fn) a -> Thread.currentThread() == loopThread.get());
        Client client = proxy(Client.class, c);
        ClientThread ct = new ClientThread() {
            @Override
            public void invoke(Runnable r) {
                clientLoop.execute(r);
            }
        };
        ClientThreadBridge bridge = new ClientThreadBridge(client, ct);
        assertEquals(Boolean.TRUE, bridge.call(client::isClientThread));

        clientLoop.execute(() -> {
            try {
                Thread.sleep(2500); // client thread busy (loading screen, freeze)
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        long t0 = System.nanoTime();
        // Phase 4.1: never blocks forever (as before), but reports the timeout instead of returning
        // a made-up fallback that a caller could mistake for a real answer.
        try {
            bridge.call(() -> "real");
            fail("a stuck client thread must not produce an answer");
        } catch (org.bbnors.api.model.ClientUnavailableException e) {
            assertEquals(org.bbnors.api.model.ClientUnavailableException.Kind.TIMEOUT, e.kind());
        }
        assertTrue((System.nanoTime() - t0) / 1_000_000L < 2400);
        assertEquals(1, bridge.timeouts());
        clientLoop.shutdownNow();
    }

    @Test
    public void liveReadsWithoutAnAnswerThrowInsteadOfReturningDefaults() {
        World w = new World();
        w.clientThread = false;   // script thread; the stub ClientThread never runs queued work
        RuneLiteGameClient gc = gameClient(w);
        long t0 = System.nanoTime();
        for (Runnable read : List.<Runnable>of(gc::selectionActive, gc::selectedItem, () -> gc.menu().isOpen(),
                () -> gc.layout().inventorySlot(0), () -> gc.interfaceTree(149))) {
            try {
                read.run();
                fail("no answer must not look like false / empty / not visible");
            } catch (org.bbnors.api.model.ClientUnavailableException e) {
                assertEquals(org.bbnors.api.model.ClientUnavailableException.Kind.TIMEOUT, e.kind());
            }
        }
        assertTrue("each read gives up after the bridge timeout", (System.nanoTime() - t0) / 1_000_000L < 5 * 2400);
        assertTrue(gc.bridgeStats(), gc.bridgeStats().contains("timeout 5"));
        assertTrue("the diagnostic text says why", gc.interfaceReport().startsWith("unavailable: client thread did not answer"));
        gc.close();
        try {
            gc.selectionActive();
            fail("closed bridge");
        } catch (org.bbnors.api.model.ClientUnavailableException e) {
            assertEquals(org.bbnors.api.model.ClientUnavailableException.Kind.UNAVAILABLE, e.kind());
        }
    }

    // ------------------------------------------------------------------ examine marking (Phase 4.1)

    @Test
    public void examineAnswersAreMarkedAndForgottenWithTheChatBuffer() {
        RuneLiteGameClient gc = gameClient(new World());
        assertTrue(gc.marksExamineMessages());
        gc.onChatMessage(new net.runelite.api.events.ChatMessage(null, net.runelite.api.ChatMessageType.GAMEMESSAGE, "", "Your ring shattered.", "", 0));
        gc.onChatMessage(new net.runelite.api.events.ChatMessage(null, net.runelite.api.ChatMessageType.ITEM_EXAMINE, "", "Logs cut from a tree.", "", 0));
        gc.onChatMessage(new net.runelite.api.events.ChatMessage(null, net.runelite.api.ChatMessageType.NPC_EXAMINE, "", "A banker.", "", 0));
        gc.onChatMessage(new net.runelite.api.events.ChatMessage(null, net.runelite.api.ChatMessageType.OBJECT_EXAMINE, "", "A tree.", "", 0));
        List<org.bbnors.api.model.ChatMessage> chat = gc.chatMessages();
        assertEquals(4, chat.size());
        assertFalse(gc.isExamineMessage(chat.get(0)));
        for (int i = 1; i < 4; i++) {
            assertEquals("examine text is still GAME (unchanged contract)", org.bbnors.api.model.ChatMessage.Type.GAME, chat.get(i).type());
            assertTrue(chat.get(i).text(), gc.isExamineMessage(chat.get(i)));
        }
        org.bbnors.api.model.ChatMessage examined = chat.get(1);
        for (int i = 0; i < 120; i++) {
            gc.onChatMessage(new net.runelite.api.events.ChatMessage(null, net.runelite.api.ChatMessageType.GAMEMESSAGE, "", "spam " + i, "", 0));
        }
        assertFalse("evicted with the buffer, not kept forever", gc.isExamineMessage(examined));
        assertFalse(gc.isExamineMessage(null));
    }

    // ------------------------------------------------------------------ atomic snapshot (Phase 4.1)

    @Test
    public void beforeTheFirstSnapshotNothingIsMadeUp() {
        RuneLiteGameClient gc = gameClient(new World());
        assertFalse(gc.current().available());
        assertEquals(-1, gc.tick());
        assertNull(gc.localPlayer());
        assertTrue(gc.npcs().isEmpty() && gc.players().isEmpty() && gc.objects().isEmpty() && gc.groundItems().isEmpty());
        assertTrue(gc.inventory().isEmpty() && gc.equipment().isEmpty() && gc.bank().isEmpty());
        assertFalse(gc.bankOpen());
        assertEquals(-1, gc.runEnergy());
        assertEquals(0, gc.idleTicks());
        assertSame(org.bbnors.api.model.PlayerStats.UNKNOWN, gc.stats());
        assertFalse("no scene yet: nothing is loaded", gc.loaded(new org.bbnors.api.model.Tile(3210, 3210, 0)));
    }

    @Test
    public void aSnapshotCannotBeChangedAfterPublication() {
        World w = new World();
        w.npcs.add(npc("Chicken", 5, false));
        RuneLiteGameClient gc = gameClient(w);
        gc.snapshot();
        ClientSnapshot s = gc.current();
        assertEquals(1, s.npcs().size());
        for (Runnable m : List.<Runnable>of(() -> s.npcs().add(null), () -> s.inventory().clear(), () -> s.players().clear(),
                () -> s.objects().clear(), () -> s.groundItems().clear(), () -> s.latest().clear())) {
            try {
                m.run();
                fail("snapshot collections are read-only");
            } catch (UnsupportedOperationException expected) {
                // ok
            }
        }
        w.npcs.clear();
        w.tick++;
        assertEquals("the client changing does not change a published snapshot", 1, s.npcs().size());
        gc.snapshot();
        assertEquals(0, gc.current().npcs().size());
        assertEquals(1, s.npcs().size());
        assertSame("getters read the newest snapshot", gc.current().npcs(), gc.npcs());
    }

    @Test
    public void readersOnOtherThreadsAlwaysSeeOneTicksData() throws Exception {
        World w = new World();
        List<NPC> pool = new ArrayList<>();
        for (int i = 0; i < 5; i++) pool.add(npc("Chicken", i, false));
        RuneLiteGameClient gc = gameClient(w);
        int base = 1000;
        // Tick base+k has exactly k % 5 NPCs: a reader that sees another count with that tick saw a torn snapshot.
        java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger checked = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<String> torn = new java.util.concurrent.atomic.AtomicReference<>();
        Thread reader = new Thread(() -> {
            while (!done.get()) {
                ClientSnapshot s = gc.current();
                if (!s.available()) continue;
                int expect = (s.tick() - base) % 5;
                if (s.npcs().size() != expect || s.latest().size() < expect || s.localPlayer() == null) {
                    torn.compareAndSet(null, "tick " + s.tick() + " with " + s.npcs().size() + " NPCs");
                }
                checked.incrementAndGet();
            }
        });
        // The API's pattern (GameReaction): getters, with the tick read before and after. Exact only
        // if the tick is published together with the data.
        Thread getterReader = new Thread(() -> {
            while (!done.get()) {
                int t1 = gc.tick();
                int n = gc.npcs().size();
                int t2 = gc.tick();
                if (t1 == t2 && t1 > base && n != (t1 - base) % 5) {
                    torn.compareAndSet(null, "getters: tick " + t1 + " with " + n + " NPCs");
                }
            }
        });
        reader.start();
        getterReader.start();
        for (int k = 1; k <= 3000; k++) {
            w.tick = base + k;
            w.npcs.clear();
            w.npcs.addAll(pool.subList(0, k % 5));
            gc.snapshot();
        }
        done.set(true);
        reader.join(5000);
        getterReader.join(5000);
        assertNull(torn.get(), torn.get());
        assertTrue("the reader really ran concurrently: " + checked.get(), checked.get() > 100);
        assertEquals(base + 3000, gc.tick());
    }

    // ------------------------------------------------------------------ walls and footprints (reachability)

    @Test
    public void wallFlagsOnEitherSideOfAnEdgeAreAWall() {
        World w = new World();
        // A fence on the east edge of (3210, 3211), flagged on that tile only.
        w.flags[10][11] = net.runelite.api.CollisionDataFlag.BLOCK_MOVEMENT_EAST;
        // A fence flagged only on the far tile: the north edge of (3215, 3215) seen from (3215, 3216).
        w.flags[15][16] = net.runelite.api.CollisionDataFlag.BLOCK_MOVEMENT_SOUTH;
        RuneLiteGameClient gc = gameClient(w);
        gc.snapshot();
        org.bbnors.api.model.CollisionMap map = gc.collision();
        assertTrue(map.wallBetween(3210, 3211, 0, 1, 0));
        assertTrue("same edge seen from the other side", map.wallBetween(3211, 3211, 0, -1, 0));
        assertTrue("flag only on the far tile still counts", map.wallBetween(3215, 3215, 0, 0, 1));
        assertFalse(map.wallBetween(3210, 3211, 0, 0, 1));
        assertFalse("diagonals are not edges", map.wallBetween(3210, 3211, 0, 1, 1));
        assertFalse("outside the scene", map.wallBetween(100, 100, 0, 1, 0));
    }

    @Test
    public void aGameObjectsFootprintComesFromItsSceneLocationAndSize() {
        World w = new World();
        Client client = w.client();
        Map<String, Object> o = new HashMap<>();
        o.put("getSceneMinLocation", new net.runelite.api.Point(10, 20));
        o.put("sizeX", 2);
        o.put("sizeY", 3);
        net.runelite.api.GameObject big = proxy(net.runelite.api.GameObject.class, o);
        org.bbnors.api.model.Area fp = RuneLiteGameObject.footprintOf(big, client, new org.bbnors.api.model.Tile(3211, 3221, 0));
        assertEquals(new org.bbnors.api.model.Area(3210, 3220, 3211, 3222, 0), fp);
        net.runelite.api.WallObject wall = proxy(net.runelite.api.WallObject.class, Map.of());
        assertEquals("walls cover their own tile", new org.bbnors.api.model.Area(3205, 3206, 3205, 3206, 0),
                RuneLiteGameObject.footprintOf(wall, client, new org.bbnors.api.model.Tile(3205, 3206, 0)));
    }

    @Test
    public void highlightIgnoresStaleTargets() {
        World w = new World();
        NPC chicken = npc("Chicken", 5, false);
        w.npcs.add(chicken);
        RuneLiteGameClient gc = gameClient(w);
        gc.snapshot();
        Npc held = gc.npcs().get(0);
        assertNotNull(gc.latest(((RuneLiteEntity) held).raw()));
        w.npcs.clear();
        gc.snapshot();
        assertNull("overlay resolves the raw NPC: gone -> nothing drawn", gc.latest(((RuneLiteEntity) held).raw()));
    }

    private static Widget widget(String action, Rectangle bounds) {
        Map<String, Object> m = new HashMap<>();
        m.put("getActions", new String[]{action});
        m.put("getBounds", bounds);
        m.put("isHidden", false);
        return proxy(Widget.class, m);
    }

    @SuppressWarnings("unused")
    private static <T> Iterator<T> none() {
        return List.<T>of().iterator();
    }

    @Test
    public void theDepositBoxIsInterfaceGroup192AndEveryKnownInterfaceHasAGroup() {
        assertEquals(192, InterfaceID.BANK_DEPOSITBOX);
        assertEquals(InterfaceID.BANK_DEPOSITBOX, RuneLiteInterfaces.group(org.bbnors.api.model.KnownInterface.DEPOSIT_BOX));
        for (org.bbnors.api.model.KnownInterface k : org.bbnors.api.model.KnownInterface.values()) {
            assertTrue(k + " maps to a group", RuneLiteInterfaces.group(k) > 0);
        }
    }
}
