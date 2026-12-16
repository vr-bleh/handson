package dev.lumaria.handson.api;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * A hand that cannot pass through the world. It follows the real controller, but stops at
 * surfaces and slides along them; the forearm and anything held count too.
 */
public final class HandBody {
    /** A ball that must stay out of blocks, placed relative to the hand. */
    public record Part(Vector3d from, double radius) {}

    /** The solid boxes that overlap a region. */
    public interface Boxes {
        List<AABB> in(AABB region);
    }

    /** Further than this from the real hand, give up and jump to it. */
    private static final double LOST = 0.9;

    private final Vector3d at = new Vector3d();
    private boolean placed;

    /** The hand itself, and the forearm running back from it. */
    public static List<Part> arm(Quaternionf turn) {
        List<Part> parts = new ArrayList<>();
        Vector3f back = turn.transform(new Vector3f(0, 0, 1));
        parts.add(new Part(new Vector3d(), 0.06));
        parts.add(new Part(new Vector3d(back).mul(0.13), 0.055));
        parts.add(new Part(new Vector3d(back).mul(0.26), 0.06));
        return parts;
    }

    /** The rim of a held disc, so it does not go through things either. */
    public static void addDisc(List<Part> parts, Quaternionf handTurn, HeldGrip grip) {
        DiscBody disc = DiscBody.disc();
        Vector3f middle = handTurn.transform(new Vector3f(grip.offset()));
        Quaternionf turned = handTurn.mul(grip.turn(), new Quaternionf());
        for (int i = 0; i < 8; i++) {
            double angle = Math.PI * 2 * i / 8;
            Vector3f rim = turned.transform(new Vector3f(
                (float) (Math.cos(angle) * disc.halfWidth), (float) (Math.sin(angle) * disc.halfHeight), 0));
            parts.add(new Part(new Vector3d(middle).add(rim.x, rim.y, rim.z), 0.012));
        }
    }

    /** Move towards where the controller is, and answer where the hand can actually be. */
    public Vector3d follow(Boxes world, Vector3d real, List<Part> parts) {
        if (!placed || at.distance(real) > LOST) {
            at.set(real);
            placed = true;
        }
        // In small steps, pushing back out after each, so it cannot skip through a thin wall.
        int steps = (int) Math.max(1, Math.min(60, Math.ceil(at.distance(real) / 0.02)));
        for (int step = 0; step < steps; step++) {
            at.add(new Vector3d(real).sub(at).div(steps - step));
            pushOut(world, parts);
        }
        return new Vector3d(at);
    }

    private void pushOut(Boxes world, List<Part> parts) {
        for (int round = 0; round < 3; round++) {
            boolean moved = false;
            for (Part part : parts) {
                Vector3d p = new Vector3d(at).add(part.from());
                double r = part.radius();
                for (AABB box : world.in(new AABB(p.x - r, p.y - r, p.z - r, p.x + r, p.y + r, p.z + r))) {
                    p.set(at).add(part.from());
                    Vector3d closest = new Vector3d(
                        Math.max(box.minX, Math.min(box.maxX, p.x)),
                        Math.max(box.minY, Math.min(box.maxY, p.y)),
                        Math.max(box.minZ, Math.min(box.maxZ, p.z)));
                    double distance = closest.distance(p);
                    if (distance >= r - 1.0e-6) continue;
                    // A forearm or disc already inside a block (a turn of the wrist can do that) is left
                    // there: throwing the hand out of whichever side is nearest looks like teleporting.
                    if (distance <= 1.0e-6 && part != parts.get(0)) continue;
                    if (distance > 1.0e-6) {
                        at.add(p.sub(closest).mul((r - distance) / distance));
                    } else {
                        outOfTheNearestFace(box, p, r);
                    }
                    moved = true;
                }
            }
            if (!moved) return;
        }
    }

    private void outOfTheNearestFace(AABB box, Vector3d p, double r) {
        double[] depths = {box.maxY - p.y, p.x - box.minX, box.maxX - p.x, p.z - box.minZ, box.maxZ - p.z, p.y - box.minY};
        int best = 0;
        for (int i = 1; i < 6; i++) if (depths[i] < depths[best]) best = i;
        double out = depths[best] + r;
        switch (best) {
            case 0 -> at.y += out;
            case 1 -> at.x -= out;
            case 2 -> at.x += out;
            case 3 -> at.z -= out;
            case 4 -> at.z += out;
            default -> at.y -= out;
        }
    }

    public static Boxes blocks(Level level) {
        return region -> {
            List<AABB> found = new ArrayList<>();
            // One below as well: fences and walls stand taller than their own block.
            for (BlockPos pos : BlockPos.betweenClosed(
                    BlockPos.containing(region.minX, region.minY - 0.5, region.minZ),
                    BlockPos.containing(region.maxX, region.maxY, region.maxZ))) {
                for (AABB box : level.getBlockState(pos).getCollisionShape(level, pos).toAabbs()) {
                    AABB placedBox = box.move(pos);
                    if (placedBox.intersects(region)) found.add(placedBox);
                }
            }
            return found;
        };
    }
}
