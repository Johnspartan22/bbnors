package org.bbnors.api.script;

import org.bbnors.api.game.Bank;
import org.bbnors.api.game.CameraActions;
import org.bbnors.api.game.Chat;
import org.bbnors.api.game.Condition;
import org.bbnors.api.game.Conditions;
import org.bbnors.api.game.DepositBox;
import org.bbnors.api.game.Dialogue;
import org.bbnors.api.game.Interfaces;
import org.bbnors.api.game.NpcService;
import org.bbnors.api.game.Production;
import org.bbnors.api.game.Timers;
import org.bbnors.api.game.WaitResult;
import org.bbnors.api.game.Equipment;
import org.bbnors.api.game.GameState;
import org.bbnors.api.game.Interactions;
import org.bbnors.api.game.Inventory;
import org.bbnors.api.game.Stats;
import org.bbnors.api.game.Walking;
import org.bbnors.api.game.Widgets;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.model.GameObject;
import org.bbnors.api.model.GroundItem;
import org.bbnors.api.model.Npc;
import org.bbnors.api.model.Player;
import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.query.EntityQuery;
import org.bbnors.api.web.WebWalker;
import org.bbnors.core.log.Log;
import org.bbnors.core.random.Rng;
import org.bbnors.engine.InteractionEngine;
import org.bbnors.engine.timing.Waits;

import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * Everything a script uses, in one object. Scripts receive it in every callback:
 * <pre>{@code
 *   ctx.objects().name("Tree").nearest().ifPresent(t -> ctx.interact(t, "Chop down"));
 *   ctx.waitUntil(() -> ctx.player().animation() != -1).timeout(Duration.ofSeconds(3)).await();
 * }</pre>
 * Subsystems with internal state (engine, managers) are shared; the {@link Rng} is private to
 * the script thread.
 */
public final class ScriptContext {

    private final GameState state;
    private final InteractionEngine engine;
    private final Rng rng;
    private final Log log;
    private final CameraActions camera;
    private final Interactions interactions;
    private final Walking walking;
    private final Inventory inventory;
    private final Bank bank;
    private final Equipment equipment;
    private final Widgets widgets;
    private final Stats stats;
    private final Chat chat;
    private final Interfaces interfaces;
    private final DepositBox depositBox;
    private final Dialogue dialogue;
    private final Production production;
    private final NpcService services;
    private final Conditions conditions;
    private final Timers timers;
    private final ActionTracker actions;
    private volatile ScriptRunner runner;
    private volatile String status = "";
    private volatile long heartbeatNanos = System.nanoTime();

    public ScriptContext(GameClient client, InteractionEngine engine, Rng rng, String scriptName) {
        this(client, engine, rng, scriptName, new ActionTracker());
    }

    /**
     * @param actions shared tracker (the RuneLite plugin passes one tracker to every script so its
     *                overlays and API log always read the same instance)
     */
    public ScriptContext(GameClient client, InteractionEngine engine, Rng rng, String scriptName, ActionTracker actions) {
        this.actions = actions;
        actions.setClock(engine.clock()::nanos);
        actions.setGate(this::checkStop);
        this.state = new GameState(client);
        this.engine = engine;
        this.rng = rng;
        this.log = Log.get(scriptName);
        this.camera = new CameraActions(state, engine);
        this.interactions = new Interactions(state, engine, camera, rng.split(), actions);
        this.walking = new Walking(state, engine, interactions, rng.split());
        this.inventory = new Inventory(state, interactions, engine);
        this.bank = new Bank(state, engine, interactions, walking, rng.split());
        this.equipment = new Equipment(state, engine, inventory);
        this.widgets = new Widgets(state, interactions);
        this.stats = new Stats(state);
        this.chat = new Chat(state);
        this.interfaces = new Interfaces(state, interactions, engine);
        this.depositBox = new DepositBox(state, engine, interactions, interfaces, walking);
        // Own stream (not rng.split()): splitting would advance the script's rng and change the
        // behaviour of existing deterministic scripts and simulations.
        this.dialogue = new Dialogue(state, interfaces, engine, new Rng(0x5EED_D1A1L ^ scriptName.hashCode()), actions);
        this.production = new Production(state, interfaces, dialogue, engine, actions);
        this.services = new NpcService(state, inventory, interfaces, dialogue, production, interactions, chat, engine);
        this.conditions = new Conditions(state, engine, interfaces, dialogue, chat);
        this.timers = new Timers(state, engine.clock()::nanos);
    }

    void bind(ScriptRunner r) {
        runner = r;
    }

