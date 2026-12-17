package dev.lumaria.handson;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

/**
 * Holding on to the world or to a ship (a Sable sub-level, as Create Aeronautics builds). Without
 * Sable there are no ships and everything here is about plain blocks; only {@link SableShips} touches Sable.
 */
public final class Ships {
    public static final boolean PRESENT = ModList.get().isLoaded("sable");

    private Ships() {}

    /**
     * A point a hand holds. {@code local} is in the block coordinates of what it holds: the world's,
     * or the ship's own when {@code ship} is set. {@code handle} is the handle block held, if any.
     */
    public record Anchor(Vec3 local, UUID ship, BlockPos handle) {}

    /** What a hand at this world point could hold, a handle first; null if nothing. */
    public static Anchor find(Level level, Vec3 hand, double radius) {
        Surfaces.Touch touch = Surfaces.touch(level, hand, radius);
        Anchor found = touch == null ? null : new Anchor(hand, null, touch.handle());
        if (PRESENT && (found == null || found.handle() == null)) {
            Anchor onShip = SableShips.find(level, hand, radius);
            if (onShip != null && (found == null || onShip.handle() != null)) found = onShip;
        }
        return found;
    }

    /** Holding this handle block by its bar: the bar, in the frame of whatever the handle is on. */
    public static Anchor handle(Level level, BlockPos pos) {
        Vec3 bar = Surfaces.handleCenter(pos, level.getBlockState(pos));
        UUID ship = PRESENT ? SableShips.shipAt(level, pos) : null;
        return new Anchor(bar, ship, pos);
    }

    /** Where the held point is in the world now, or null if what held it is gone. */
    public static Vec3 world(Level level, Anchor anchor) {
        if (anchor.ship() == null) return anchor.local();
        return PRESENT ? SableShips.world(level, anchor.ship(), anchor.local()) : null;
    }

    /** The same hold, moved to another world point (in the same thing's frame); null if it is gone. */
    public static Anchor moved(Level level, Anchor anchor, Vec3 world) {
        if (anchor.ship() == null) return new Anchor(world, null, anchor.handle());
        Vec3 local = PRESENT ? SableShips.local(level, anchor.ship(), world) : null;
        return local == null ? null : new Anchor(local, anchor.ship(), anchor.handle());
    }

    /** Whether the entity is standing on (riding along with) that ship. */
    public static boolean standingOn(Entity entity, UUID ship) {
        return ship != null && PRESENT && SableShips.standingOn(entity, ship);
    }

    /** With something under them to push from: so they move what they hold instead of being pulled to it. */
    public static boolean braced(Entity entity) {
        return entity.onGround() || entity.isInWater()
            || entity instanceof net.minecraft.world.entity.LivingEntity living && living.onClimbable();
    }
}
