package org.bbnors.runelite;

import net.runelite.api.CollisionDataFlag;

import org.bbnors.api.model.CollisionMap;

/**
 * Collision map backed by the per-tick copy of the client's collision flags
 * ({@link RuneLiteGameClient.SceneInfo}), so pathfinding on the script thread never touches
 * client-thread-only state and never sees a half-updated region.
 *
 * <p>Flags are in scene coordinates (0..103); we convert from world coordinates with the scene's
 * base X/Y. A wall on the north side of (x,y) sets BLOCK_MOVEMENT_NORTH on (x,y) and
 * BLOCK_MOVEMENT_SOUTH on (x,y+1); both are checked.
 */
final class RuneLiteCollisionMap implements CollisionMap {

    private static final int BLOCKED = CollisionDataFlag.BLOCK_MOVEMENT_FULL
            | CollisionDataFlag.BLOCK_MOVEMENT_OBJECT
            | CollisionDataFlag.BLOCK_MOVEMENT_FLOOR_DECORATION
            | CollisionDataFlag.BLOCK_MOVEMENT_FLOOR;

    private final RuneLiteGameClient gameClient;

    RuneLiteCollisionMap(RuneLiteGameClient gameClient) {
        this.gameClient = gameClient;
    }

    private static int flag(RuneLiteGameClient.SceneInfo s, int x, int y, int plane) {
        if (plane < 0 || plane >= s.flags().length) return -1;
        int[][] f = s.flags()[plane];
        int sx = x - s.baseX();
        int sy = y - s.baseY();
        if (sx < 0 || sy < 0 || sx >= f.length || sy >= f[sx].length) return -1;
        return f[sx][sy];
    }

    @Override
    public boolean walkable(int x, int y, int plane) {
        RuneLiteGameClient.SceneInfo s = gameClient.sceneInfo();
        if (s == null) return false;
        int f = flag(s, x, y, plane);
        return f != -1 && (f & BLOCKED) == 0;
    }

    @Override
    public boolean canMove(int x, int y, int plane, int dx, int dy) {
        RuneLiteGameClient.SceneInfo s = gameClient.sceneInfo();
        if (s == null) return false;
        int src = flag(s, x, y, plane);
        int dst = flag(s, x + dx, y + dy, plane);
        if (src == -1 || dst == -1 || (dst & BLOCKED) != 0) return false;

        if (dx == 0 || dy == 0) {
            return (src & dirFlag(dx, dy)) == 0 && (dst & dirFlag(-dx, -dy)) == 0;
        }
        // Diagonal: both orthogonal neighbours must be enterable from here, and the destination
        // enterable from them (no corner cutting through walls).
        int h = flag(s, x + dx, y, plane);
        int v = flag(s, x, y + dy, plane);
        if (h == -1 || v == -1 || (h & BLOCKED) != 0 || (v & BLOCKED) != 0) return false;
        if ((src & dirFlag(dx, 0)) != 0 || (src & dirFlag(0, dy)) != 0) return false;
        if ((h & dirFlag(-dx, 0)) != 0 || (h & dirFlag(0, dy)) != 0) return false;
        if ((v & dirFlag(0, -dy)) != 0 || (v & dirFlag(dx, 0)) != 0) return false;
        return (dst & dirFlag(-dx, 0)) == 0 && (dst & dirFlag(0, -dy)) == 0;
    }

    /** A wall flag on either side of the edge between (x, y) and its orthogonal neighbour. */
    @Override
    public boolean wallBetween(int x, int y, int plane, int dx, int dy) {
        if (Math.abs(dx) + Math.abs(dy) != 1) return false;
        RuneLiteGameClient.SceneInfo s = gameClient.sceneInfo();
        if (s == null) return false;
        int src = flag(s, x, y, plane);
        int dst = flag(s, x + dx, y + dy, plane);
        if (src == -1 || dst == -1) return false;
        return (src & dirFlag(dx, dy)) != 0 || (dst & dirFlag(-dx, -dy)) != 0;
    }

    private static int dirFlag(int dx, int dy) {
        if (dx == 0 && dy == 1) return CollisionDataFlag.BLOCK_MOVEMENT_NORTH;
        if (dx == 0 && dy == -1) return CollisionDataFlag.BLOCK_MOVEMENT_SOUTH;
        if (dx == 1 && dy == 0) return CollisionDataFlag.BLOCK_MOVEMENT_EAST;
        if (dx == -1 && dy == 0) return CollisionDataFlag.BLOCK_MOVEMENT_WEST;
        return 0;
    }
}
