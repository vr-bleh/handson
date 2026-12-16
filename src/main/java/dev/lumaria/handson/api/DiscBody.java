package dev.lumaria.handson.api;

import dev.lumaria.handson.HandsOn;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * A rigid, thin oval plate: it lands on its rim, topples, rolls, tips off edges and can stand
 * upright. Positions are in blocks, speeds in blocks per tick, turning in radians per tick.
 */
public final class DiscBody {
    /** What the plate can bump into: the solid box around a point, or null if the point is free. */
    public interface Solids {
        AABB at(double x, double y, double z);
    }

    /** Something round that moves on its own and shoves the plate, such as a hand. */
    public record Ball(Vector3d centre, double radius, Vector3d velocity) {}

    public static final double GRAVITY = 0.03;
    private static final double FRICTION = 0.5;
    private static final double BOUNCE = 0.3;
    /** Slower impacts than this do not bounce. */
    private static final double BOUNCE_FROM = 0.07;

    public final Vector3d position = new Vector3d();
    public final Vector3d velocity = new Vector3d();
    public final Vector3d spin = new Vector3d();
    public final Quaterniond orientation = new Quaterniond();

    /** Half width, half height (across the face) and half thickness. */
    public final double halfWidth, halfHeight, halfThickness;
    private final Vector3d[] points;
    private final Vector3d inverseInertia;
    private boolean touching;

    public DiscBody(double halfWidth, double halfHeight, double halfThickness) {
        this.halfWidth = halfWidth;
        this.halfHeight = halfHeight;
        this.halfThickness = halfThickness;
        inverseInertia = new Vector3d(
            4 / (halfHeight * halfHeight),
            4 / (halfWidth * halfWidth),
            4 / (halfWidth * halfWidth + halfHeight * halfHeight));
        // Points that can touch things: both faces, around the rim and on rings inside it.
        List<Vector3d> found = new ArrayList<>();
        for (double face : new double[] {-halfThickness, halfThickness}) {
            found.add(new Vector3d(0, 0, face));
            ring(found, 1.0, 32, face);
            ring(found, 0.66, 16, face);
            ring(found, 0.33, 8, face);
        }
        points = found.toArray(Vector3d[]::new);
    }

    private void ring(List<Vector3d> into, double size, int count, double face) {
        for (int i = 0; i < count; i++) {
            double angle = Math.PI * 2 * i / count;
            into.add(new Vector3d(Math.cos(angle) * halfWidth * size, Math.sin(angle) * halfHeight * size, face));
        }
    }

    /** A music disc: an oval the size of its item. */
    public static DiscBody disc() {
        float size = HandsOn.DISC_SIZE;
        return new DiscBody(size * 15 / 32, size * 10 / 32, size * 0.04);
    }

    /** Whether anything was touched during the last step. */
    public boolean touching() {
        return touching;
    }

    private static final class Contact {
        Vector3d arm, normal, friction = new Vector3d();
        /** How fast the thing touched is itself moving. */
        Vector3d moving = new Vector3d();
        double depth, target, push;
    }

    /** Move on by one tick. */
    public void step(Solids solids, double gravity) {
        step(solids, gravity, List.of());
    }

    public void step(Solids solids, double gravity, List<Ball> balls) {
        step(solids, gravity, balls, List.of());
    }

    /** {@code others} are plates it must not pass through; each of them minds this one in turn. */
    public void step(Solids solids, double gravity, List<Ball> balls, List<DiscBody> others) {
        touching = false;
        double reach = velocity.length() + spin.length() * halfWidth + gravity;
        for (Ball ball : balls) reach = Math.max(reach, ball.velocity().length());
        for (DiscBody other : others) reach = Math.max(reach, other.velocity.length());
        int slices = (int) Math.max(8, Math.min(48, Math.ceil(reach / 0.02)));
        double dt = 1.0 / slices;
        Vector3d[] previous = new Vector3d[points.length];
        for (int slice = 0; slice < slices; slice++) {
            for (int i = 0; i < points.length; i++) previous[i] = world(points[i]);
            velocity.y -= gravity * dt;
            position.fma(dt, velocity);
            double turn = spin.length() * dt;
            if (turn > 1.0e-9) {
                Vector3d axis = new Vector3d(spin).normalize();
                orientation.premul(new Quaterniond().fromAxisAngleRad(axis.x, axis.y, axis.z, turn)).normalize();
            }
            // Balls are where they were at this moment of the tick, so a fast swipe does not skip past.
            double behind = 1 - (slice + 1) * dt;
            collide(solids, previous, balls, others, behind);
        }
        velocity.mul(0.99);
        spin.mul(touching ? 0.96 : 0.99);
    }

