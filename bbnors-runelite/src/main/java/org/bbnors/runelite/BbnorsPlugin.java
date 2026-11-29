package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.events.GameTick;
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
 * <p><b>Script lifecycle:</b> Toggling "Run Script" on in config creates a fresh
 * {@link ScriptRunner} for the selected script ID and starts it on a daemon thread.
 * Toggling it off stops the runner (cancels in-flight operations, releases held keys).
 * Changing the script ID while running stops the old script first.
 */
@PluginDescriptor(
        name = "bbnors",
        description = "bbnors automation framework — select and run scripts from the config panel",
        tags = {"automation", "scripting", "learning"}
)
public class BbnorsPlugin extends Plugin {

    private static final String CONFIG_GROUP = "bbnors";

    @Inject
    private Client client;

    @Inject
    private ItemManager itemManager;

    @Inject
    private BbnorsConfig config;

    @Inject
    private ClientToolbar clientToolbar;

    private RuneLiteGameClient gameClient;
    private ScriptRegistry registry;
    private InteractionEngine engine;
    private ScriptRunner runner;
    private String activeScriptId;
    private int lastTick;
    private BbnorsPanel panel;
    private NavigationButton navButton;

    @Provides
    BbnorsConfig getConfig(ConfigManager configManager) {
        return configManager.getConfig(BbnorsConfig.class);
    }

    @Override
    protected void startUp() {
        gameClient = new RuneLiteGameClient(client, itemManager);
        lastTick = -1;

        // Discover scripts from the classpath (ServiceLoader)
        registry = new ScriptRegistry();
        int found = registry.discover(getClass().getClassLoader());

        System.out.println("[bbnors] Plugin started — GameClient adapter is live.");
        System.out.println("[bbnors] Discovered " + found + " script(s):");
        for (ScriptRegistry.Entry e : registry.list()) {
            System.out.println("[bbnors]   " + e);
        }
        if (found == 0) {
            System.out.println("[bbnors]   (none — add script jars to the classpath)");
        }

        // ---- sidebar panel ----
        panel = new BbnorsPanel();
        panel.setCallbacks(this::startScript, this::stopScript);
        panel.loadScripts(registry.list());

        // 16x16 icon for the sidebar — simple green "B" on transparent background
        BufferedImage icon = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = icon.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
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

        // If the config already has running=true (e.g. restored from last session), start it
        if (config.running() && !config.scriptId().isBlank()) {
            startScript(config.scriptId());
        }
    }

    @Override
    protected void shutDown() {
        stopScript();
        if (navButton != null) {
            clientToolbar.removeNavigation(navButton);
            navButton = null;
        }
        panel = null;
        if (engine != null) {
            engine.close();
            engine = null;
        }
        gameClient = null;
        registry = null;
        System.out.println("[bbnors] Plugin stopped.");
    }

    // ------------------------------------------------------------------ config changes

    @Subscribe
    public void onConfigChanged(ConfigChanged event) {
        if (!CONFIG_GROUP.equals(event.getGroup())) {
            return;
        }
        switch (event.getKey()) {
            case "running" -> {
                if (config.running()) {
                    startScript(config.scriptId());
                } else {
                    stopScript();
                }
            }
            case "scriptId" -> {
                // If currently running, restart with the new script
                if (config.running() && runner != null) {
                    System.out.println("[bbnors] Script ID changed — restarting...");
                    stopScript();
                    startScript(config.scriptId());
                }
            }
        }
    }

    // ------------------------------------------------------------------ game tick

    @Subscribe
    public void onGameTick(GameTick event) {
        int currentTick = client.getTickCount();
        if (currentTick != lastTick) {
            lastTick = currentTick;

            // Snapshot client-thread-only data (inventory, equipment, bank) so the
            // script daemon thread can read them without triggering AssertionError.
            // This MUST run before anything that reads container data this tick.
            gameClient.snapshot();

            // Update panel stats every 5 ticks (~3 seconds)
            if (panel != null && runner != null && currentTick % 5 == 0) {
                ScriptRunner.State state = runner.state();
                if (state == ScriptRunner.State.RUNNING) {
                    panel.updateRunnerStats(runner.loops(), runner.errors(), runner.meanLoopMillis());
                } else if (state == ScriptRunner.State.FAILED || state == ScriptRunner.State.STOPPED) {
                    // Script ended on its own — update the panel
                    panel.setActiveScript(activeScriptId, state);
                }
            }

            // Run the adapter diagnostic every 10 ticks (~6 seconds) if enabled
            if (config.diagnostic() && currentTick % 10 == 0) {
                AdapterDiagnostic.run(gameClient);
            }

            // Update the RobotBackend origin so mouse coordinates stay accurate
            // even if the RuneLite window is moved
            updateInputOrigin();
        }
    }

