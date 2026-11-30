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
        // 1. Seed: the candidate point (centre first, then a 9x9 grid nearest-to-centre first) around
        //    which the largest square fits. Convex shapes stop at the centre; concave ones (an "L",
        //    a tree with a thin trunk) get a point deep inside instead of one on an edge.
        double bcx = b.getCenterX();
        double bcy = b.getCenterY();
        int maxHalf = Math.max(1, Math.min(b.width, b.height) / 2);
        int goodEnough = Math.max(1, Math.min(b.width, b.height) / 6);
        java.util.List<double[]> cands = new java.util.ArrayList<>();
        cands.add(new double[]{bcx, bcy});
        for (int i = 1; i < 10; i++) {
            for (int j = 1; j < 10; j++) {
                cands.add(new double[]{b.x + b.width * i / 10.0, b.y + b.height * j / 10.0});
            }
        }
        cands.subList(1, cands.size()).sort(java.util.Comparator.comparingDouble(
                p -> (p[0] - bcx) * (p[0] - bcx) + (p[1] - bcy) * (p[1] - bcy)));
        double cx = Double.NaN;
        double cy = Double.NaN;
        int lo = -1;
        for (double[] p : cands) {
            if (!inside(s, clip, p[0], p[1])) continue;
            int half = largestHalf(s, clip, p[0], p[1], maxHalf);
            if (half > lo) {
                lo = half;
                cx = p[0];
                cy = p[1];
            }
            if (lo >= goodEnough) break;
        }
        if (Double.isNaN(cx) || lo < 1) return null; // nothing clickable with a safe margin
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

    /** Largest half-size h (0..max) such that the 2h x 2h square around (x,y) is inside. */
    private static int largestHalf(Shape s, Rectangle clip, double x, double y, int max) {
        int lo = 0;
        int hi = max;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (rectInside(s, clip, x - mid, y - mid, 2.0 * mid, 2.0 * mid)) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    private static boolean inside(Shape s, Rectangle clip, double x, double y) {
        return s.contains(x, y) && (clip == null || clip.contains(x, y));
    }

    private static boolean rectInside(Shape s, Rectangle clip, double x, double y, double w, double h) {
        return s.contains(x, y, w, h) && (clip == null || clip.contains(x, y, w, h));
    }
}