    /** What the framework is doing: tracked API calls, planned steps, current target and destination. */
    public ActionTracker actions() { return actions; }
    public GameState game() { return state; }
    public GameClient client() { return state.client(); }
    public InteractionEngine engine() { return engine; }
    public Rng rng() { return rng; }
    public Log log() { return log; }
    public CameraActions camera() { return camera; }
    public Interactions interactions() { return interactions; }
    public Walking walking() { return walking; }
    public Inventory inventory() { return inventory; }
    public Bank bank() { return bank; }
    /** Bank deposit boxes: deposit without opening the bank (e.g. Port Sarim docks). */
    public DepositBox depositBox() { return depositBox; }
    public Equipment equipment() { return equipment; }
    public Widgets widgets() { return widgets; }
    /** Levels, boosts, HP, prayer, run energy, world, poison: the local player's stats. */
    public Stats stats() { return stats; }
    /** Recent chatbox messages (server feedback such as "You need a pickaxe..."). */
    public Chat chat() { return chat; }
    /** Any open interface: what is open, every component, queries and clicks. */
    public Interfaces interfaces() { return interfaces; }
    /** NPC/player dialogue, option menus and the "Enter amount" prompt. */
    public Dialogue dialogue() { return dialogue; }
    /** Make-X, anvil, tanner and other product + quantity interfaces. */
    public Production production() { return production; }
    /** Verified NPC service flows (exchanges, shops, tanning...). */
    public NpcService services() { return services; }
    /** Ready-made wait conditions (xp gained, item produced, dialogue advanced...). */
    public Conditions conditions() { return conditions; }
    /** Named tick / wall-clock timers. */
    public Timers timers() { return timers; }
    public WebWalker web() { return walking.web(); }

    public Player player() { return state.localPlayer(); }
    public EntityQuery<Npc> npcs() { return state.npcs(); }
    public EntityQuery<GameObject> objects() { return state.objects(); }
    public EntityQuery<Player> players() { return state.players(); }
    public EntityQuery<GroundItem> groundItems() { return state.groundItems(); }

    /**
     * Consecutive game ticks the local player has been idle (not animating, not moving).
     * {@code idleTicks() >= 2} is a much better "done" check than a single {@code player().idle()},
     * because the animation drops to -1 between combat swings and between chop/mine cycles.
     */
    public int idleTicks() {
        return state.client().idleTicks();
    }

    /**
     * Blocks until the player has been idle for {@code ticks} consecutive game ticks (1 tick =
     * 600 ms), or the timeout passes. Returns true if idle was reached. Typical:
     * {@code ctx.waitUntilIdle(3, Duration.ofSeconds(30))} after starting to chop a tree.
     */
    public boolean waitUntilIdle(int ticks, Duration timeout) {
        return waitUntil(() -> idleTicks() >= ticks).timeout(timeout).poll(Duration.ofMillis(100)).test();
    }

    /** Short status line shown in the sidebar panel (e.g. "Chopping", "Banking"). */
    public void status(String s) {
        status = s == null ? "" : s;
    }

    public String status() {
        return status;
    }

    /** Shortcut for {@link Interactions#interact}. */
    public boolean interact(Entity e, String action) {
        return interactions.interact(e, action);
    }

    /** Conditional wait on the engine clock (see {@link Waits}). */
    public Waits.Builder waitUntil(BooleanSupplier condition) {
        return engine.waitUntil(() -> {
            checkStop();
            return condition.getAsBoolean();
        });
    }

    /**
     * Waits for {@code condition} (honouring pause and stop) and says why it failed:
     * {@code WaitResult.reason()} is e.g. "timed out after 5000 ms waiting for: 1+ xp gained in Mining".
     */
    public WaitResult waitFor(Condition condition, Duration timeout) {
        return Conditions.await(engine, Condition.of(condition.description(), () -> {
            checkStop();
            return condition.getAsBoolean();
        }), timeout);
    }

    /** Sleeps for {@code ms}, honouring pause and stop. */
    public void sleep(long ms) {
        checkStop();
        try {
            engine.clock().sleepNanos(ms * 1_000_000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("script interrupted");
        }
        checkStop();
    }

    /** Sleeps for a duration drawn from a named timing profile. */
    public void sleepProfile(String timingProfile) {
        sleep(Math.round(engine.timing().get(timingProfile).sample(rng) * 1000));
    }

    /**
     * Wall-clock time of the script's last sign of life: a ctx call (sleep, waitUntil poll,
     * checkStop) or any tracked API activity. Used by the runner's watchdog.
     */
    public long heartbeatNanos() {
        return Math.max(heartbeatNanos, actions.lastChangeNanos());
    }

    /** Throws {@link CancellationException} if the runner has been asked to stop. */
    public void checkStop() {
        heartbeatNanos = System.nanoTime();
        ScriptRunner r = runner;
        if (r != null && r.stopRequested()) {
            throw new CancellationException("script stop requested");
        }
    }
}
