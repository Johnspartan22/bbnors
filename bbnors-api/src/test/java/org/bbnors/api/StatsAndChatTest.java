package org.bbnors.api;

import org.bbnors.api.game.Chat;
import org.bbnors.api.game.GameState;
import org.bbnors.api.game.Inventory;
import org.bbnors.api.game.Stats;
import org.bbnors.api.model.ChatMessage;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.PlayerStats;
import org.bbnors.api.model.Skill;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.sim.SimulatedGame;
import org.bbnors.api.sim.Simulation;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Player stats, chat history and the noted/stackable item flags (added 2026-12-01). Simulated only. */
public class StatsAndChatTest {

    // ------------------------------------------------------------------ PlayerStats (pure)

    @Test
    public void unknownStatsAreMinusOneAndNotKnown() {
        PlayerStats s = PlayerStats.UNKNOWN;
        assertFalse(s.known());
        assertEquals(-1, s.real(Skill.MINING));
        assertEquals(-1, s.hitpointsPercent());
        assertEquals(0, s.boost(Skill.STRENGTH));
        assertEquals(-1, s.combatLevel());
    }

    @Test
    public void combatLevelFormula() {
        assertEquals(3, PlayerStats.computeCombatLevel(1, 1, 1, 10, 1, 1, 1));
        assertEquals(126, PlayerStats.computeCombatLevel(99, 99, 99, 99, 99, 99, 99));
        assertEquals(-1, PlayerStats.computeCombatLevel(1, 1, 1, -1, 1, 1, 1));
    }

    @Test
    public void boostsDrainsAndPercentages() {
        PlayerStats s = PlayerStats.builder()
                .skill(Skill.STRENGTH, 70, 83, 737_627)
                .skill(Skill.DEFENCE, 70, 62, 737_627)
                .skill(Skill.HITPOINTS, 80, 41, 1_986_068)
                .skill(Skill.PRAYER, 52, 13, 123_660)
                .build();
        assertTrue(s.known());
        assertEquals(13, s.boost(Skill.STRENGTH));
        assertEquals(-8, s.boost(Skill.DEFENCE));
        assertEquals(51, s.hitpointsPercent());  // floor(41*100/80)
        assertEquals(25, s.prayerPercent());     // floor(13*100/52)
    }

    @Test
    public void poisonClassification() {
        PlayerStats none = PlayerStats.builder().poisonValue(0).build();
        PlayerStats poison = PlayerStats.builder().poisonValue(23).build();
        PlayerStats venom = PlayerStats.builder().poisonValue(1_000_005).build();
        PlayerStats antipoison = PlayerStats.builder().poisonValue(-10).build();
        PlayerStats antivenom = PlayerStats.builder().poisonValue(-50).build();

        assertFalse(none.poisoned() || none.venomed() || none.poisonImmune());
        assertTrue(poison.poisoned());
        assertFalse(poison.venomed());
        assertEquals(5, poison.poisonDamage());       // ceil(23 / 5)
        assertTrue(venom.venomed());
        assertFalse(venom.poisoned());
        assertEquals(16, venom.poisonDamage());       // (1_000_005 - 999_997) * 2
        assertTrue(antipoison.poisonImmune());
        assertFalse(antipoison.venomImmune());
        assertTrue(antivenom.poisonImmune() && antivenom.venomImmune());
    }

    @Test
    public void xpTable() {
        assertEquals(1, SimulatedGame.levelForXp(0));
        assertEquals(1, SimulatedGame.levelForXp(82));
        assertEquals(2, SimulatedGame.levelForXp(83));
        assertEquals(10, SimulatedGame.levelForXp(1154));
        assertEquals(98, SimulatedGame.levelForXp(13_034_430));
        assertEquals(99, SimulatedGame.levelForXp(13_034_431));
    }

    // ------------------------------------------------------------------ Stats through the simulator

    @Test
    public void statsManagerReadsTheSimulator() {
        Simulation sim = Simulation.create(11);
        Stats stats = sim.context().stats();
        assertTrue(stats.known());
        assertEquals(10, stats.maxHp());
        assertEquals(100, stats.hpPercent());
        assertEquals(3, stats.combatLevel());
        assertEquals(301, stats.world());

        sim.game().damage(3);
        assertEquals(7, stats.hp());
        assertEquals(70, stats.hpPercent());
        assertEquals(3, stats.hpMissing());

        sim.game().setSkill(Skill.STRENGTH, 737_627, 83);   // 70 base, boosted to 83
        assertEquals(70, stats.base(Skill.STRENGTH));
        assertEquals(83, stats.boosted(Skill.STRENGTH));
        assertEquals(13, stats.boost(Skill.STRENGTH));
        assertTrue(stats.isBoosted(Skill.STRENGTH));
        assertTrue(stats.hasLevel(Skill.STRENGTH, 70));
        assertFalse(stats.hasLevel(Skill.STRENGTH, 71));

        sim.game().setPoison(1_000_001);
        assertTrue(stats.venomed());
        assertTrue(stats.poisonedOrVenomed());
    }

