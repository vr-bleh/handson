package dev.lumaria.handson.api;

import java.util.List;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3d;

/** One arm: two lengths with an elbow that swings round to keep them out of blocks. */
public final class Arm {
    /** Length of the upper arm, and of the forearm. */
    private static final double LENGTH = 0.3;

    private double swivel;

    /** Where the shoulder is for a head at {@code head} facing {@code forward} (level, length one). */
    public static Vector3d shoulder(Vector3d head, Vector3d forward, boolean right) {
        Vector3d side = new Vector3d(-forward.z, 0, forward.x).mul(right ? 0.19 : -0.19);
        return new Vector3d(head).add(side).add(0, -0.23, 0).fma(-0.08, forward);
    }

    /** The elbow, moving at most {@code turn} radians round from where it was. */
    public Vector3d elbow(HandBody.Boxes world, Vector3d shoulder, Vector3d wrist, Vector3d forward,
                          boolean right, double turn) {
        Vector3d along = wrist.sub(shoulder, new Vector3d());
        double distance = Math.max(along.length(), 1.0e-4);
        along.div(distance);
        double length = Math.max(LENGTH, distance / 1.96);
        double half = distance / 2;
        // No arm is this long: hang it straight and look at nothing.
        if (!(distance <= HandBody.FARTHEST)) return new Vector3d(shoulder).fma(LENGTH, new Vector3d(0, -1, 0));
        double radius = Math.sqrt(Math.max(0, length * length - half * half));

        // Where an elbow naturally hangs: down, out to the side and a little back.
        Vector3d side = new Vector3d(-forward.z, 0, forward.x).mul(right ? 0.6 : -0.6);
        Vector3d pole = new Vector3d(0, -1, 0).add(side).fma(-0.4, forward);
        pole.fma(-pole.dot(along), along);
        if (pole.lengthSquared() < 1.0e-6) pole.set(side).fma(-side.dot(along), along);
        pole.normalize();
        Vector3d across = along.cross(pole, new Vector3d());
        Vector3d middle = new Vector3d(shoulder).fma(half, along);

        List<AABB> boxes = world.in(new AABB(middle.x, middle.y, middle.z, middle.x, middle.y, middle.z)
            .inflate(half + radius + 0.1));
        // The natural hang if clear, else the clear angle closest to it, preferring where it already is.
        double best = 0;
        int fewest = Integer.MAX_VALUE;
        for (int step = 0; step <= 9 && fewest > 0; step++) {
            double first = swivel < 0 ? -1 : 1;
            for (double sign : new double[] {first, -first}) {
                double angle = sign * step * Math.PI / 9;
                int hits = hits(boxes, shoulder, at(middle, pole, across, radius, angle), wrist);
                if (hits < fewest) {
                    fewest = hits;
                    best = angle;
                }
                if (step == 0 || fewest == 0) break;
            }
        }
        swivel += Math.max(-turn, Math.min(turn, best - swivel));
        return at(middle, pole, across, radius, swivel);
    }

    private static Vector3d at(Vector3d middle, Vector3d pole, Vector3d across, double radius, double angle) {
        return new Vector3d(middle).fma(radius * Math.cos(angle), pole).fma(radius * Math.sin(angle), across);
    }

    private static int hits(List<AABB> boxes, Vector3d shoulder, Vector3d elbow, Vector3d wrist) {
        int hits = 0;
        Vector3d p = new Vector3d();
        for (int i = 0; i <= 5; i++) {
            if (touches(boxes, elbow.lerp(wrist, i / 6.0, p), 0.05)) hits++;
            if (touches(boxes, shoulder.lerp(elbow, 0.4 + i * 0.12, p), 0.055)) hits++;
        }
        return hits;
    }

    private static boolean touches(List<AABB> boxes, Vector3d p, double r) {
        for (AABB box : boxes) {
            double dx = p.x - Math.max(box.minX, Math.min(box.maxX, p.x));
            double dy = p.y - Math.max(box.minY, Math.min(box.maxY, p.y));
            double dz = p.z - Math.max(box.minZ, Math.min(box.maxZ, p.z));
            if (dx * dx + dy * dy + dz * dz < r * r) return true;
        }
        return false;
    }
}
