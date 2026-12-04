package org.bbnors.api.game;

import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Player;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Phase 4.2: the tick boundary in {@link GameReaction}. A scripted client (no simulator, no clock,
 * no sleeps) changes the tick and the state at an exact read, so each interleaving is reproduced
 * deterministically.
 *
 * <p>The defect (4.1): {@code now()} checked the tick, then read the state separately. If a tick
 * was published between the two, the new tick's state (with the real answer) was folded into the
 * baseline as "stale", and the answer was never reported.
 */
public class TickBoundaryTest {

    private static final int CLICK_TICK = 10;
    private static final int LEVEL_UP = 233;
    private static final int MAKE_X = 270;

    /** A game client whose every value the test sets, with one-shot hooks on exact reads. */
    static final class Scripted {
        int tick = CLICK_TICK;
        List<Item> inventory = new ArrayList<>();
        Set<Integer> open = new HashSet<>();
        List<ChatMessage> chat = new ArrayList<>();
        int animation = -1;
        double health = -1;
        long chatSeq;
        int tickReads;
        int inventoryReads;
        /** Runs right after the n-th tick() read returns (1-based, counted from {@link #arm()}). */
        int afterTickRead = -1;
        Runnable afterTick;
        /** Runs right before the n-th inventory() read returns its value. */
        int beforeInventoryRead = -1;
        Runnable beforeInventory;

        void arm() {
            tickReads = 0;
            inventoryReads = 0;
        }

        void message(int stampTick, String text) {
            chat.add(new ChatMessage(++chatSeq, stampTick, ChatMessage.Type.GAME, "", text));
        }

        GameClient client() {
            Player me = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (p, m, a) -> switch (m.getName()) {
                case "animation" -> animation;
                case "health" -> health;
                case "moving" -> false;
                case "name" -> "me";
                default -> defaultValue(m.getReturnType());
            });
            return (GameClient) Proxy.newProxyInstance(GameClient.class.getClassLoader(), new Class<?>[]{GameClient.class}, (p, m, a) -> {
                switch (m.getName()) {
                    case "tick": {
                        int value = tick;
                        if (++tickReads == afterTickRead && afterTick != null) afterTick.run();
                        return value;
                    }
                    case "inventory": {
                        if (++inventoryReads == beforeInventoryRead && beforeInventory != null) beforeInventory.run();
                        return List.copyOf(inventory);
                    }
                    case "openInterfaces": return Set.copyOf(open);
                    case "chatMessages": return List.copyOf(chat);
                    case "localPlayer": return me;
                    case "knownGroup": return a[0] == KnownInterface.LEVEL_UP ? LEVEL_UP : a[0] == KnownInterface.MAKE_X ? MAKE_X : -1;
                    case "hashCode": return System.identityHashCode(p);
                    case "equals": return p == a[0];
                    case "toString": return "Scripted";
                    default: return defaultValue(m.getReturnType());
                }
            });
        }

