package dev.lumaria.handson;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** What a hand at some point could take hold of among the blocks: a handle, or any solid surface. */
public final class Surfaces {
    /** Create Aeronautics' handles (Create Simulated). Found by tag, so that mod is not needed to build. */
    public static final TagKey<Block> HANDLES =
        TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("simulated", "handles"));
    /** A hand this close to a handle's bar takes hold of the handle. */
    private static final double HANDLE_REACH = 0.3;

    private Surfaces() {}

    /** Something to hold. {@code handle} is the handle block, or null for a plain surface. */
    public record Touch(BlockPos handle) {}

    /**
     * What is within {@code radius} of the point, a handle first. The point and the answer are in
     * the level's block coordinates, which for a ship are its own (plot) coordinates.
     */
    public static Touch touch(Level level, Vec3 point, double radius) {
        BlockPos handle = null;
        double nearest = HANDLE_REACH;
        boolean solid = false;
        AABB reach = new AABB(point, point).inflate(radius);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(point.subtract(1, 1, 1)),
                BlockPos.containing(point.add(1, 1, 1)))) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            if (state.is(HANDLES)) {
                double distance = handleCenter(pos, state).distanceTo(point);
                if (distance < nearest) {
                    nearest = distance;
                    handle = pos.immutable();
                }
                continue;
            }
            if (solid) continue;
            for (AABB box : state.getCollisionShape(level, pos).toAabbs()) {
                if (box.move(pos).intersects(reach)) {
                    solid = true;
                    break;
                }
            }
        }
        return handle != null ? new Touch(handle) : solid ? new Touch(null) : null;
    }

    /** Where a handle's bar is: its block's middle, moved back towards what it is fixed to. */
    public static Vec3 handleCenter(BlockPos pos, BlockState state) {
        Vec3 middle = Vec3.atCenterOf(pos);
        for (var property : state.getProperties()) {
            if (property instanceof DirectionProperty facing && property.getName().equals("facing")) {
                Direction direction = state.getValue(facing);
                return middle.subtract(Vec3.atLowerCornerOf(direction.getNormal()).scale(0.1875));
            }
        }
        return middle;
    }
}