    @Test
    public void choppingGivesXpAndAChatMessage() {
        Simulation sim = Simulation.create(7);
        ScriptContext ctx = sim.context();
        long mark = ctx.chat().mark();
        int xpBefore = ctx.stats().xp(Skill.WOODCUTTING);

        Optional<GameObject> tree = ctx.objects().name("Tree").action("Chop down").nearest();
        assertTrue(tree.isPresent());
        // The trees are behind the fence: walk over first, as the woodcutter integration test does.
        ctx.walking().walkTo(tree.get().tile(), 4, Duration.ofSeconds(60));
        assertTrue(ctx.interact(tree.get(), "Chop down"));
        boolean gained = ctx.waitUntil(() -> ctx.stats().xp(Skill.WOODCUTTING) > xpBefore)
                .timeout(Duration.ofSeconds(90)).test();

        assertTrue("no woodcutting xp after chopping", gained);
        assertEquals(25 * sim.game().logsChopped(), ctx.stats().xp(Skill.WOODCUTTING) - xpBefore);
        assertTrue(ctx.chat().gameSince(mark, "you get some logs"));
        assertTrue(ctx.inventory().contains("Logs"));
    }

    // ------------------------------------------------------------------ Chat

    @Test
    public void chatMarksAndFilters() {
        Simulation sim = Simulation.create(1);
        Chat chat = sim.context().chat();
        assertEquals(0, chat.mark());
        assertTrue(chat.last().isEmpty());

        sim.game().addGameMessage("Welcome to <col=ff0000>nowhere</col>.");
        long mark = chat.mark();
        sim.game().addGameMessage("There is no ore currently available in this rock.");
        sim.game().addGameMessage("You need a pickaxe to mine this rock.");

        assertEquals(2, chat.since(mark).size());
        assertTrue(chat.gameSince(mark, "NO ORE"));
        assertFalse(chat.gameSince(chat.mark(), "no ore"));
        assertEquals("You need a pickaxe to mine this rock.", chat.lastGame().orElseThrow().text());
        assertTrue(chat.lastMatching(Pattern.compile("^Welcome")).isPresent());
        assertEquals(ChatMessage.Type.GAME, chat.last().orElseThrow().type());
    }

    @Test
    public void chatHistoryIsBounded() {
        Simulation sim = Simulation.create(2);
        for (int i = 0; i < 250; i++) sim.game().addGameMessage("m" + i);
        List<ChatMessage> all = sim.context().chat().messages();
        assertEquals(100, all.size());
        assertEquals("m249", all.get(all.size() - 1).text());
        assertEquals(250, all.get(all.size() - 1).seq());
    }

    // ------------------------------------------------------------------ Item flags

    @Test
    public void legacyItemConstructorDefaultsFlags() {
        Item i = new Item(440, "Iron ore", 1, 0, List.of("Drop"));
        assertFalse(i.noted());
        assertFalse(i.stackable());
    }

    @Test
    public void inventoryDistinguishesNotedItems() {
        List<Item> items = List.of(
                new Item(440, "Iron ore", 1, 0, List.of("Drop")),
                new Item(440, "Iron ore", 1, 1, List.of("Drop")),
                new Item(441, "Iron ore", 150, 2, List.of("Drop"), true, true),
                new Item(995, "Coins", 5000, 3, List.of("Drop"), false, true));
        Inventory inv = new Inventory(new GameState(fakeClient(items)), null, null);

        assertEquals(152, inv.count("Iron ore"));
        assertEquals(2, inv.countUnnoted("Iron ore"));
        assertEquals(150, inv.countNoted("Iron ore"));
        assertEquals(0, inv.firstUnnoted("Iron ore").orElseThrow().slot());
        assertEquals(2, inv.firstNoted("Iron ore").orElseThrow().slot());
        assertTrue(inv.canStack("Coins", false));
        assertTrue(inv.canStack("Iron ore", true));
        assertFalse(inv.canStack("Iron ore", false));
        assertEquals(24, inv.emptySlots());
    }

    /** A GameClient that only answers inventory questions. */
    private static GameClient fakeClient(List<Item> items) {
        return (GameClient) Proxy.newProxyInstance(GameClient.class.getClassLoader(), new Class<?>[]{GameClient.class},
                (proxy, m, args) -> switch (m.getName()) {
                    case "inventory" -> items;
                    case "inventoryCapacity" -> 28;
                    case "tick" -> 1;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> m.getReturnType() == boolean.class ? false : null;
                });
    }
}
