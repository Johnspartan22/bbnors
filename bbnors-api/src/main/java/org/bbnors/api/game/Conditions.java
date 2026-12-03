package org.bbnors.api.game;

import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.Item;
import org.bbnors.api.model.KnownInterface;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.model.PlayerStats;
import org.bbnors.api.model.Skill;
import org.bbnors.api.model.Tile;
import org.bbnors.engine.InteractionEngine;
import org.bbnors.engine.timing.Waits;

import java.time.Duration;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Ready-made {@link Condition}s for real game-state changes. Use with
 * {@link org.bbnors.api.script.ScriptContext#waitFor(Condition, Duration)}:
 * <pre>{@code
 *   Condition xp = ctx.conditions().xpGained(Skill.MINING);      // baseline captured now
 *   ctx.interact(rock, "Mine");
 *   WaitResult r = ctx.waitFor(xp.or(ctx.conditions().chatContains("no ore")), Duration.ofSeconds(8));
 *   if (!r.met()) ctx.log().warn(r.reason());
 * }</pre>
 * Conditions about change capture their baseline when created, so create them just before the
 * action that should cause the change.
 */
public final class Conditions {

    private final GameState state;
    private final InteractionEngine engine;
    private final Interfaces interfaces;
    private final Dialogue dialogue;
    private final Chat chat;

    public Conditions(GameState state, InteractionEngine engine, Interfaces interfaces, Dialogue dialogue, Chat chat) {
        this.state = state;
        this.engine = engine;
        this.interfaces = interfaces;
        this.dialogue = dialogue;
        this.chat = chat;
    }

    /** Polls {@code c} every 50 ms until it holds or {@code timeout} passes (engine clock). */
    public static WaitResult await(InteractionEngine engine, Condition c, Duration timeout) {
        Waits.Result r = engine.waitUntil(c).timeout(timeout).poll(Duration.ofMillis(50)).await();
        long ms = r.elapsedNanos() / 1_000_000;
        if (r.satisfied()) return new WaitResult(true, ms, c.description(), "");
        if (r.interrupted()) {
            // The runner is stopping the script: stop here rather than report "not met" and carry on.
            throw new java.util.concurrent.CancellationException("script stopped while waiting for: " + c.description());
        }
        return new WaitResult(false, ms, c.description(), "timed out after " + timeout.toMillis() + " ms waiting for: " + c.description());
    }

    /** Same as {@link #await(InteractionEngine, Condition, Duration)} on this script's engine. */
    public WaitResult await(Condition c, Duration timeout) {
        return await(engine, c, timeout);
    }

    // ---------------------------------------------------------------- stats

    /** Any XP gained in {@code skill} since this call. */
    public Condition xpGained(Skill skill) {
        return xpGained(skill, 1);
    }

    /** At least {@code amount} XP gained in {@code skill} since this call. */
    public Condition xpGained(Skill skill, int amount) {
        int base = stats().xp(skill);
        return Condition.of(amount + "+ xp gained in " + skill.displayName(),
                () -> base >= 0 && stats().xp(skill) - base >= amount);
    }

    /** Hitpoints differ from now (healed or damaged). */
    public Condition hpChanged() {
        int base = stats().hitpoints();
        return Condition.of("hitpoints change from " + base, () -> stats().hitpoints() != base);
    }

    /** HP percent at or below {@code percent}. */
    public Condition hpAtMostPercent(int percent) {
        return Condition.of("hitpoints <= " + percent + "%", () -> {
            int p = stats().hitpointsPercent();
            return p >= 0 && p <= percent;
        });
    }

    /** Any level, boost, XP, HP or prayer value differs from now. */
    public Condition statsChanged() {
        PlayerStats base = stats();
        return Condition.of("stats change", () -> {
            PlayerStats now = stats();
            if (now.hitpoints() != base.hitpoints() || now.prayer() != base.prayer()) return true;
            for (Skill s : Skill.values()) {
                if (now.boosted(s) != base.boosted(s) || now.xp(s) != base.xp(s)) return true;
            }
            return false;
        });
    }

    /** {@code skill}'s current (boosted) level satisfies {@code test} (e.g. boost wore off). */
    public Condition boostedLevel(Skill skill, IntPredicate test, String description) {
        return Condition.of(skill.displayName() + " level " + description, () -> test.test(stats().boosted(skill)));
    }

    // ---------------------------------------------------------------- player

    /** Not animating and not moving right now. */
    public Condition idle() {
        return Condition.of("player idle", () -> {
            Player p = state.localPlayer();
            return p != null && p.idle();
        });
    }

    /** Idle for {@code ticks} consecutive game ticks (debounces gaps between animations). */
    public Condition idleFor(int ticks) {
        return Condition.of("player idle for " + ticks + " ticks", () -> state.client().idleTicks() >= ticks);
    }

    public Condition animating() {
        return Condition.of("player animating", () -> {
            Player p = state.localPlayer();
            return p != null && p.animation() != -1;
        });
    }

    public Condition moving() {
        return Condition.of("player moving", () -> {
            Player p = state.localPlayer();
            return p != null && p.moving();
        });
    }

    /** Player standing on {@code tile}. */
    public Condition at(Tile tile) {
        return Condition.of("player at " + tile, () -> tile.equals(state.playerTile()));
    }

    // ---------------------------------------------------------------- inventory

    /** Any inventory difference from now (an item moved, appeared, was used up...). */
    public Condition inventoryChanged() {
        List<Item> base = inventory();
        return Condition.of("inventory changes", () -> !inventory().equals(base));
    }

    /** Total quantity of {@code name} differs from now. */
    public Condition inventoryCountChanged(String name) {
        int base = count(name);
        return Condition.of("'" + name + "' count changes from " + base, () -> count(name) != base);
    }

    /** Total quantity of {@code name} satisfies {@code test}. */
    public Condition inventoryCount(String name, IntPredicate test, String description) {
        return Condition.of("'" + name + "' count " + description, () -> test.test(count(name)));
    }

    /** At least {@code amount} more {@code name} than now (an item was produced / received). */
    public Condition itemProduced(String name, int amount) {
        int base = count(name);
        return Condition.of(amount + " more '" + name + "' (from " + base + ")", () -> count(name) - base >= amount);
    }

    public Condition itemPresent(String name) {
        return Condition.of("'" + name + "' in inventory", () -> count(name) > 0);
    }

    public Condition itemGone(String name) {
        return Condition.of("no '" + name + "' in inventory", () -> count(name) == 0);
    }

    // ---------------------------------------------------------------- interfaces / dialogue

    public Condition interfaceOpen(int group) {
        return Condition.of("interface " + group + " open", () -> interfaces.isOpen(group));
    }

    public Condition interfaceOpen(KnownInterface kind) {
        return Condition.of(kind + " open", () -> interfaces.isOpen(kind));
    }

    public Condition interfaceClosed(int group) {
        return Condition.of("interface " + group + " closed", () -> !interfaces.isOpen(group));
    }

    public Condition interfaceClosed(KnownInterface kind) {
        return Condition.of(kind + " closed", () -> !interfaces.isOpen(kind));
    }

    public Condition dialogueOpen() {
        return Condition.of("dialogue open", dialogue::isOpen);
    }

    public Condition dialogueClosed() {
        return Condition.of("dialogue closed", () -> !dialogue.isOpen());
    }

    /** The dialogue differs from now: new text, new speaker, options shown, input shown, or closed. */
    public Condition dialogueAdvanced() {
        String base = dialogue.state().signature();
        return Condition.of("dialogue advances", () -> !dialogue.state().signature().equals(base));
    }

    public Condition dialogueOptionsShown() {
        return Condition.of("dialogue options shown", () -> dialogue.type() == Dialogue.Type.OPTIONS);
    }

    // ---------------------------------------------------------------- world

    /**
     * The object is gone: no object with the same id remains on its tile (a depleted rock or
     * felled tree is replaced by a different id, so this also means "changed state").
     */
    public Condition objectGone(GameObject obj) {
        int id = obj.id();
        Tile tile = obj.tile();
        // Objects only change once per tick: scan the scene at most once per tick, not every poll.
        int[] lastTick = {Integer.MIN_VALUE};
        boolean[] last = {false};
        return Condition.of("'" + obj.name() + "' at " + tile + " gone/changed", () -> {
            int t = state.client().tick();
            if (t != lastTick[0]) {
                lastTick[0] = t;
                last[0] = state.client().objects().stream().noneMatch(o -> o.id() == id && tile.equals(o.tile()));
            }
            return last[0];
        });
    }

    /** The NPC (or any entity) no longer exists (despawned, died). */
    public Condition gone(Entity e) {
        return Condition.of("'" + e.name() + "' gone", () -> !state.client().refresh(e).valid());
    }

    /** An NPC named {@code name} exists nearby (within {@code distance} tiles). */
    public Condition npcNearby(String name, int distance) {
        return Condition.of("'" + name + "' within " + distance, () -> state.npcs().name(name).within(distance).exists());
    }

    /** A game message containing any of {@code fragments} arrived after this call. */
    public Condition chatContains(String... fragments) {
        long mark = chat.mark();
        return Condition.of("chat contains " + String.join(" | ", fragments), () -> chat.gameSince(mark, fragments));
    }

    /** {@code ticks} game ticks have passed since this call. */
    public Condition ticksPassed(int ticks) {
        int base = state.client().tick();
        return Condition.of(ticks + " ticks pass", () -> state.client().tick() - base >= ticks);
    }

    /** The NPC still exists (not despawned or dead). */
    public Condition npcValid(Npc npc) {
        return Condition.of("'" + npc.name() + "' still present", () -> state.client().refresh(npc).valid());
    }

    // ---------------------------------------------------------------- helpers

    private PlayerStats stats() {
        PlayerStats s = state.client().stats();
        return s != null ? s : PlayerStats.UNKNOWN;
    }

    /** Straight from the client's current snapshot: no cache invalidation in polling loops. */
    private List<Item> inventory() {
        return state.client().inventory();
    }

    private int count(String name) {
        int n = 0;
        for (Item i : inventory()) {
            if (i.name().equalsIgnoreCase(name)) n += i.quantity();
        }
        return n;
    }
}
