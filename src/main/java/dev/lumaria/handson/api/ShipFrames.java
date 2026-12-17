package dev.lumaria.handson.api;

import dev.lumaria.handson.Ships;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * How things that move (ships) are found and held. Hands On knows only the plain world; an add-on that
 * knows about ships, such as Hands On: Aeronautics, hands one of these to {@link Ships#use}.
 */
public interface ShipFrames {
    /** What a hand at this world point could hold on a ship, a handle first; null if nothing. */
    Ships.Anchor find(Level level, Vec3 hand, double radius);

    /** The ship that contains this block, or null. */
    UUID shipAt(Level level, BlockPos pos);

    /** A point in a ship's own coordinates, in the world's now; null if the ship is gone. */
    Vec3 world(Level level, UUID ship, Vec3 local);

    /** The reverse of {@link #world}. */
    Vec3 local(Level level, UUID ship, Vec3 world);

    /** Whether the entity is standing on (riding along with) that ship. */
    boolean standingOn(Entity entity, UUID ship);

    /**
     * Server: a hand now holds {@code handle} on a ship (null when it lets go). {@code reach} is how far
     * ahead of the eyes a use-button hold is aimed, or 0 for a held controller.
     */
    void holdHandle(ServerPlayer player, InteractionHand hand, BlockPos handle, float reach);
}
