package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameTick;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import org.bbnors.api.model.GameClient;
import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptContext;
import org.bbnors.api.script.ScriptRegistry;
import org.bbnors.api.script.ScriptRunner;
import org.bbnors.api.script.ScriptSettings;
import org.bbnors.core.config.Config;
import org.bbnors.core.geom.Vec2;
import org.bbnors.core.random.Rng;
import org.bbnors.core.time.SystemClock;
import org.bbnors.engine.InteractionEngine;
import org.bbnors.engine.input.RobotBackend;

import com.google.inject.Provides;

import javax.inject.Inject;
import java.awt.AWTException;
import java.awt.Canvas;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * RuneLite plugin entry point for bbnors.
 *
 * <p><b>How it works:</b> On startup the plugin discovers every {@link Script} on the classpath
 * via {@link ScriptRegistry} (ServiceLoader) and logs the available script IDs. Open the bbnors
 * config panel in RuneLite to pick a script and toggle it on/off.
 *
 * <h3>Architecture — how bbnors layers connect here:</h3>
 * <pre>
 *   RuneLite Client (game state)
 *       ↓ read via
 *   RuneLiteGameClient (adapter, implements GameClient)
 *       ↓ used by
 *   ScriptContext → Script.loop()
 *       ↓ commands
 *   InteractionEngine: MouseController, KeyboardController
 *       ↓ delivers input via
 *   RobotBackend (java.awt.Robot sends OS-level mouse/keyboard events)
 *       ↓ received by
 *   RuneLite Client window
 * </pre>
 *
 * <p><b>Sidebar (2026-11-29):</b> the "B" panel lists every enabled script from the registry with
 * its manifest (author, version, requirements...). Select one and press Start (or double-click);
 * Pause/Resume and Stop control the running script. Start/stop run on a background control
 * thread so the UI never freezes while a script shuts down.
 *
 * <p><b>Script lifecycle:</b> Toggling "Run Script" on in config creates a fresh
 * {@link ScriptRunner} for the selected script ID and starts it on a daemon thread.
 * Toggling it off stops the runner (cancels in-flight operations, releases held keys).
 * Changing the script ID while running stops the old script first.
 */
@PluginDescriptor(
        name = "bbnors",
        description = "bbnors automation framework by notkashez — select and run scripts from the sidebar",
        tags = {"automation", "scripting", "learning"}
)
public class BbnorsPlugin extends Plugin {

    private static final String CONFIG_GROUP = "bbnors";

    @Inject
    private Client client;

    @Inject
    private ClientThread clientThread;

    @Inject
    private ItemManager itemManager;

    @Inject
    private BbnorsConfig config;

    @Inject
    private ClientToolbar clientToolbar;

    private RuneLiteGameClient gameClient;
    private ScriptRegistry registry;
    private InteractionEngine engine;
    private RobotBackend backend;
    private volatile ScriptRunner runner;
    private volatile Script activeScript;
    private volatile ScriptContext activeCtx;
    private volatile String activeScriptId;
    private volatile long startedAtMillis;
    private long pausedMillis;
    private long pauseStartedMillis;
    private int lastTick;
    private BbnorsPanel panel;
    private NavigationButton navButton;
    private ExecutorService control;

    @Provides
    BbnorsConfig getConfig(ConfigManager configManager) {
        return configManager.getConfig(BbnorsConfig.class);
    }

