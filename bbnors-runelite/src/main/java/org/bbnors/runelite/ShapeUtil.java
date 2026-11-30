package org.bbnors.runelite;

import org.bbnors.core.geom.Rect;

import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Path2D;

/**
 * Turns RuneLite click shapes (convex hulls, clickboxes) into a safe click rectangle.
 *
 * <p><b>Why:</b> the old code used the shape's bounding box. For a tree or a chicken, the corners
 * of the bounding box are usually <i>outside</i> the model, so the mouse often landed on the
 * ground: the hover text said "Walk here", the right-click menu had no "Chop down", and the
 * interaction failed (or the player walked off). This finds a rectangle that lies completely
 * <i>inside</i> the shape, so every point the mouse engine picks is on the model.
 *
 * <p>Pure geometry on an already-computed shape, so it is safe on any thread.
 */
final class ShapeUtil {

    private ShapeUtil() { }

    /**
     * Largest-ish axis-aligned rectangle inside {@code s}, clipped to {@code clip}; {@code null} if
     * the shape is null, empty, or entirely outside {@code clip}.
     */
    static Rect innerRect(Shape shape, Rectangle clip) {
        if (shape == null) return null;
        Shape s;
        try {
            // Normalise to a Path2D: RuneLite's own polygon classes don't all implement every
            // Shape.contains overload, Path2D does.
            s = new Path2D.Double(shape);
        } catch (RuntimeException e) {
            Rectangle r = shape.getBounds();
            return r.isEmpty() ? null : Rect.centered(new org.bbnors.core.geom.Vec2(r.getCenterX(), r.getCenterY()), 4, 4);
        }
        Rectangle b = s.getBounds();
        if (b.width <= 0 || b.height <= 0) return null;
        if (clip != null) {
            Rectangle inter = b.intersection(clip);
            if (inter.isEmpty()) return null;
        }
        // 1. A seed point inside the shape (and the clip), as close to the centre as possible.
        double cx = b.getCenterX();
        double cy = b.getCenterY();
        if (!inside(s, clip, cx, cy)) {
            double best = Double.MAX_VALUE;
            double bx = Double.NaN;
            double by = Double.NaN;
            for (int i = 1; i < 10; i++) {
                for (int j = 1; j < 10; j++) {
                    double px = b.x + b.width * i / 10.0;
                    double py = b.y + b.height * j / 10.0;
                    if (inside(s, clip, px, py)) {
                        double d = (px - cx) * (px - cx) + (py - cy) * (py - cy);
                        if (d < best) {
                            best = d;
                            bx = px;
                            by = py;
                        }
                    }
                }
            }
            if (Double.isNaN(bx)) return null;
            cx = bx;
            cy = by;
        }
        // 2. Grow a square around the seed while it stays inside.
        int lo = 0;
        int hi = Math.max(1, Math.min(b.width, b.height) / 2);
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (rectInside(s, clip, cx - mid, cy - mid, 2.0 * mid, 2.0 * mid)) lo = mid;
            else hi = mid - 1;
        }
        double hw = Math.max(lo, 1);
        double hh = Math.max(lo, 1);
        // 3. Widen / heighten (trees are tall, chickens are wide).
        for (int k = 0; k < 40 && rectInside(s, clip, cx - hw - 2, cy - hh, 2 * hw + 4, 2 * hh); k++) hw += 2;
        for (int k = 0; k < 40 && rectInside(s, clip, cx - hw, cy - hh - 2, 2 * hw, 2 * hh + 4); k++) hh += 2;
        // Keep a 1px margin from the edge.
        hw = Math.max(1, hw - 1);
        hh = Math.max(1, hh - 1);
        return new Rect(cx - hw, cy - hh, 2 * hw, 2 * hh);
    }

    private static boolean inside(Shape s, Rectangle clip, double x, double y) {
        return s.contains(x, y) && (clip == null || clip.contains(x, y));
    }

    private static boolean rectInside(Shape s, Rectangle clip, double x, double y, double w, double h) {
        return s.contains(x, y, w, h) && (clip == null || clip.contains(x, y, w, h));
    }
}
