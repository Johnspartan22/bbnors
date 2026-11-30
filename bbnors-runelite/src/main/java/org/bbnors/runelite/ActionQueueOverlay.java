package org.bbnors.runelite;

import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

import org.bbnors.api.actions.ActionSnapshot;
import org.bbnors.api.actions.ActionState;
import org.bbnors.api.actions.ActionView;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.List;
import java.util.function.Supplier;

/**
 * Second top-right box, under the status overlay:
 * <pre>
 *   NOW
 *   ▶ step: bank
 *   ▶ Open nearest bank
 *   ▶ Walk to Draynor bank          ← innermost = what is happening right now
 *   UPCOMING ACTIONS
 *   1. Walk via 3105,3251
 *   2. Arrive at 3092,3244
 *   3. Open bank
 *   RECENT
 *   ✓ Deposit all except Bronze axe
 *   ✗ Withdraw 10 Lobster — bank has no Lobster
 * </pre>
 * Every line comes from the {@link org.bbnors.api.actions.ActionTracker}: "upcoming" entries
 * exist only because a manager actually planned them (web route legs, bank-trip steps, steps a
 * script enqueued), and they disappear or turn into results as the framework executes them.
 */
final class ActionQueueOverlay extends OverlayPanel {

    static final Color ACTIVE = new Color(255, 230, 90);
    static final Color PENDING = new Color(200, 200, 200);
    static final Color DONE = new Color(100, 220, 100);
    static final Color FAILED = new Color(240, 90, 90);
    static final Color CANCELLED = new Color(240, 160, 60);
    static final Color HEADER = new Color(140, 190, 255);

    private final BbnorsConfig config;
    private final Supplier<BbnorsPanel.Status> status;
    private final Supplier<ActionSnapshot> actions;

    ActionQueueOverlay(BbnorsPlugin plugin, BbnorsConfig config, Supplier<BbnorsPanel.Status> status,
                       Supplier<ActionSnapshot> actions) {
        super(plugin);
        this.config = config;
        this.status = status;
        this.actions = actions;
        setPosition(OverlayPosition.TOP_RIGHT);
        setPriority(PRIORITY_MED); // below the status overlay (higher priority is placed first)
    }

    @Override
    public Dimension render(Graphics2D graphics) {
        if (!config.queueOverlay()) return null;
        ActionSnapshot a = actions.get();
        if (status.get() == null && a.active().isEmpty() && a.queued().isEmpty()) return null;
        graphics.setFont(OverlayFonts.font(config.overlayFont()));
        int budget = Math.max(3, config.queueMaxEntries());

        List<ActionView> active = a.active();
        if (!active.isEmpty()) {
            header("NOW");
            // Show the innermost few: the outer ones are context, the last one is the current action.
            int from = Math.max(0, active.size() - Math.min(3, budget));
            for (int i = from; i < active.size() && budget > 0; i++, budget--) {
                ActionView v = active.get(i);
                line("▶ " + v.label(), v.durationMs() >= 1000 ? (v.durationMs() / 1000) + "s" : "",
                        i == active.size() - 1 ? ACTIVE : PENDING);
            }
        }
        if (!a.queued().isEmpty() && budget > 0) {
            header("UPCOMING ACTIONS");
            int n = 1;
            for (ActionView v : a.queued()) {
                if (budget-- <= 0) {
                    line("… " + (a.queued().size() - n + 1) + " more", "", PENDING);
                    break;
                }
                line(n++ + ". " + v.label(), "", PENDING);
            }
        }
        if (config.queueShowRecent() && budget > 0 && !a.recent().isEmpty()) {
            header("RECENT");
            int shown = 0;
            for (ActionView v : a.recent()) {
                if (shown >= Math.min(3, budget) ) break;
                if ("step".equals(v.category()) && v.state() == ActionState.COMPLETED) continue; // loop steps are noise
                line(symbol(v.state()) + " " + v.label(), v.error() != null ? v.error() : "", color(v.state()));
                shown++;
            }
        }
        return super.render(graphics);
    }

    private void header(String text) {
        panelComponent.getChildren().add(TitleComponent.builder().text(text).color(HEADER).build());
    }

    private void line(String left, String right, Color color) {
        panelComponent.getChildren().add(LineComponent.builder()
                .left(ExecutionStatusOverlay.trim(left)).leftColor(color)
                .right(ExecutionStatusOverlay.trim(right)).rightColor(color).build());
    }

    static String symbol(ActionState s) {
        return switch (s) {
            case COMPLETED -> "✓";
            case FAILED -> "✗";
            case CANCELLED -> "–";
            case EXECUTING, REQUESTED -> "▶";
            case QUEUED -> "·";
        };
    }

    static Color color(ActionState s) {
        return switch (s) {
            case COMPLETED -> DONE;
            case FAILED -> FAILED;
            case CANCELLED -> CANCELLED;
            case EXECUTING, REQUESTED -> ACTIVE;
            case QUEUED -> PENDING;
        };
    }
}
