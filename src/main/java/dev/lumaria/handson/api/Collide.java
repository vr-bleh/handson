package dev.lumaria.handson.api;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * The collision boxes of a block as seen by the loose objects and the hands. The game's own boxes, except for a chiseled
 * bookshelf, which is hollow here (boards, posts and a back, six deep recesses) as its model draws it, so an object can
 * be put into a recess and rest on the board.
 */
public final class Collide {
    private Collide() {}

    /**
     * The shelf facing north, front at z = 0, in sixteenths: three boards and two posts, each the whole depth of the block,
     * then the back. They overlap on purpose, boards first: a point of an object that sank a hair below a board where the
     * post is, or into the back where the board is, is then in the board and is pushed up out of it, not through the wall
     * (the way out of a box beside another box is never taken, so with thin boards butting a post it was out through the
     * post).
     */
    private static final double[][] SHELF = {
        {0, 15, 0, 16, 16, 16}, {0, 7, 0, 16, 9, 16}, {0, 0, 0, 16, 1, 16},
        {0, 0, 0, 1, 16, 16}, {15, 0, 0, 16, 16, 16}, {0, 0, 6, 16, 16, 16}};

    private static final java.util.Map<Direction, List<AABB>> SHELVES = new java.util.EnumMap<>(Direction.class);

    private static synchronized List<AABB> shelf(Direction facing) {
        return SHELVES.computeIfAbsent(facing, f -> {
            List<AABB> boxes = new ArrayList<>();
            for (double[] b : SHELF) {
                double x0 = b[0] / 16, y0 = b[1] / 16, z0 = b[2] / 16, x1 = b[3] / 16, y1 = b[4] / 16, z1 = b[5] / 16;
                // The corners turned about the middle of the block so that the front looks the way the shelf faces.
                double[] a = turn(f, x0, z0), c = turn(f, x1, z1);
                boxes.add(new AABB(Math.min(a[0], c[0]), y0, Math.min(a[1], c[1]), Math.max(a[0], c[0]), y1, Math.max(a[1], c[1])));
            }
            return List.copyOf(boxes);
        });
    }

    private static double[] turn(Direction facing, double x, double z) {
        return switch (facing) {
            case SOUTH -> new double[] {1 - x, 1 - z};
            case EAST -> new double[] {1 - z, x};
            case WEST -> new double[] {z, 1 - x};
            default -> new double[] {x, z};
        };
    }

    /** The boxes of the block at a place, relative to the block (not yet moved to where it is). */
    public static List<AABB> boxes(Level level, BlockPos pos, BlockState state) {
        if (state.is(Blocks.CHISELED_BOOKSHELF)) return shelf(state.getValue(HorizontalDirectionalBlock.FACING));
        return state.getCollisionShape(level, pos).toAabbs();
    }
}
