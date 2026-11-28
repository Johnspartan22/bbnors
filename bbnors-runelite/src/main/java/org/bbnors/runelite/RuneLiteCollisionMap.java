package org.bbnors.runelite;

import net.runelite.api.Client;
import net.runelite.api.CollisionData;
import net.runelite.api.CollisionDataFlag;

import org.bbnors.api.model.CollisionMap;

/**
 * Adapts RuneLite's collision data to bbnors's {@link CollisionMap}.
 *
 * <p><b>Learning notes:</b> OSRS collision works with flag bitmasks per tile. Each tile has
 * flags indicating what blocks movement: full blocks, walls on specific sides, floors, roofs.
 * RuneLite exposes these as a 2D array of flag integers per plane.
 *
 * <p>The collision data uses <b>scene coordinates</b> (0-103 for a standard scene), not
 * world coordinates. We convert between the two using the scene's base position.
 *
 * <p><b>Key flags:</b>
 * <ul>
 *   <li>{@code BLOCK_MOVEMENT_FULL} — tile is completely unwalkable</li>
 *   <li>{@code BLOCK_MOVEMENT_OBJECT} — blocked by a game object</li>
 *   <li>{@code BLOCK_MOVEMENT_FLOOR_DECORATION} — blocked by floor decoration</li>
 *   <li>Wall flags — directional blocks (N, S, E, W) for walls and doors</li>
 * </ul>
 */
final class RuneLiteCollisionMap implements CollisionMap {

    private final Client client;

    RuneLiteCollisionMap(Client client) {
        this.client = client;
    }

    /**
     * Learning: We check whether a tile is walkable by reading its collision flags.
     * A tile is walkable if it has none of the full-block flags set. We convert from
     * world coordinates to scene coordinates using the client's base X/Y.
     */
    @Override
    public boolean walkable(int x, int y, int plane) {
        net.runelite.api.WorldView wv = client.getTopLevelWorldView();
        if (wv == null) return false;
        CollisionData[] data = wv.getCollisionMaps();
        if (data == null || plane < 0 || plane >= data.length || data[plane] == null) {
            return false;
        }
        // Convert world coords to scene coords
        int sceneX = x - wv.getBaseX();
        int sceneY = y - wv.getBaseY();
        int[][] flags = data[plane].getFlags();
        if (sceneX < 0 || sceneY < 0 || sceneX >= flags.length || sceneY >= flags[sceneX].length) {
            return false; // Outside the loaded scene
        }
        int flag = flags[sceneX][sceneY];
        // A tile is unwalkable if any of these blocking flags are set
        return (flag & (CollisionDataFlag.BLOCK_MOVEMENT_FULL
                | CollisionDataFlag.BLOCK_MOVEMENT_OBJECT
                | CollisionDataFlag.BLOCK_MOVEMENT_FLOOR_DECORATION)) == 0;
    }

    /**
     * Learning: Directional movement checks are more nuanced than simple walkability.
     * OSRS has wall flags that block movement in specific directions. A wall on the north
     * side of tile (x,y) sets BLOCK_MOVEMENT_NORTH on that tile, preventing movement from
     * (x,y) northward. The destination tile (x,y+1) will have BLOCK_MOVEMENT_SOUTH set,
     * preventing entry from the south. We need to check both the source and destination
     * flags for the relevant directions.
     *
     * <p>Diagonal movement checks all four constituent directions: both the source tile's
     * diagonal flag and the two orthogonal tiles' opposing flags.
     */
    @Override
    public boolean canMove(int x, int y, int plane, int dx, int dy) {
        int destX = x + dx;
        int destY = y + dy;
        if (!walkable(destX, destY, plane)) {
            return false;
        }

        net.runelite.api.WorldView wv = client.getTopLevelWorldView();
        if (wv == null) return false;
        CollisionData[] data = wv.getCollisionMaps();
        if (data == null || plane < 0 || plane >= data.length || data[plane] == null) {
            return false;
        }
        int[][] flags = data[plane].getFlags();
        int baseX = wv.getBaseX();
        int baseY = wv.getBaseY();

        // Source and destination in scene coordinates
        int sx = x - baseX, sy = y - baseY;
        int dsx = destX - baseX, dsy = destY - baseY;

        if (sx < 0 || sy < 0 || sx >= flags.length || sy >= flags[sx].length) return false;
        if (dsx < 0 || dsy < 0 || dsx >= flags.length || dsy >= flags[dsx].length) return false;

        int srcFlag = flags[sx][sy];
        int dstFlag = flags[dsx][dsy];

        // Check cardinal directions
        if (dx == 0 && dy == 1) { // North
            if ((srcFlag & CollisionDataFlag.BLOCK_MOVEMENT_NORTH) != 0) return false;
            if ((dstFlag & CollisionDataFlag.BLOCK_MOVEMENT_SOUTH) != 0) return false;
        } else if (dx == 0 && dy == -1) { // South
            if ((srcFlag & CollisionDataFlag.BLOCK_MOVEMENT_SOUTH) != 0) return false;
            if ((dstFlag & CollisionDataFlag.BLOCK_MOVEMENT_NORTH) != 0) return false;
        } else if (dx == 1 && dy == 0) { // East
            if ((srcFlag & CollisionDataFlag.BLOCK_MOVEMENT_EAST) != 0) return false;
            if ((dstFlag & CollisionDataFlag.BLOCK_MOVEMENT_WEST) != 0) return false;
        } else if (dx == -1 && dy == 0) { // West
            if ((srcFlag & CollisionDataFlag.BLOCK_MOVEMENT_WEST) != 0) return false;
            if ((dstFlag & CollisionDataFlag.BLOCK_MOVEMENT_EAST) != 0) return false;
        } else if (dx != 0 && dy != 0) {
            // Diagonal: check both orthogonal neighbours are walkable (no corner cutting)
            // and check directional wall flags on the diagonal path
            if (!walkable(x + dx, y, plane) || !walkable(x, y + dy, plane)) {
                return false;
            }
            // Check wall flags blocking the diagonal
            // e.g., moving NE: source must not block N or E; dest must not block S or W
            int dirFlagSrc1 = directionFlag(dx, 0);  // horizontal component
            int dirFlagSrc2 = directionFlag(0, dy);   // vertical component
            int dirFlagDst1 = directionFlag(-dx, 0);  // opposite horizontal
            int dirFlagDst2 = directionFlag(0, -dy);  // opposite vertical
            if ((srcFlag & dirFlagSrc1) != 0 || (srcFlag & dirFlagSrc2) != 0) return false;
            if ((dstFlag & dirFlagDst1) != 0 || (dstFlag & dirFlagDst2) != 0) return false;
        }
        return true;
    }

    /**
     * Maps a movement direction (dx, dy) to the corresponding CollisionDataFlag constant.
     * Only handles unit steps (one of dx/dy is ±1, the other is 0).
     */
    private static int directionFlag(int dx, int dy) {
        if (dx == 0 && dy == 1) return CollisionDataFlag.BLOCK_MOVEMENT_NORTH;
        if (dx == 0 && dy == -1) return CollisionDataFlag.BLOCK_MOVEMENT_SOUTH;
        if (dx == 1 && dy == 0) return CollisionDataFlag.BLOCK_MOVEMENT_EAST;
        if (dx == -1 && dy == 0) return CollisionDataFlag.BLOCK_MOVEMENT_WEST;
        return 0;
    }
}
