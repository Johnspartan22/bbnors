package org.bbnors.api.game;

import org.bbnors.api.actions.ActionTracker;
import org.bbnors.api.model.Entity;
import org.bbnors.api.model.MenuEntry;
import org.bbnors.api.model.MenuModel;
import org.bbnors.core.geom.Rect;
import org.bbnors.core.log.Log;
import org.bbnors.core.random.Rng;
import org.bbnors.engine.InteractionEngine;
import org.bbnors.engine.input.MouseButton;
import org.bbnors.engine.timing.TimingProfiles;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Menu-aware clicking: the single place that knows how to perform "action X on target Y".
 *
 * <p>Algorithm for {@link #click(Supplier, String, String)}:
 * <ol>
 *   <li>Move into the (live) target area with the configured movement profile.</li>
 *   <li>Give the client a moment to update its hover text, then: if the left-click (hover) entry
 *       is the wanted action, left-click.</li>
 *   <li>Otherwise right-click, wait for the menu, move to the wanted row and left-click it. If the
 *       row is missing, choose "Cancel" so the menu is not left open.</li>
 * </ol>
 *
 * <p><b>2026-11-29 changes:</b>
 * <ul>
 *   <li>Entities are re-resolved every frame through {@link org.bbnors.api.model.GameClient#refresh}
 *       so the mouse follows the <i>current</i> screen position (snapshot wrappers never change).
 *       Before this, bounds were frozen at the tick the entity was queried, and after a camera
 *       turn {@code onScreen()} was still the old value, so off-screen targets always failed.</li>
 *   <li>The hover check waits up to ~150 ms for the client to update the hover entry; reading it
 *       the instant the mouse arrives often returned the entry for the previous cursor spot,
 *       forcing needless right-clicks.</li>
 *   <li>{@link #interact} retries once if the first attempt did not find the action (e.g. the
 *       cursor landed on a gap in a tree's model).</li>
 * </ul>
 */
public final class Interactions {

    private static final Log LOG = Log.get(Interactions.class);

    private final GameState state;
    private final InteractionEngine engine;
    private final CameraActions camera;
    private final Rng rng;
    private final ActionTracker actions;
    private volatile String profile;

    /** @param rng random stream for script-side delays (menu reading); not shared with other threads */
    public Interactions(GameState state, InteractionEngine engine, CameraActions camera, Rng rng) {
        this(state, engine, camera, rng, new ActionTracker());
    }

    public Interactions(GameState state, InteractionEngine engine, CameraActions camera, Rng rng, ActionTracker actions) {
        this.state = state;
        this.engine = engine;
        this.camera = camera;
        this.rng = rng;
        this.actions = actions;
        this.profile = engine.mouse().defaultProfile();
    }

    /** The tracker every manager reports to. */
    public ActionTracker actions() {
        return actions;
    }

    /** Movement profile used for interactions (e.g. "precise" for small targets). */
    public void setProfile(String name) {
        engine.profiles().get(name);
        profile = name;
    }

    public String profile() {
        return profile;
    }

    /**
     * Performs {@code action} on an entity. If it is off screen, the camera is turned towards it
     * first. Returns false if the entity is gone, does not offer the action, cannot be brought on
     * screen, or the menu did not contain the action (after one retry).
     */
    public boolean interact(Entity e, String action) {
        String label = action + " " + (e == null ? "<null>" : e.name());
        // Not "verified": a delivered click does not prove the game did it. Callers verify (e.g. wait for !npc.valid()).
        return actions.run("interact", "Interactions.interact", label, e, false, () -> doInteract(e, action, () -> { }), e, action);
    }

    /** As {@link #interact(Entity, String)}, running {@code beforePress} right before the press (Phase 4.1). */
    boolean interact(Entity e, String action, Runnable beforePress) {
        String label = action + " " + (e == null ? "<null>" : e.name());
        return actions.run("interact", "Interactions.interact", label, e, false, () -> doInteract(e, action, beforePress), e, action);
    }

    private boolean doInteract(Entity e, String action, Runnable beforePress) {
        if (e == null) {
            actions.reason("target is null (nothing found?)");
            return false;
        }
        Entity cur = state.client().refresh(e);
        if (!cur.valid()) {
            actions.reason("target no longer exists");
            return false;
        }
        if (!cur.hasAction(action)) {
            actions.reason("'" + cur.name() + "' has no action '" + action + "' (has " + cur.actions() + ")");
            return false;
        }
        if (!cur.onScreen()) {
            camera.turnTo(cur.tile());
            // The snapshot is rebuilt every tick: wait for one that shows it on screen.
            boolean visible = engine.waitUntil(() -> state.client().refresh(e).onScreen())
                    .timeout(Duration.ofMillis(1500)).poll(Duration.ofMillis(60)).test();
            if (!visible) {
                LOG.debug(() -> e.name() + " still off screen after camera turn");
                actions.reason("still off screen after turning the camera");
                return false;
            }
        }
        String target = cur.name();
        for (int attempt = 0; attempt < 2; attempt++) {
            AtomicReference<Rect> last = new AtomicReference<>(state.client().refresh(e).screenBounds());
            Supplier<Rect> live = () -> {
                Entity now = state.client().refresh(e);
                Rect r = now.valid() ? now.screenBounds() : null;
                if (r != null) {
                    last.set(r);
                }
                return last.get();
            };
            if (last.get() == null) {
                actions.reason("no clickable area on screen");
                return false;
            }
            if (click(live, action, target, beforePress)) {
                return true;
            }
            if (!state.client().refresh(e).valid()) {
                actions.reason("target disappeared while clicking");
                return false;
            }
            sleepProfile(TimingProfiles.ACTION_REACTION);
        }
        return false;
    }

    /** Menu-aware click on an arbitrary screen area (inventory slot, widget, ...). */
    public boolean click(Supplier<Rect> area, String action, String target) {
        return click(area, action, target, () -> { });
    }

    /**
     * As {@link #click(Supplier, String, String)}, running {@code beforePress} as late as the
     * click allows: right before the left press, or right before the short move to the chosen
     * menu row. A reaction baseline taken there misses nothing the click caused (Phase 4.1).
     */
    boolean click(Supplier<Rect> area, String action, String target, Runnable beforePress) {
        engine.mouse().moveTo(area, profile).await();
        MenuModel menu = state.client().menu();
        // The client recomputes hover entries once per frame: give it a couple of frames.
        boolean hoverOk = engine.waitUntil(() -> {
                    Optional<MenuEntry> h = menu.hovered();
                    return h.isPresent() && h.get().matches(action, target);
                })
                .timeout(Duration.ofMillis(150)).poll(Duration.ofMillis(25)).test();
        if (hoverOk) {
            beforePress.run();
            engine.mouse().click(MouseButton.LEFT).await();
            actions.result("left-click (hover was '" + action + "')");
            return true;
        }
        engine.mouse().click(MouseButton.RIGHT).await();
        boolean open = engine.waitUntil(menu::isOpen).timeout(Duration.ofMillis(1200)).poll(Duration.ofMillis(20)).test();
        if (!open) {
            actions.reason("right-click menu did not open");
            return false;
        }
        sleepProfile(TimingProfiles.MOUSE_MENU_READ); // a menu has to be read before choosing
        Optional<MenuEntry> entry = menu.entries().stream().filter(m -> m.matches(action, target)).findFirst();
        if (entry.isEmpty()) {
            List<MenuEntry> seen = menu.entries();
            LOG.debug(() -> "'" + action + " " + target + "' not in menu " + seen);
            actions.reason("'" + action + " " + (target == null ? "" : target) + "' not in menu " + seen);
            closeMenu(menu);
            return false;
        }
        Rect row = entry.get().bounds();
        // Menu rows are short and wide: aim inside the text area, away from the row edges.
        Rect aim = new Rect(row.x() + 4, row.y() + 3, Math.max(1, row.width() * 0.6), Math.max(1, row.height() - 6));
        beforePress.run();   // the row move is short; the same-tick rule covers what lands during it
        engine.mouse().moveAndClick(() -> aim, MouseButton.LEFT, profile).await();
        actions.result("menu row '" + entry.get().action() + " " + entry.get().target() + "'");
        return true;
    }

    /** Left-clicks an area only if the hover entry matches; never right-clicks. */
    public boolean clickIfHover(Supplier<Rect> area, String action, String target) {
        engine.mouse().moveTo(area, profile).await();
        MenuModel menu = state.client().menu();
        boolean hoverOk = engine.waitUntil(() -> menu.hovered().map(h -> h.matches(action, target)).orElse(false))
                .timeout(Duration.ofMillis(200)).poll(Duration.ofMillis(25)).test();
        if (hoverOk) {
            engine.mouse().click(MouseButton.LEFT).await();
        }
        return hoverOk;
    }

    /** Plain left click in an area (no menu check), e.g. a button or a minimap spot. */
    public void leftClick(Supplier<Rect> area) {
        engine.mouse().moveAndClick(area, MouseButton.LEFT, profile).await();
    }

    /** Closes an open context menu with "Cancel" (or by moving away if Cancel is missing). */
    public void closeMenu(MenuModel menu) {
        Optional<MenuEntry> cancel = menu.entries().stream().filter(m -> m.action().equalsIgnoreCase("Cancel")).findFirst();
        if (cancel.isPresent()) {
            engine.mouse().moveAndClick(() -> cancel.get().bounds().inset(2), MouseButton.LEFT, profile).await();
        }
    }

    private void sleepProfile(String name) {
        try {
            engine.clock().sleepNanos(engine.timing().get(name).sampleNanos(rng));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.util.concurrent.CancellationException("interrupted");
        }
    }
}