    private Vector3d world(Vector3d local) {
        return orientation.transform(local, new Vector3d()).add(position);
    }

    /** The point of the plate closest to a point in the world. */
    public Vector3d nearest(Vector3d to) {
        Vector3d local = orientation.transformInverse(to.sub(position, new Vector3d()));
        double out = Math.sqrt(Math.pow(local.x / halfWidth, 2) + Math.pow(local.y / halfHeight, 2));
        if (out > 1) {
            local.x /= out;
            local.y /= out;
        }
        local.z = Math.max(-halfThickness, Math.min(halfThickness, local.z));
        return world(local);
    }

    /** How close counts as touching another plate. Plates are so thin that a margin is needed. */
    private static final double SKIN = 0.012;

    private void against(DiscBody other, double behind, List<Contact> contacts) {
        if (position.distance(other.position) > halfWidth + other.halfWidth + SKIN) return;
        Vector3d centre = new Vector3d(other.position).fma(-behind, other.velocity);
        Vector3d face = other.orientation.transform(new Vector3d(0, 0, 1));
        // Which side of it this plate is on.
        if (face.dot(position.sub(centre, new Vector3d())) < 0) face.negate();
        double reach = other.halfThickness + SKIN;
        for (Vector3d local : points) {
            Vector3d point = world(local);
            Vector3d there = other.orientation.transformInverse(point.sub(centre, new Vector3d()));
            if (Math.pow(there.x / other.halfWidth, 2) + Math.pow(there.y / other.halfHeight, 2) > 1) continue;
            double out = point.sub(centre, new Vector3d()).dot(face);
            if (out >= reach || out < -reach) continue;
            Contact contact = new Contact();
            contact.normal = face;
            // Only half each: the other plate moves away too.
            contact.depth = Math.min((reach - out) * 0.5, 0.02);
            contact.arm = point.sub(position, new Vector3d());
            contact.moving = new Vector3d(other.velocity);
            contact.target = other.velocity.dot(face);
            contacts.add(contact);
        }
    }

    private void collide(Solids solids, Vector3d[] previous, List<Ball> balls, List<DiscBody> others, double behind) {
        List<Contact> contacts = new ArrayList<>();
        for (int i = 0; i < points.length; i++) {
            Vector3d point = world(points[i]);
            AABB box = solids.at(point.x, point.y, point.z);
            if (box == null) continue;
            Contact contact = exit(solids, box, point, previous[i]);
            contact.arm = point.sub(position, new Vector3d());
            double closing = speedAt(contact.arm).dot(contact.normal);
            contact.target = closing < -BOUNCE_FROM ? -BOUNCE * closing : 0;
            contacts.add(contact);
        }
        for (DiscBody other : others) against(other, behind, contacts);
        for (Ball ball : balls) {
            Vector3d centre = new Vector3d(ball.centre()).fma(-behind, ball.velocity());
            Vector3d point = nearest(centre);
            double distance = point.distance(centre);
            if (distance >= ball.radius()) continue;
            Contact contact = new Contact();
            if (distance > 1.0e-6) {
                contact.normal = point.sub(centre, new Vector3d()).div(distance);
            } else {
                contact.normal = orientation.transform(new Vector3d(0, 0, 1));
                if (contact.normal.dot(position.sub(centre, new Vector3d())) < 0) contact.normal.negate();
            }
            contact.depth = Math.min(ball.radius() - distance, 0.05);
            contact.arm = point.sub(position, new Vector3d());
            contact.moving = ball.velocity();
            contact.target = ball.velocity().dot(contact.normal);
            contacts.add(contact);
        }
        if (contacts.isEmpty()) return;
        touching = true;

        for (int round = 0; round < 8; round++) {
            for (Contact c : contacts) {
                // Stop it moving further in.
                double along = speedAt(c.arm).dot(c.normal);
                double push = Math.max(0, c.push + (c.target - along) / weight(c.arm, c.normal));
                impulse(c.arm, new Vector3d(c.normal).mul(push - c.push));
                c.push = push;
                // And drag against sliding, no harder than it is pressed.
                Vector3d sliding = speedAt(c.arm).sub(c.moving);
                sliding.fma(-sliding.dot(c.normal), c.normal);
                double slide = sliding.length();
                if (slide < 1.0e-9) continue;
                Vector3d way = sliding.div(slide);
                Vector3d total = new Vector3d(c.friction).fma(-slide / weight(c.arm, way), way);
                double limit = FRICTION * c.push;
                if (total.length() > limit) total.normalize(limit);
                impulse(c.arm, total.sub(c.friction, new Vector3d()));
                c.friction = total;
            }
        }

        // Lift it back out of whatever it sank into.
        Vector3d least = new Vector3d(), most = new Vector3d();
        for (Contact c : contacts) {
            Vector3d out = new Vector3d(c.normal).mul(Math.max(0, c.depth - 0.002) * 0.8);
            least.min(out);
            most.max(out);
        }
        position.add(least).add(most);
    }