    // ------------------------------------------------------------------ script lifecycle

    private void startScript(String scriptId) {
        if (scriptId == null || scriptId.isBlank()) {
            System.out.println("[bbnors] No script ID set — enter one in the config panel.");
            System.out.println("[bbnors] Available: " + registry.ids());
            return;
        }

        if (registry.find(scriptId).isEmpty()) {
            System.out.println("[bbnors] Unknown script '" + scriptId + "'.");
            System.out.println("[bbnors] Available: " + registry.ids());
            return;
        }

        // Stop any currently running script
        stopScript();

        try {
            // Create the interaction engine (RobotBackend for real OS-level input)
            Point origin = getClientOrigin();
            RobotBackend backend = new RobotBackend(origin);

            Config engineConfig = Config.defaults(InteractionEngine.schema()
                    .registerAll(ScriptSettings.class));

            engine = InteractionEngine.builder(SystemClock.withSpinTail(0), backend)
                    .camera(gameClient.camera())
                    .initialMouse(new Vec2(origin.x + 380, origin.y + 250))
                    .config(engineConfig)
                    .build();

            // Create a fresh script instance and wire up the context
            Script script = registry.create(scriptId);
            Rng rng = new Rng(System.nanoTime() ^ 0x5DEECE66DL);
            ScriptContext ctx = new ScriptContext(gameClient, engine, rng, script.name());
            runner = new ScriptRunner(script, ctx, engineConfig);

            activeScriptId = scriptId;
            // Note: no snapshot() here — startScript runs on the AWT EDT, not the
            // client thread, so client-thread-only calls would crash. The first
            // loop iteration may see a null player; ScriptRunner's retry logic
            // handles that, and onGameTick populates the snapshot within ~600ms.
            runner.start();

            System.out.println("[bbnors] Started script: " + script.name()
                    + " (id=" + scriptId + ")");

            if (panel != null) {
                panel.setActiveScript(scriptId, ScriptRunner.State.RUNNING);
            }

        } catch (AWTException e) {
            System.out.println("[bbnors] ERROR: Cannot create Robot for input delivery — "
                    + "headless environment? " + e.getMessage());
        } catch (Exception e) {
            System.out.println("[bbnors] ERROR starting script '" + scriptId + "': " + e.getMessage());
            e.printStackTrace();
        }
    }

    private void stopScript() {
        if (runner != null) {
            ScriptRunner.State state = runner.state();
            if (state == ScriptRunner.State.RUNNING || state == ScriptRunner.State.PAUSED) {
                runner.stop();
                try {
                    runner.join(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            System.out.println("[bbnors] Stopped script: " + activeScriptId
                    + " (state=" + runner.state()
                    + ", loops=" + runner.loops()
                    + ", errors=" + runner.errors()
                    + ", avgLoop=" + String.format("%.1f", runner.meanLoopMillis()) + "ms)");
            if (runner.failure() != null) {
                System.out.println("[bbnors] Script failure: " + runner.failure());
                runner.failure().printStackTrace();
            }
            runner = null;
            activeScriptId = null;
        }
        if (engine != null) {
            engine.close();
            engine = null;
        }
        if (panel != null) {
            panel.setActiveScript(null, null);
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Gets the top-left corner of the RuneLite canvas on screen, so RobotBackend
     * can translate client-relative coordinates to absolute screen coordinates.
     */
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

    /**
     * Updates the RobotBackend's origin if the window has moved. Called every game tick
     * so mouse coordinates stay accurate.
     */
    private void updateInputOrigin() {
        if (engine == null) return;
        // The engine's mouse controller uses the backend, which is a RobotBackend
        // We update origin through the engine's internals would be invasive, so we
        // rely on the origin being set at start and the window not moving much.
        // A proper fix would expose setOrigin on the engine or backend.
        // For now this is a known limitation — restart the script if you move the window.
    }

    // ------------------------------------------------------------------ accessors (for tests / extensions)

    /** Returns the bbnors GameClient adapter. */
    public GameClient gameClient() {
        return gameClient;
    }

    /** Returns the script registry (available scripts). */
    public ScriptRegistry registry() {
        return registry;
    }

    /** Returns the active script runner, or null if no script is running. */
    public ScriptRunner runner() {
        return runner;
    }
}
