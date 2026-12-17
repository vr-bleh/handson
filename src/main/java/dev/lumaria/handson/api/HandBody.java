package dev.lumaria.handson.api;

import dev.lumaria.handson.Profile;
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

    /** Further than this from the real hand it is stranded, and comes back by way of the body. */
    private static final double STRANDED = 0.8;
    /** The widest region ever searched for blocks. */
    private static final double REGION = 4;
    /** A hand reported further than this from the body is not being tracked. */
    public static final double FARTHEST = 2.5;

    private final Vector3d at = new Vector3d();
    private boolean placed;
    private boolean held;
    private boolean returning;

    /** The hand, and the forearm running straight back from it as it is drawn. */
    public static List<Part> arm(Quaternionf turn) {
        List<Part> parts = new ArrayList<>();
        Vector3f back = turn.transform(new Vector3f(0, 0, 1));
        parts.add(new Part(new Vector3d(), 0.055));
        parts.add(new Part(new Vector3d(back).mul(0.13), 0.05));
        parts.add(new Part(new Vector3d(back).mul(0.26), 0.05));
        return parts;
    }

    /** The rim of a held disc, so it does not go through things either. */
    public static void addDisc(List<Part> parts, Quaternionf handTurn, HeldGrip grip) {
        addDisc(parts, handTurn, grip, ObjectShape.DISC);
    }

    public static void addDisc(List<Part> parts, Quaternionf handTurn, HeldGrip grip, ObjectShape shape) {
        DiscBody disc = shape.makeBody();
        Vector3f middle = handTurn.transform(new Vector3f(grip.offset()));
        Quaternionf turned = handTurn.mul(grip.turn(), new Quaternionf());
        if (shape.kind() == ObjectShape.Kind.DISC) {
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI * 2 * i / 8;
                Vector3f rim = turned.transform(new Vector3f(
                    (float) (Math.cos(angle) * disc.halfWidth), (float) (Math.sin(angle) * disc.halfHeight), 0));
                parts.add(new Part(new Vector3d(middle).add(rim.x, rim.y, rim.z), 0.012));
            }
            return;
        }
        // Anything else is a box (a book, a block, a tool's flat plate): its whole outside, as balls that fill it, so no
        // corner, edge or face goes into a wall.
        double r = BOX_BALL;
        double[] across = along(disc.halfWidth, r), up = along(disc.halfHeight, r), deep = along(disc.halfThickness, r);
        for (double x : across) {
            for (double y : up) {
                for (double z : deep) {
                    // Only the shell: a point strictly inside is covered by the ones around it.
                    boolean shell = x == across[0] || x == across[across.length - 1] || y == up[0] || y == up[up.length - 1]
                        || z == deep[0] || z == deep[deep.length - 1];
                    if (!shell) continue;
                    Vector3f at = turned.transform(new Vector3f((float) x, (float) y, (float) z));
                    parts.add(new Part(new Vector3d(middle).add(at.x, at.y, at.z), r));
                }
            }
        }
    }

    /** The radius of the balls a box is made of. */
    private static final double BOX_BALL = 0.035;

    /** Positions along half an extent so that balls of this radius, each touching the next, fill it end to end. */
    private static double[] along(double half, double r) {
        double reach = Math.max(0, half - r);
        if (reach < 1.0e-6) return new double[] {0};
        int count = (int) Math.ceil(2 * reach / (1.6 * r)) + 1;
        double[] at = new double[count];
        for (int i = 0; i < count; i++) at[i] = -reach + 2 * reach * i / (count - 1);
        return at;
    }

    /**
     * Move towards the controller and answer where the hand can be. It is only ever moved, never
     * placed: in open air it keeps up exactly, and after being held back it travels at most
     * {@code speed} in one call. {@code home} is a point by the shoulder, on the body's side of
     * any wall.
     */
    public Vector3d follow(Boxes world, Vector3d real, List<Part> parts, double speed, Vector3d home) {
        // Not tracked: take it as it is, and start afresh from the body when it comes back.
        if (!(real.distance(home) <= FARTHEST)) {
            placed = false;
            held = false;
            returning = false;
            return new Vector3d(real);
        }
        if (!placed) {
            at.set(home);
            placed = true;
            sweep(world, real, parts, Double.MAX_VALUE);
        }
        if (at.distance(real) > STRANDED && held) returning = true;
        if (returning && at.distance(home) < 0.2) returning = false;
        sweep(world, returning ? home : real, parts, held || returning ? speed : Double.MAX_VALUE);
        held = at.distance(real) > 0.008;
        return new Vector3d(at);
    }

    private void sweep(Boxes world, Vector3d goal, List<Part> parts, double travel) {
        double distance = Math.min(at.distance(goal), travel);
        Vector3d way = goal.sub(at, new Vector3d());
        if (way.lengthSquared() < 1.0e-12) {
            pushOut(world, parts);
            return;
        }
        Vector3d end = way.normalize(distance, new Vector3d()).add(at);
        // In small steps, pushing back out after each, so it cannot skip through a thin wall.
        int steps = (int) Math.max(1, Math.min(200, Math.ceil(distance / 0.02)));
        // Every step is the same short length. Aiming each one at the goal would make a blocked hand's
        // last step the whole way there, straight through whatever is in between.
        Vector3d stride = end.sub(at, new Vector3d()).div(steps);
        for (int step = 0; step < steps; step++) {
            Vector3d before = new Vector3d(at);
            at.add(stride);
            pushOut(world, parts);
            // If pushing out could not free the hand, it does not go there at all.
            if (inside(world, parts.get(0))) at.set(before);
        }
    }

    private boolean inside(Boxes world, Part part) {
        Vector3d p = new Vector3d(at).add(part.from());
        double r = part.radius() - 0.012;
        for (AABB box : world.in(new AABB(p.x - r, p.y - r, p.z - r, p.x + r, p.y + r, p.z + r))) {
            double dx = p.x - Math.max(box.minX, Math.min(box.maxX, p.x));
            double dy = p.y - Math.max(box.minY, Math.min(box.maxY, p.y));
            double dz = p.z - Math.max(box.minZ, Math.min(box.maxZ, p.z));
            if (dx * dx + dy * dy + dz * dz < r * r) return true;
        }
        return false;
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
            long t = Profile.start();
            List<AABB> found = new ArrayList<>();
            // Never search far: a position from an untracked controller can be anywhere, and looking
            // through every block between freezes the game. Written so that NaN is refused too.
            if (!(region.getXsize() <= REGION && region.getYsize() <= REGION && region.getZsize() <= REGION)) return found;
            // One below as well: fences and walls stand taller than their own block.
            for (BlockPos pos : BlockPos.betweenClosed(
                    BlockPos.containing(region.minX, region.minY - 0.5, region.minZ),
                    BlockPos.containing(region.maxX, region.maxY, region.maxZ))) {
                // Looking into a chunk that is not loaded would load it, which stalls the game.
                if (!level.hasChunkAt(pos)) continue;
                for (AABB box : Collide.boxes(level, pos, level.getBlockState(pos))) {
                    AABB placedBox = box.move(pos);
                    if (placedBox.intersects(region)) found.add(placedBox);
                }
            }
            Profile.end("blocks.query", t);
            return found;
        };
    }
}
