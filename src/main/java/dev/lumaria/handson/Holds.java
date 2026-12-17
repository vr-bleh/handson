package dev.lumaria.handson;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Whether a surface has anything to hold on to: a perfectly flat, full wall has not. */
public final class Holds {
    /** Blocks that can always be held, whatever their shape. Edit the tag to change the list. */
    public static final TagKey<Block> HOLDS =
        TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "holds"));
    /** Blocks that can never be held, even by an edge. */
    public static final TagKey<Block> SLIPPERY =
        TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "slippery"));

    /** How near the hand must be to an edge or gap, in blocks, for it to be something to hold. */
    private static final double EDGE = 0.3;

    private Holds() {}

    /**
     * @param point  where the hand touched
     * @param normal which way the surface faces, out of it
     * @return true if it is rough: a block in the holds tag, one that is not a full cube, or one with a gap, edge
     *     or corner beside the hand; never one in the slippery tag
     */
    public static boolean rough(Level level, Vec3 point, Vec3 normal) {
        BlockPos cell = surfaceCell(level, point, normal);
        // Nothing found to be touching (the point is in the air): there is nothing to hold.
        if (cell == null) return false;
        var state = level.getBlockState(cell);
        if (state.is(SLIPPERY)) return false;
        if (state.is(HOLDS) || !full(level, cell)) return true;
        Direction.Axis facing = Direction.getNearest(normal.x, normal.y, normal.z).getAxis();
        for (Direction side : Direction.values()) {
            if (side.getAxis() == facing) continue;
            // A gap or edge only gives something to hold if it is close to where the hand is.
            double along = side.getAxis().choose(point.x - cell.getX(), point.y - cell.getY(), point.z - cell.getZ());
            double toEdge = side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 - along : along;
            if (toEdge <= EDGE && !full(level, cell.relative(side))) return true;
        }
        return false;
    }

    /** The block the hand is against: the first solid one found going into the surface from the touched point. */
    public static BlockPos surfaceCell(Level level, Vec3 point, Vec3 normal) {
        for (double depth : new double[] {0.05, 0.12, 0.2, 0.3}) {
            BlockPos cell = BlockPos.containing(point.subtract(normal.scale(depth)));
            if (!level.hasChunkAt(cell)) return null;
            var state = level.getBlockState(cell);
            if (!state.isAir() && !state.getCollisionShape(level, cell).isEmpty()) return cell;
        }
        return null;
    }

    /** Ladders, vines and the like: things made to be climbed, which never tire the hands. */
    public static boolean effortless(Level level, BlockPos cell) {
        return level.getBlockState(cell).is(net.minecraft.tags.BlockTags.CLIMBABLE);
    }

    private static boolean full(Level level, BlockPos pos) {
        return level.getBlockState(pos).isCollisionShapeFullBlock(level, pos);
    }
}