    @Override
    protected void startUp() {
        gameClient = new RuneLiteGameClient(client, itemManager, clientThread);
        lastTick = -1;
        control = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "bbnors-control");
            t.setDaemon(true);
            return t;
        });

        registry = new ScriptRegistry();
        int found = registry.discover(getClass().getClassLoader());
        System.out.println("[bbnors] Plugin started (bbnors by notkashez). Discovered " + found + " script(s):");
        for (ScriptRegistry.Entry e : registry.list()) {
            System.out.println("[bbnors]   " + e + (e.enabled() ? "" : "  [hidden: enabled=false]"));
        }

        panel = new BbnorsPanel();
        panel.setCallbacks(new BbnorsPanel.Callbacks() {
            @Override public void start(String id) { control.execute(() -> startScript(id)); }
            @Override public void stop() { control.execute(BbnorsPlugin.this::stopScript); }
            @Override public void pause() { control.execute(BbnorsPlugin.this::pauseScript); }
            @Override public void resume() { control.execute(BbnorsPlugin.this::resumeScript); }
        });
        panel.loadScripts(registry.visible());
        panel.setStatus(null);

        BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = icon.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new java.awt.Color(100, 200, 100));
        g.setFont(new java.awt.Font("SansSerif", java.awt.Font.BOLD, 14));
        g.drawString("B", 2, 13);
        g.dispose();

        navButton = NavigationButton.builder()
                .tooltip("bbnors Scripts")
                .icon(icon)
                .priority(10)
                .panel(panel)
                .build();
        clientToolbar.addNavigation(navButton);

        if (config.running() && !config.scriptId().isBlank()) {
            control.execute(() -> startScript(config.scriptId()));
        }
    }

    @Override
    protected void shutDown() {
        stopScript();
        if (control != null) {
            control.shutdownNow();
            control = null;
        }
        if (navButton != null) {
            clientToolbar.removeNavigation(navButton);
            navButton = null;
        }
        panel = null;
        gameClient = null;
        registry = null;
        System.out.println("[bbnors] Plugin stopped.");
    }

    // ------------------------------------------------------------------ config changes

    @Subscribe
    public void onConfigChanged(ConfigChanged event) {
        if (!CONFIG_GROUP.equals(event.getGroup()) || control == null) {
            return;
        }
        switch (event.getKey()) {
            case "running" -> control.execute(() -> {
                if (config.running()) startScript(config.scriptId());
                else stopScript();
            });
            case "scriptId" -> control.execute(() -> {
                if (config.running() && runner != null) startScript(config.scriptId());
            });
            default -> { }
        }
    }

    // ------------------------------------------------------------------ client ticks

    /** Every client frame (~20 ms): keep the cached camera angles fresh. */
    @Subscribe
    public void onClientTick(ClientTick event) {
        if (gameClient != null) {
            gameClient.onClientTick();
        }
    }

    @Subscribe
    public void onGameTick(GameTick event) {
        int currentTick = client.getTickCount();
        if (currentTick == lastTick || gameClient == null) {
            return;
        }
        lastTick = currentTick;

        // World snapshot for the script thread. MUST run before anything reads this tick's data.
        gameClient.snapshot();

        if (panel != null) {
            panel.setStatus(currentStatus());
        }
        if (config.diagnostic() && currentTick % 10 == 0) {
            AdapterDiagnostic.run(gameClient);
        }
        updateInputOrigin();
    }

    // ------------------------------------------------------------------ script lifecycle (control thread)

    private synchronized void startScript(String scriptId) {
        if (scriptId == null || scriptId.isBlank()) {
            System.out.println("[bbnors] No script selected. Available: " + registry.ids());
            return;
        }
        if (registry.find(scriptId).isEmpty()) {
            System.out.println("[bbnors] Unknown script '" + scriptId + "'. Available: " + registry.ids());
            return;
        }
        stopScript();
        try {
            Point origin = getClientOrigin();
            backend = new RobotBackend(origin);
            Config engineConfig = Config.defaults(InteractionEngine.schema().registerAll(ScriptSettings.class));
            engine = InteractionEngine.builder(SystemClock.withSpinTail(0), backend)
                    .camera(gameClient.camera())
                    .initialMouse(currentMouse(origin))
                    .config(engineConfig)
                    .build();

            Script script = registry.create(scriptId);
            Rng rng = new Rng(System.nanoTime() ^ 0x5DEECE66DL);
            ScriptContext ctx = new ScriptContext(gameClient, engine, rng, script.name());
            ScriptRunner r = new ScriptRunner(script, ctx, engineConfig);

            activeScript = script;
            activeCtx = ctx;
            activeScriptId = scriptId;
            startedAtMillis = System.currentTimeMillis();
            pausedMillis = 0;
            pauseStartedMillis = 0;
            runner = r;
            // No snapshot() here: this is not the client thread. The first loop may see a null
            // player; ScriptRunner retries, and onGameTick fills the snapshot within ~600 ms.
            r.start();
            System.out.println("[bbnors] Started script: " + script.name() + " (id=" + scriptId + ")");
        } catch (AWTException e) {
            System.out.println("[bbnors] ERROR: Cannot create Robot for input delivery — headless? " + e.getMessage());
        } catch (Exception e) {
            System.out.println("[bbnors] ERROR starting script '" + scriptId + "': " + e.getMessage());
            e.printStackTrace();
        }
        if (panel != null) panel.setStatus(currentStatus());
    }

    private synchronized void stopScript() {
        ScriptRunner r = runner;
        if (r != null) {
            ScriptRunner.State state = r.state();
            if (state == ScriptRunner.State.RUNNING || state == ScriptRunner.State.PAUSED) {
                r.stop();
                try {
                    r.join(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            System.out.println("[bbnors] Stopped script: " + activeScriptId
                    + " (state=" + r.state() + ", loops=" + r.loops() + ", errors=" + r.errors()
                    + ", avgLoop=" + String.format("%.1f", r.meanLoopMillis()) + "ms)");
            if (r.failure() != null) {
                System.out.println("[bbnors] Script failure: " + r.failure());
                r.failure().printStackTrace();
            }
        }
        runner = null;
        activeScript = null;
        activeCtx = null;
        activeScriptId = null;
        if (engine != null) {
            engine.close();
            engine = null;
        }
        backend = null;
        if (panel != null) panel.setStatus(null);
    }

    private synchronized void pauseScript() {
        ScriptRunner r = runner;
        if (r != null && r.state() == ScriptRunner.State.RUNNING) {
            r.pause();
            pauseStartedMillis = System.currentTimeMillis();
        }
        if (panel != null) panel.setStatus(currentStatus());
    }

    private synchronized void resumeScript() {
        ScriptRunner r = runner;
        if (r != null) {
            r.resume();
            if (pauseStartedMillis > 0) {
                pausedMillis += System.currentTimeMillis() - pauseStartedMillis;
                pauseStartedMillis = 0;
            }
        }
        if (panel != null) panel.setStatus(currentStatus());
    }

    private BbnorsPanel.Status currentStatus() {
        ScriptRunner r = runner;
        Script s = activeScript;
        ScriptContext ctx = activeCtx;
        if (r == null || s == null) return null;
        ScriptRunner.State st = r.state();
        if (st == ScriptRunner.State.RUNNING && pauseStartedMillis > 0) st = ScriptRunner.State.PAUSED;
        long now = System.currentTimeMillis();
        long paused = pausedMillis + (pauseStartedMillis > 0 ? now - pauseStartedMillis : 0);
        String text = ctx != null && !ctx.status().isBlank() ? ctx.status() : s.status();
        String name = registry != null && activeScriptId != null
                ? registry.find(activeScriptId).map(ScriptRegistry.Entry::name).orElse(s.name()) : s.name();
        return new BbnorsPanel.Status(activeScriptId, name, st, now - startedAtMillis - paused,
                r.loops(), r.errors(), r.meanLoopMillis(), text);
    }

    // ------------------------------------------------------------------ helpers

    /** Top-left of the game canvas on screen, so RobotBackend can turn canvas coords into screen coords. */
    private Point getClientOrigin() {
        try {
            Canvas canvas = client.getCanvas();
            if (canvas != null && canvas.isShowing()) {
                return canvas.getLocationOnScreen();
            }
        } catch (Exception ignored) {
            // Canvas might not be displayable yet
        }
        return new Point(0, 0);
    }

    /** Where the real cursor is, in canvas coordinates (so the first movement starts from there). */
    private static Vec2 currentMouse(Point origin) {
        try {
            java.awt.PointerInfo pi = java.awt.MouseInfo.getPointerInfo();
            if (pi != null) {
                Point p = pi.getLocation();
                return new Vec2(p.x - origin.x, p.y - origin.y);
            }
        } catch (Exception ignored) {
        }
        return new Vec2(380, 250);
    }

    /** Fixes the "window moved after start" offset: re-reads the canvas position every tick. */
    private void updateInputOrigin() {
        RobotBackend b = backend;
        if (b != null) {
            b.setOrigin(getClientOrigin());
        }
    }

    // ------------------------------------------------------------------ accessors (for tests / extensions)

    public GameClient gameClient() {
        return gameClient;
    }

    public ScriptRegistry registry() {
        return registry;
    }

    public ScriptRunner runner() {
        return runner;
    }
}
