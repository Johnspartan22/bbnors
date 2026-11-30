package org.bbnors.runelite;

import org.bbnors.core.geom.Rect;
import org.junit.Test;

import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.geom.Ellipse2D;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Pure geometry: no RuneLite client needed. */
public class ShapeUtilTest {

    @Test
    public void innerRectLiesInsideAConcaveShape() {
        // An "L": the bounding-box centre is outside the shape.
        Polygon l = new Polygon(new int[]{0, 20, 20, 100, 100, 0}, new int[]{0, 0, 80, 80, 100, 100}, 6);
        Rect r = ShapeUtil.innerRect(l, null);
        assertTrue(l.contains(new Rectangle((int) r.x(), (int) r.y(), (int) r.width(), (int) r.height())));
    }

    @Test
    public void innerRectIsClippedToTheViewportOrNullOutsideIt() {
        Ellipse2D tree = new Ellipse2D.Double(100, 100, 40, 80);
        Rect r = ShapeUtil.innerRect(tree, new Rectangle(0, 0, 120, 400));
        assertTrue(r.x() + r.width() <= 120);
        assertNull(ShapeUtil.innerRect(tree, new Rectangle(500, 500, 10, 10)));
        assertNull(ShapeUtil.innerRect(null, null));
    }
}
