package dev.lumaria.handson;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Whether a surface has anything to hold on to: a perfectly flat, full wall has not. */
public final class Holds {
    private Holds() {}

    /**
     * @param point  where the hand touched
     * @param normal which way the surface faces, out of it
     * @return true if it is rough: a block that is not a full cube, or one with a gap, edge or corner beside it
     */
    public static boolean rough(Level level, Vec3 point, Vec3 normal) {
        BlockPos cell = BlockPos.containing(point.subtract(normal.scale(0.1)));
        if (!level.hasChunkAt(cell)) return false;
        if (!full(level, cell)) return true;
        Direction.Axis facing = Direction.getNearest(normal.x, normal.y, normal.z).getAxis();
        for (Direction side : Direction.values()) {
            if (side.getAxis() == facing) continue;
            if (!full(level, cell.relative(side))) return true;
        }
        return false;
    }

    private static boolean full(Level level, BlockPos pos) {
        return level.getBlockState(pos).isCollisionShapeFullBlock(level, pos);
    }
}