        private static Object defaultValue(Class<?> t) {
            if (t == boolean.class) return false;
            if (t == int.class) return 0;
            if (t == long.class) return 0L;
            if (t == double.class) return 0d;
            if (List.class.isAssignableFrom(t)) return List.of();
            if (Set.class.isAssignableFrom(t)) return Set.of();
            return null;
        }
    }

    private Scripted s;
    private GameReaction r;

    private static Item knife() {
        return new Item(946, "Knife", 1, 0, List.of("Use"));
    }

    private static Item logs() {
        return new Item(1511, "Logs", 1, 1, List.of("Use"));
    }

    /** The answer to "use knife on logs": the logs are gone (slot 1 changed). */
    private void answer() {
        s.inventory = new ArrayList<>(List.of(knife()));
    }

    /** Something else entirely: coins appear in slot 5. */
    private void unrelated() {
        s.inventory = new ArrayList<>(s.inventory);
        s.inventory.add(new Item(995, "Coins", 10, 5, List.of()));
    }

    @Before
    public void clickAtTick10() {
        s = new Scripted();
        s.inventory = new ArrayList<>(List.of(knife(), logs()));
        r = GameReaction.capture(new GameState(s.client()), GameReaction.Subject.of(List.of("Knife", "Logs"), Set.of(0, 1)));
        r.markClick();   // the press, on tick 10
        s.arm();
    }

    private GameReaction.Kind pollUntilSomething(int polls) {
        GameReaction.Kind k = GameReaction.Kind.NONE;
        for (int i = 0; i < polls && k == GameReaction.Kind.NONE; i++) k = r.now().kind();
        return k;
    }

    // ---------------------------------------------------------------- the race itself

    @Test
    public void tickAdvancesImmediatelyAfterTheTickCheck() {
        // The poll's first tick() read returns 10; right after it, tick 11 is published with the answer.
        s.afterTickRead = 1;
        s.afterTick = () -> {
            s.tick = CLICK_TICK + 1;
            answer();
        };
        assertEquals("the answer on tick 11 must not be folded away as stale", GameReaction.Kind.INVENTORY, pollUntilSomething(5));
    }

    @Test
    public void tickAdvancesImmediatelyBeforeSnapshotAcquisition() {
        // The tick reads 10, then just before the inventory is read, tick 11 is published with the answer.
        s.beforeInventoryRead = 1;
        s.beforeInventory = () -> {
            s.tick = CLICK_TICK + 1;
            answer();
        };
        assertEquals(GameReaction.Kind.INVENTORY, pollUntilSomething(5));
    }

    @Test
    public void anInterfaceShownByAClientEventBeforeTheTickMovesIsNotFolded() {
        // Interfaces are published by events and can show tick 11's answer while the tick still reads 10.
        s.open.add(MAKE_X);
        assertEquals("interfaces are never folded after the press", GameReaction.Kind.INTERFACE, r.now().kind());
        s.tick = CLICK_TICK + 1;
        assertEquals("and the answer is still there on the next poll", GameReaction.Kind.INTERFACE, r.now().kind());
    }

    // ---------------------------------------------------------------- ordinary boundaries

    @Test
    public void aLegitimateResponseOnTheFirstNewTickIsProof() {
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
        s.tick = CLICK_TICK + 1;
        answer();
        GameReaction.Observed o = r.now();
        assertEquals(GameReaction.Kind.INVENTORY, o.kind());
        assertTrue(o.proof());
    }

    @Test
    public void anUnrelatedResponseOnTheFirstNewTickIsIgnored() {
        s.tick = CLICK_TICK + 1;
        unrelated();
        s.message(CLICK_TICK + 1, "Your ring of recoil has shattered.");
        for (int i = 0; i < 3; i++) assertEquals(GameReaction.Kind.NONE, r.now().kind());
        assertTrue(r.ignored().toString(), r.ignored().contains("unrelated inventory change"));
        assertTrue(r.ignored().toString(), r.ignored().stream().anyMatch(x -> x.startsWith("unrelated game message")));
    }

    @Test
    public void aResponseSeveralTicksLateIsStillProof() {
        for (int t = CLICK_TICK; t <= CLICK_TICK + 3; t++) {
            s.tick = t;
            assertEquals("nothing yet on tick " + t, GameReaction.Kind.NONE, r.now().kind());
        }
        s.tick = CLICK_TICK + 4;
        answer();
        assertEquals(GameReaction.Kind.INVENTORY, r.now().kind());
    }

    @Test
    public void aChangeOnTheClicksOwnTickIsNotAccepted() {
        answer();   // the subject's slot changes while the tick is still 10: an earlier action's answer
        s.message(CLICK_TICK, "You get some logs.");
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
        assertTrue(r.ignored().toString(), r.ignored().stream().anyMatch(x -> x.startsWith("stale change on the click's own tick")));
        s.tick = CLICK_TICK + 1;   // nothing else happens on the next tick
        for (int i = 0; i < 3; i++) assertEquals("the stale change does not come back as proof", GameReaction.Kind.NONE, r.now().kind());
    }

    @Test
    public void repeatedPollingDoesNotConsumeEvidenceOrProof() {
        s.tick = CLICK_TICK + 1;
        s.message(CLICK_TICK + 1, "The logs are damp.");
        for (int i = 0; i < 5; i++) assertEquals("evidence stays evidence", GameReaction.Kind.MESSAGE, r.now().kind());
        answer();
        for (int i = 0; i < 5; i++) assertEquals("proof stays proof", GameReaction.Kind.INVENTORY, r.now().kind());
    }

    @Test
    public void chatIsJudgedByItsOwnTickStamp() {
        s.message(CLICK_TICK, "The logs are damp.");       // stamped with the click's tick: stale
        assertEquals(GameReaction.Kind.NONE, r.now().kind());
        s.message(CLICK_TICK + 1, "The logs are damp.");   // stamped later: evidence (not proof)
        GameReaction.Observed o = r.now();
        assertEquals(GameReaction.Kind.MESSAGE, o.kind());
        assertTrue(o.evidenceOnly());
    }

    @Test
    public void aLevelUpBoxOnTheNextTickIsNotAnAnswer() {
        s.tick = CLICK_TICK + 1;
        s.open.add(LEVEL_UP);
        for (int i = 0; i < 3; i++) assertEquals(GameReaction.Kind.NONE, r.now().kind());
    }

    @Test
    public void anInterfaceOpenAtThePressIsNotANewAnswer() {
        Scripted s2 = new Scripted();
        s2.inventory = new ArrayList<>(List.of(knife(), logs()));
        s2.open.add(MAKE_X);   // already open before the click
        GameReaction r2 = GameReaction.capture(new GameState(s2.client()), GameReaction.Subject.of(List.of("Knife", "Logs"), Set.of(0, 1)));
        r2.markClick();
        s2.tick = CLICK_TICK + 2;
        assertEquals(GameReaction.Kind.NONE, r2.now().kind());
    }
}