    /** Which face of the box the point came in through, and how far in it is. */
    private Contact exit(Solids solids, AABB box, Vector3d point, Vector3d before) {
        double[] depths = {
            box.maxY - point.y, point.y - box.minY, box.maxX - point.x,
            point.x - box.minX, box.maxZ - point.z, point.z - box.minZ};
        boolean[] cameFrom = {
            before.y >= box.maxY, before.y <= box.minY, before.x >= box.maxX,
            before.x <= box.minX, before.z >= box.maxZ, before.z <= box.minZ};
        Vector3d[] normals = {
            new Vector3d(0, 1, 0), new Vector3d(0, -1, 0), new Vector3d(1, 0, 0),
            new Vector3d(-1, 0, 0), new Vector3d(0, 0, 1), new Vector3d(0, 0, -1)};
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < 6; i++) {
            Vector3d beyond = new Vector3d(point).fma(depths[i] + 0.001, normals[i]);
            // A face with more solid behind it is a seam between blocks, not a way out.
            if (solids.at(beyond.x, beyond.y, beyond.z) != null) continue;
            double score = depths[i] + (cameFrom[i] ? 0 : 10);
            if (score < bestScore) {
                best = i;
                bestScore = score;
            }
        }
        Contact contact = new Contact();
        contact.normal = normals[Math.max(best, 0)];
        contact.depth = Math.min(depths[Math.max(best, 0)], 0.1);
        return contact;
    }

    private Vector3d speedAt(Vector3d arm) {
        return spin.cross(arm, new Vector3d()).add(velocity);
    }

    private Vector3d turnFor(Vector3d twist) {
        Vector3d local = orientation.transformInverse(twist, new Vector3d());
        return orientation.transform(local.mul(inverseInertia));
    }

    private double weight(Vector3d arm, Vector3d way) {
        return 1 + way.dot(turnFor(arm.cross(way, new Vector3d())).cross(arm));
    }

    private void impulse(Vector3d arm, Vector3d push) {
        velocity.add(push);
        spin.add(turnFor(arm.cross(push, new Vector3d())));
    }

    /**
     * Help with standing it up: a hand cannot hold an angle to a few degrees, so a plate let go
     * of gently and nearly upright is made exactly upright.
     */
    public boolean standIfNearlyUpright() {
        if (velocity.length() > 0.1 || spin.length() > 0.25) return false;
        Vector3d face = orientation.transform(new Vector3d(0, 0, 1));
        if (Math.abs(face.y) > Math.sin(Math.toRadians(16))) return false;
        Vector3d level = new Vector3d(face.x, 0, face.z).normalize();
        orientation.premul(new Quaterniond().rotationTo(face, level));
        Vector3d long_ = orientation.transform(new Vector3d(1, 0, 0));
        if (Math.abs(long_.y) < Math.sin(Math.toRadians(30))) {
            Vector3d flat = new Vector3d(long_.x, 0, long_.z).normalize();
            orientation.premul(new Quaterniond().rotationTo(long_, flat));
        }
        orientation.normalize();
        velocity.zero();
        spin.zero();
        return true;
    }
}
