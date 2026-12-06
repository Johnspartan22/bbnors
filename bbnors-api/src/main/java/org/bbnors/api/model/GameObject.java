package org.bbnors.api.model;

/** A static scene object such as a tree, rock, door or bank booth. */
public interface GameObject extends Entity {

    /**
     * The tiles this object covers (a 2×2 tree covers four). Interacting needs a walkable tile
     * next to one of them with no wall in between. Default: just {@link #tile()}. Added with the
     * reachability helpers in {@code Walking}.
     */
    default Area footprint() {
        Tile t = tile();
        return new Area(t.x(), t.y(), t.x(), t.y(), t.plane());
    }
}
