package org.bbnors.runelite;

import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

import org.bbnors.api.actions.ActionSnapshot;
import org.bbnors.api.actions.ActionView;
import org.bbnors.api.script.ScriptRunner;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.function.Supplier;

/**
 * Top-right status box:
 * <pre>
 *   bbnors — Woodcutter
 *   Status       Running
 *   Action       Chop down Tree
 *   Target       Tree
 *   Destination  Draynor bank
 *   Error        Bank.withdraw: bank has no Lobster
 * </pre>
 * Reads only immutable snapshots ({@link ActionSnapshot}, {@link BbnorsPanel.Status}); never
 * blocks and never touches the game from here. Movable like any RuneLite overlay (Alt-drag) and
 * does not take mouse clicks away from the game.
 */
final class ExecutionStatusOverlay extends OverlayPanel {

    static final Color GREEN = new Color(100, 220, 100);
    static final Color AMBER = new Color(240, 180, 60);
    static final Color RED = new Color(240, 90, 90);
    static final Color GREY = new Color(170, 170, 170);
    private static final int MAX_CHARS = 42;

    private final BbnorsConfig config;
    private final Supplier<BbnorsPanel.Status> status;
    private final Supplier<ActionSnapshot> actions;

    ExecutionStatusOverlay(BbnorsPlugin plugin, BbnorsConfig config, Supplier<BbnorsPanel.Status> status,
                           Supplier<ActionSnapshot> actions) {
        super(plugin);
        this.config = config;
        this.status = status;
        this.actions = actions;
        setPosition(OverlayPosition.TOP_RIGHT);
        setPriority(PRIORITY_HIGH);
    }

    @Override
    public Dimension render(Graphics2D graphics) {
        if (!config.statusOverlay()) return null;
        BbnorsPanel.Status s = status.get();
        if (s == null && !config.overlayWhenIdle()) return null;
        graphics.setFont(OverlayFonts.font(config.overlayFont()));
        ActionSnapshot a = actions.get();

        panelComponent.getChildren().add(TitleComponent.builder()
                .text("bbnors — " + (s == null ? "idle" : s.scriptName()))
                .color(GREEN).build());
        if (s != null) {
            line("Status", pretty(s.state()), stateColor(s.state()));
            if (s.statusText() != null && !s.statusText().isBlank()) line("Info", s.statusText(), Color.WHITE);
        }
        ActionView cur = a.current();
        if (cur != null) line("Action", cur.label(), Color.WHITE);
        if (a.targetName() != null) line("Target", a.targetName(), Color.CYAN);
        if (a.destination() != null) {
            line("Destination", a.destinationName() != null ? a.destinationName() : a.destination().toString(), Color.WHITE);
        }
        if (s != null && s.failure() != null) line("Error", s.failure(), RED);
        else if (a.lastError() != null) line("Warning", a.lastError(), AMBER);
        return super.render(graphics);
    }

    private void line(String left, String right, Color color) {
        panelComponent.getChildren().add(LineComponent.builder()
                .left(left).leftColor(GREY)
                .right(trim(right)).rightColor(color).build());
    }

    static String trim(String s) {
        if (s == null) return "";
        return s.length() <= MAX_CHARS ? s : s.substring(0, MAX_CHARS - 1) + "…";
    }

    static String pretty(ScriptRunner.State st) {
        String n = st.name().toLowerCase();
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    static Color stateColor(ScriptRunner.State st) {
        return switch (st) {
            case RUNNING -> GREEN;
            case PAUSED -> AMBER;
            case FAILED -> RED;
            default -> GREY;
        };
    }
}
