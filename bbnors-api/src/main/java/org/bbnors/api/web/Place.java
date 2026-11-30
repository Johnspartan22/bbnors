package org.bbnors.api.web;

import org.bbnors.api.model.Area;
import org.bbnors.api.model.Tile;

/**
 * A named destination: a bank, a town centre, a training spot.
 *
 * @param name      display name, e.g. "Varrock west bank"
 * @param tile      where to walk to
 * @param tolerance how close (in steps) counts as "arrived"
 * @param bank      true if a bank booth/chest/banker is right there
 */
public record Place(String name, Tile tile, int tolerance, boolean bank) {

    public static Place bank(String name, int x, int y, int plane) {
        return new Place(name, new Tile(x, y, plane), 3, true);
    }

    public static Place spot(String name, int x, int y, int plane) {
        return new Place(name, new Tile(x, y, plane), 4, false);
    }

    /** Area of radius {@link #tolerance()} around the tile, handy for "am I there?" checks. */
    public Area area() {
        return Area.around(tile, tolerance);
    }

    @Override
    public String toString() {
        return name + " " + tile;
    }
}
