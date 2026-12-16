package dev.lumaria.handson.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/**
 * Walking into a jukebox must not lift you onto it: from up there its slot is out of reach.
 */
public final class JukeboxStep {
    private static final double CLOSE = 0.6;

    private JukeboxStep() {}

    /** Whether this is our own player and there is a jukebox right beside their feet. */
    public static boolean blocks(Entity entity) {
        if (entity == null || entity != Minecraft.getInstance().player) return false;
        AABB feet = entity.getBoundingBox();
        for (BlockPos pos : BlockPos.betweenClosed(
                Mth.floor(feet.minX - CLOSE), Mth.floor(feet.minY + 0.05), Mth.floor(feet.minZ - CLOSE),
                Mth.floor(feet.maxX + CLOSE), Mth.floor(feet.minY + 0.9), Mth.floor(feet.maxZ + CLOSE))) {
            if (entity.level().getBlockState(pos).is(Blocks.JUKEBOX)) return true;
        }
        return false;
    }
}
