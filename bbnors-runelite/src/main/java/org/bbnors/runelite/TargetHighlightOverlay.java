package org.bbnors.runelite;

import net.runelite.api.NPC;
import net.runelite.api.TileObject;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.outline.ModelOutlineRenderer;

import org.bbnors.api.actions.ActionSnapshot;
import org.bbnors.api.model.Entity;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.util.function.Supplier;

/**
 * Outlines the entity the framework is acting on right now, using RuneLite's
 * {@link ModelOutlineRenderer} (the renderer behind RuneLite's own NPC/object highlight plugins),
 * so the outline follows the real model as it animates and moves.
 *
 * <p><b>Source of truth:</b> {@link ActionSnapshot#target()} — the entity passed to the action
 * being executed (an {@code interact}, a bank booth being opened, a door being opened, or a target
 * a script registered with {@code ctx.actions().target(e)} for its current step). Nothing is
 * guessed. When the action ends the tracker drops the target and the outline disappears.
 *
 * <p><b>Staleness:</b> the snapshot holds a bbnors wrapper; we resolve it to the raw RuneLite
 * object and draw only if that object is still in the latest scene snapshot
 * ({@link RuneLiteGameClient#latest}). A despawned NPC or a chopped tree (replaced by a stump) is
 * therefore never outlined. This overlay renders on the client thread, where reading the raw
 * object (convex hull, model) is allowed.
 */
final class TargetHighlightOverlay extends Overlay {

    private final BbnorsConfig config;
    private final ModelOutlineRenderer outliner;
    private final Supplier<ActionSnapshot> actions;
    private final Supplier<RuneLiteGameClient> gameClient;

    TargetHighlightOverlay(BbnorsPlugin plugin, BbnorsConfig config, ModelOutlineRenderer outliner,
                           Supplier<ActionSnapshot> actions, Supplier<RuneLiteGameClient> gameClient) {
        super(plugin);
        this.config = config;
        this.outliner = outliner;
        this.actions = actions;
        this.gameClient = gameClient;
        setPosition(OverlayPosition.DYNAMIC);
        setLayer(OverlayLayer.ABOVE_SCENE);
        setPriority(PRIORITY_HIGH);
    }

    @Override
    public Dimension render(Graphics2D graphics) {
        if (!config.highlightTargets()) return null;
        Entity target = actions.get().target();
        RuneLiteGameClient gc = gameClient.get();
        if (!(target instanceof RuneLiteEntity re) || gc == null) return null;
        Object raw = re.raw();
        Entity latest = gc.latest(raw); // null once it left the scene / was replaced
        HighlightRules.Settings s = new HighlightRules.Settings(config.highlightTargets(), config.highlightNpcs(),
                config.highlightMonsters(), config.highlightObjects(), config.highlightOutline(), config.highlightFill());

        if (raw instanceof NPC npc) {
            boolean alive = latest instanceof RuneLiteNpc n && !n.deadNow();
            HighlightRules.Kind kind = HighlightRules.npcKind(latest != null ? latest.actions() : target.actions());
            HighlightRules.Plan plan = HighlightRules.decide(kind, alive, s);
            if (plan == null) return null;
            Color c = kind == HighlightRules.Kind.MONSTER ? config.monsterColor() : config.highlightColor();
            if (plan.fill()) fill(graphics, npc.getConvexHull());
            if (plan.outline()) outliner.drawOutline(npc, config.outlineWidth(), c, config.outlineFeather());
        } else if (raw instanceof TileObject obj) {
            HighlightRules.Plan plan = HighlightRules.decide(HighlightRules.Kind.OBJECT, latest != null, s);
            if (plan == null) return null;
            if (plan.fill()) fill(graphics, obj.getClickbox());
            if (plan.outline()) outliner.drawOutline(obj, config.outlineWidth(), config.highlightColor(), config.outlineFeather());
        }
        return null;
    }

    private void fill(Graphics2D g, Shape shape) {
        if (shape == null) return;
        g.setColor(config.fillColor());
        g.fill(shape);
        g.setStroke(new BasicStroke(1f));
        g.setColor(config.fillColor().brighter());
        g.draw(shape);
    }
}
