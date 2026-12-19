package dev.lumaria.handson.api;

import dev.lumaria.handson.Profile;
import dev.lumaria.handson.HandsOn;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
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

        /**
         * Whether anything solid may be within this of the point. A plate flying through open air need not test each
         * of its points against the world; false means certainly not. The default always says it may.
         */
        default boolean near(double x, double y, double z, double radius) {
            return true;
        }
    }

    /** A rod with rounded ends that moves on its own and shoves plates: a hand, or a length of arm. */
    public record Ball(Vector3d a, Vector3d b, double radius, Vector3d velocity) {
        public Ball(Vector3d centre, double radius, Vector3d velocity) {
            this(centre, centre, radius, velocity);
        }

        public Vector3d centre() {
            return new Vector3d(a).add(b).mul(0.5);
        }
    }

    public static final double GRAVITY = 0.03;
    private static final double FRICTION = 0.35;
    /** How much speed two plates keep when they knock together. */
    private static final double CLACK = 0.6;
    private static final double BOUNCE = 0.3;
    /** Slower impacts than this do not bounce. */
    private static final double BOUNCE_FROM = 0.07;

    public final Vector3d position = new Vector3d();
    public final Vector3d velocity = new Vector3d();
    public final Vector3d spin = new Vector3d();
    public final Quaterniond orientation = new Quaterniond();

    /** Half width, half height (across the face) and half thickness. */
    public final double halfWidth, halfHeight, halfThickness;
    /** Square-cornered instead of oval: for blocks and tools. */
    public final boolean boxy;
    private final Vector3d[] points;
    private final Vector3d inverseInertia;
    private boolean touching;
    /** Moved by something else (a hand): it pushes but is not pushed, and does not fall. */
    public boolean fixed;
    /** How hard it falls, in blocks per tick per tick. */
    public double gravity = GRAVITY;
    /** Limbs and other movers that can touch it. */
    public final List<Ball> limbs = new ArrayList<>();
    /** Set when another plate that was moving ran into it. */
    public boolean bumped;
    /** How much of its speed it keeps from one tick to the next: less where it is held back (inside a shelf). */
    public double drag = 0.99;

    public DiscBody(double halfWidth, double halfHeight, double halfThickness) {
        this(halfWidth, halfHeight, halfThickness, false);
    }

    public DiscBody(double halfWidth, double halfHeight, double halfThickness, boolean boxy) {
        this.boxy = boxy;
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
            if (boxy) {
                // A box needs its outline and a few inside, not a dense oval: fewer points, so much cheaper to simulate.
                ring(found, 1.0, 16, face);
                ring(found, 0.5, 8, face);
            } else {
                ring(found, 1.0, 32, face);
                ring(found, 0.66, 16, face);
                ring(found, 0.33, 8, face);
            }
        }
        points = found.toArray(Vector3d[]::new);
    }

    private void ring(List<Vector3d> into, double size, int count, double face) {
        if (boxy) {
            // Around the outline of the rectangle, corners included, instead of an oval.
            int per = count / 4;
            for (int side = 0; side < 4; side++) {
                for (int i = 0; i < per; i++) {
                    double t = -1 + 2.0 * i / per;
                    double x = side == 0 ? t : side == 1 ? 1 : side == 2 ? -t : -1;
                    double y = side == 0 ? -1 : side == 1 ? t : side == 2 ? 1 : -t;
                    into.add(new Vector3d(x * halfWidth * size, y * halfHeight * size, face));
                }
            }
            return;
        }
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
        /** What is pushed, and the plate it pushes against, or null for the world and limbs. */
        DiscBody body, other;
        Vector3d arm, otherArm, normal, friction = new Vector3d();
        /** How fast a limb touched is itself moving. */
        Vector3d moving = new Vector3d();
        double depth, target, push;
        /** A hand or arm, not a block or another plate. */
        boolean limb;
    }

    /** Move on by one tick. */
    public void step(Solids solids, double gravity) {
        step(solids, gravity, List.of());
    }

    public void step(Solids solids, double gravity, List<Ball> balls) {
        this.gravity = gravity;
        limbs.clear();
        limbs.addAll(balls);
        simulate(List.of(this), solids);
    }

    /**
     * Move several plates on by one tick, each pushing the others with its weight. They are first split into groups that
     * cannot reach each other this tick, and each group is moved on its own: plates far apart are not compared with each
     * other at every step, and a fast one somewhere does not make every other plate in the world take small steps too.
     */
    public static void simulate(List<DiscBody> bodies, Solids solids) {
        if (bodies.size() <= 2) {
            simulateTogether(bodies, solids);
            return;
        }
        for (DiscBody body : bodies) {
            body.touching = false;
            body.bumped = false;
        }
        int n = bodies.size();
        double[] reach = new double[n];
        for (int i = 0; i < n; i++) {
            DiscBody body = bodies.get(i);
            double r = body.velocity.length() + body.spin.length() * body.halfWidth + body.gravity;
            for (Ball limb : body.limbs) r = Math.max(r, limb.velocity().length());
            reach[i] = body.halfWidth + r;
        }
        // Which group each is in, found through a grid of one-block cells.
        int[] group = new int[n];
        for (int i = 0; i < n; i++) group[i] = i;
        java.util.Map<Long, List<Integer>> cells = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            Vector3d p = bodies.get(i).position;
            long key = cellKey((int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z));
            cells.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
        }
        for (int i = 0; i < n; i++) {
            Vector3d p = bodies.get(i).position;
            int cx = (int) Math.floor(p.x), cy = (int) Math.floor(p.y), cz = (int) Math.floor(p.z);
            int span = (int) Math.ceil(reach[i] * 2 + 0.1);
            for (int dx = -span; dx <= span; dx++) for (int dy = -span; dy <= span; dy++) for (int dz = -span; dz <= span; dz++) {
                List<Integer> there = cells.get(cellKey(cx + dx, cy + dy, cz + dz));
                if (there == null) continue;
                for (int j : there) {
                    if (j <= i) continue;
                    double limit = reach[i] + reach[j] + SKIN + 0.05;
                    if (p.distanceSquared(bodies.get(j).position) <= limit * limit) join(group, i, j);
                }
            }
        }
        java.util.Map<Integer, List<DiscBody>> islands = new java.util.LinkedHashMap<>();
        for (int i = 0; i < n; i++) islands.computeIfAbsent(root(group, i), k -> new ArrayList<>()).add(bodies.get(i));
        Profile.count("physics.islands", islands.size());
        for (List<DiscBody> island : islands.values()) {
            // A group of only held or otherwise fixed things has nothing to move.
            boolean anyLoose = false;
            for (DiscBody body : island) anyLoose |= !body.fixed;
            if (anyLoose) simulateTogether(island, solids);
        }
    }

    private static long cellKey(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }

    private static int root(int[] group, int i) {
        while (group[i] != i) {
            group[i] = group[group[i]];
            i = group[i];
        }
        return i;
    }

    private static void join(int[] group, int a, int b) {
        int ra = root(group, a), rb = root(group, b);
        if (ra != rb) group[ra] = rb;
    }

    private static void simulateTogether(List<DiscBody> bodies, Solids solids) {
        double reach = 0;
        for (DiscBody body : bodies) {
            body.touching = false;
            body.bumped = false;
            reach = Math.max(reach, body.velocity.length() + body.spin.length() * body.halfWidth + body.gravity);
            for (Ball limb : body.limbs) reach = Math.max(reach, limb.velocity().length());
        }
        // At least twelve steps a tick: with fewer, a disc stood on its rim slowly tipped over.
        int slices = (int) Math.max(12, Math.min(48, Math.ceil(reach / 0.015)));
        double dt = 1.0 / slices;
        // A carried plate is given where it ends up: start it where it began the tick.
        for (DiscBody body : bodies) if (body.fixed) body.position.sub(body.velocity);
        Vector3d[][] previous = new Vector3d[bodies.size()][];

        for (int slice = 0; slice < slices; slice++) {
            for (int b = 0; b < bodies.size(); b++) {
                DiscBody body = bodies.get(b);
                if (body.fixed) {
                    body.position.fma(dt, body.velocity);
                    continue;
                }
                if (previous[b] == null) previous[b] = new Vector3d[body.points.length];
                for (int i = 0; i < body.points.length; i++) previous[b][i] = body.world(body.points[i]);
                body.velocity.y -= body.gravity * dt;
                body.position.fma(dt, body.velocity);
                double turn = body.spin.length() * dt;
                if (turn > 1.0e-9) {
                    Vector3d axis = new Vector3d(body.spin).normalize();
                    body.orientation.premul(new Quaterniond().fromAxisAngleRad(axis.x, axis.y, axis.z, turn)).normalize();
                }
            }
            // Limbs are where they were at this moment of the tick, so a fast swipe does not skip past.
            double behind = 1 - (slice + 1) * dt;
            long found = Profile.start();
            List<Contact> contacts = new ArrayList<>();
            for (int b = 0; b < bodies.size(); b++) {
                DiscBody body = bodies.get(b);
                if (body.fixed) continue;
                body.againstWorld(solids, previous[b], contacts);
                body.againstLimbs(behind, contacts);
                for (int o = 0; o < bodies.size(); o++) {
                    if (o != b) body.against(bodies.get(o), previous[b], contacts);
                }
            }
            Profile.end("disc.find", found);
            long solving = Profile.start();
            solve(contacts);
            Profile.end("disc.solve", solving);
            Profile.count("disc.contacts", contacts.size());
        }
        for (DiscBody body : bodies) {
            if (body.fixed) continue;
            body.velocity.mul(body.drag);
            body.spin.mul(body.touching ? Math.min(0.96, body.drag) : 0.99);
        }
    }

    private static void solve(List<Contact> contacts) {
        for (Contact c : contacts) {
            c.body.touching = true;
            // A hand pushing it into a wall: the wall wins. Otherwise the hand drives it deeper and the wall throws it out.
            if (c.other == null && c.moving.lengthSquared() > 0) {
                for (Contact w : contacts) {
                    if (w.body == c.body && w.other == null && w.moving.lengthSquared() == 0 && w.normal.dot(c.normal) < -0.5) {
                        c.moving.zero();
                        break;
                    }
                }
            }
            double closing = relative(c).dot(c.normal);
            // Bounce off the world; between plates and limbs just stop going further in.
            if (c.other != null) c.target = closing < -0.03 ? -CLACK * closing : 0;
            else if (c.moving.lengthSquared() == 0) c.target = closing < -BOUNCE_FROM ? -BOUNCE * closing : 0;
            else c.target = c.moving.dot(c.normal);
            if (c.other != null && closing < -0.02) {
                c.other.bumped = true;
                c.body.bumped = true;
            }
        }
        for (int round = 0; round < 8; round++) {
            for (Contact c : contacts) {
                double along = c.other == null ? c.body.speedAt(c.arm).dot(c.normal) : relative(c).dot(c.normal);
                double push = Math.max(0, c.push + (c.target - along) / weight(c, c.normal));
                apply(c, new Vector3d(c.normal).mul(push - c.push));
                c.push = push;
                // And drag against sliding, no harder than it is pressed.
                Vector3d sliding = relative(c);
                sliding.fma(-sliding.dot(c.normal), c.normal);
                double slide = sliding.length();
                if (slide < 1.0e-9) continue;
                Vector3d way = sliding.div(slide);
                Vector3d total = new Vector3d(c.friction).fma(-slide / weight(c, way), way);
                double limit = FRICTION * c.push;
                if (total.length() > limit) total.normalize(limit);
                apply(c, total.sub(c.friction, new Vector3d()));
                c.friction = total;
            }
        }
        // A hand pressing it into a wall does not get to lift it out of the wall (the two lifts would only cancel and leave it
        // sunk in the wall): the wall's lift stands, the hand's is dropped.
        for (Contact c : contacts) {
            if (!c.limb) continue;
            for (Contact w : contacts) {
                if (w.body == c.body && w.other == null && !w.limb && w.normal.dot(c.normal) < -0.5) {
                    c.depth = 0;
                    break;
                }
            }
        }
        // Lift each back out of whatever it sank into.
        Map<DiscBody, Vector3d[]> out = new HashMap<>();
        for (Contact c : contacts) {
            boolean shared = c.other != null && !c.other.fixed;
            // Never more than a couple of centimetres at a time: deep in something it is eased out, not thrown out.
            Vector3d lift = new Vector3d(c.normal).mul(Math.min(0.02, Math.max(0, c.depth - 0.002) * (shared ? 0.4 : 0.8)));
            Vector3d[] range = out.computeIfAbsent(c.body, key -> new Vector3d[] {new Vector3d(), new Vector3d()});
            range[0].min(lift);
            range[1].max(lift);
        }
        out.forEach((body, range) -> body.position.add(range[0]).add(range[1]));
    }

    /** How fast the two touching points are closing on each other. */
    private static Vector3d relative(Contact c) {
        Vector3d mine = c.body.speedAt(c.arm);
        return mine.sub(c.other == null ? c.moving : c.other.speedAt(c.otherArm));
    }

    private static double weight(Contact c, Vector3d way) {
        double sum = c.body.give(c.arm, way);
        if (c.other != null && !c.other.fixed) sum += c.other.give(c.otherArm, way);
        return sum;
    }

    private static void apply(Contact c, Vector3d push) {
        c.body.impulse(c.arm, push);
        if (c.other != null && !c.other.fixed) c.other.impulse(c.otherArm, push.negate(new Vector3d()));
    }

    private Contact contact(Vector3d point, Vector3d normal, double depth) {
        Contact contact = new Contact();
        contact.body = this;
        contact.arm = point.sub(position, new Vector3d());
        contact.normal = normal;
        contact.depth = depth;
        return contact;
    }

    private void againstWorld(Solids solids, Vector3d[] previous, List<Contact> contacts) {
        if (!solids.near(position.x, position.y, position.z, Math.max(halfWidth, halfHeight) + 0.1)) return;
        for (int i = 0; i < points.length; i++) {
            Vector3d point = world(points[i]);
            AABB box = solids.at(point.x, point.y, point.z);
            if (box == null) continue;
            Contact contact = exit(solids, box, point, previous[i]);
            contact.body = this;
            contact.arm = point.sub(position, new Vector3d());
            contacts.add(contact);
        }
    }

    private void againstLimbs(double behind, List<Contact> contacts) {
        for (Ball limb : limbs) {
            Vector3d a = new Vector3d(limb.a()).fma(-behind, limb.velocity());
            Vector3d b = new Vector3d(limb.b()).fma(-behind, limb.velocity());
            // Closest points of the plate and the rod, by going back and forth between them.
            Vector3d on = new Vector3d(a).add(b).mul(0.5);
            Vector3d point = null;
            for (int i = 0; i < 4; i++) {
                point = nearest(on);
                on = onSegment(a, b, point);
            }
            double distance = point.distance(on);
            if (distance >= limb.radius()) continue;
            Vector3d normal;
            if (distance > 1.0e-6) {
                normal = point.sub(on, new Vector3d()).div(distance);
            } else if (boxy) {
                // The middle of the hand is inside the box: out by the nearest face, not along the thin axis of a plate.
                Vector3d local = orientation.transformInverse(on.sub(position, new Vector3d()), new Vector3d());
                double px = halfWidth - Math.abs(local.x), py = halfHeight - Math.abs(local.y), pz = halfThickness - Math.abs(local.z);
                Vector3d axis = px <= py && px <= pz ? new Vector3d(Math.signum(local.x == 0 ? 1 : local.x), 0, 0)
                    : py <= pz ? new Vector3d(0, Math.signum(local.y == 0 ? 1 : local.y), 0)
                    : new Vector3d(0, 0, Math.signum(local.z == 0 ? 1 : local.z));
                // The hand is on that face's side of the middle, so the box is pushed the other way, away from the hand.
                normal = orientation.transform(axis.negate());
            } else {
                normal = orientation.transform(new Vector3d(0, 0, 1));
                if (normal.dot(position.sub(on, new Vector3d())) < 0) normal.negate();
            }
            Contact contact = contact(point, normal, Math.min(limb.radius() - distance, 0.05));
            contact.limb = true;
            contact.moving = new Vector3d(limb.velocity());
            contacts.add(contact);
        }
    }

    private static Vector3d onSegment(Vector3d a, Vector3d b, Vector3d p) {
        Vector3d along = b.sub(a, new Vector3d());
        double length = along.lengthSquared();
        double t = length < 1.0e-9 ? 0 : Math.max(0, Math.min(1, p.sub(a, new Vector3d()).dot(along) / length));
        return along.mul(t).add(a);
    }

    /** How close counts as touching another plate. Plates are so thin that a margin is needed. */
    private static final double SKIN = 0.012;

    private void against(DiscBody other, Vector3d[] previous, List<Contact> contacts) {
        if (position.distance(other.position) > halfWidth + other.halfWidth + SKIN) return;
        Vector3d face = other.orientation.transform(new Vector3d(0, 0, 1));
        // Which side of it this plate is on.
        if (face.dot(position.sub(other.position, new Vector3d())) < 0) face.negate();
        double reach = other.halfThickness + SKIN;
        for (int i = 0; i < points.length; i++) {
            Vector3d point = world(points[i]);
            Vector3d from = point.sub(other.position, new Vector3d());
            Vector3d there = other.orientation.transformInverse(from, new Vector3d());
            double across = other.boxy ? Math.max(Math.abs(there.x) / other.halfWidth, Math.abs(there.y) / other.halfHeight)
                : Math.sqrt(Math.pow(there.x / other.halfWidth, 2) + Math.pow(there.y / other.halfHeight, 2));
            if (across > 1) continue;
            double out = from.dot(face);
            if (out >= reach || out < -reach) continue;
            // Out by the way that is shortest: off its face, or back past its edge. Two lying flat
            // meet edge to edge and push each other along, not up.
            double depth = reach - out;
            Vector3d normal = new Vector3d(face);
            double rim = (1 - across) * other.halfHeight + 0.004;
            // Only for a point that came in from the side, already level with the other plate. One that
            // came down onto it near the edge must still be held up, or it slips through.
            boolean sideways = previous[i].sub(other.position, new Vector3d()).dot(face) < reach * 0.6;
            if (sideways && rim < depth) {
                depth = rim;
                normal = other.orientation.transform(other.boxy
                    ? (Math.abs(there.x) / other.halfWidth > Math.abs(there.y) / other.halfHeight
                        ? new Vector3d(Math.signum(there.x), 0, 0) : new Vector3d(0, Math.signum(there.y), 0))
                    : new Vector3d(there.x / (other.halfWidth * other.halfWidth), there.y / (other.halfHeight * other.halfHeight), 0));
                if (normal.lengthSquared() < 1.0e-9) continue;
                normal.normalize();
            }
            Contact contact = contact(point, normal, Math.min(depth, 0.02));
            contact.other = other;
            contact.otherArm = point.sub(other.position, new Vector3d());
            contacts.add(contact);
        }
    }

    /** Whether a ball or rod is touching the plate, or about to. */
    public boolean reachedBy(Ball limb) {
        Vector3d on = new Vector3d(limb.a()).add(limb.b()).mul(0.5);
        Vector3d point = null;
        for (int i = 0; i < 4; i++) {
            point = nearest(on);
            on = onSegment(limb.a(), limb.b(), point);
        }
        return point.distance(on) < limb.radius() + limb.velocity().length();
    }

    /** The point of the plate closest to a point in the world. */
    public Vector3d nearest(Vector3d to) {
        Vector3d local = orientation.transformInverse(to.sub(position, new Vector3d()));
        if (boxy) {
            local.x = Math.max(-halfWidth, Math.min(halfWidth, local.x));
            local.y = Math.max(-halfHeight, Math.min(halfHeight, local.y));
        } else {
            double out = Math.sqrt(Math.pow(local.x / halfWidth, 2) + Math.pow(local.y / halfHeight, 2));
            if (out > 1) {
                local.x /= out;
                local.y /= out;
            }
        }
        local.z = Math.max(-halfThickness, Math.min(halfThickness, local.z));
        return world(local);
    }

    private Vector3d world(Vector3d local) {
        return orientation.transform(local, new Vector3d()).add(position);
    }

    /** Which face of the box the point came in through, and how far in it is. */
    private Contact exit(Solids solids, AABB box, Vector3d point, Vector3d before) {
        double[] depths = {
            box.maxY - point.y, point.y - box.minY, box.maxX - point.x,
            point.x - box.minX, box.maxZ - point.z, point.z - box.minZ};
        // The way out is the side it came from, or the side the middle of the body is on: a point that has gone more than
        // half way through a thin wall (a post of a shelf) would otherwise take the far side and the whole body with it.
        boolean[] cameFrom = {
            before.y >= box.maxY || position.y >= box.maxY, before.y <= box.minY || position.y <= box.minY,
            before.x >= box.maxX || position.x >= box.maxX, before.x <= box.minX || position.x <= box.minX,
            before.z >= box.maxZ || position.z >= box.maxZ, before.z <= box.minZ || position.z <= box.minZ};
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
        if (best < 0 || bestScore >= 10) {
            // No open face on the side it came from: a point pushed into the corner where a wall stands on the floor
            // (the floor's top is under the wall, the wall's side is past the floor's end). Any single face then leads
            // down through the floor or away through the wall, and taking one sank things into the floor by the corner.
            // Out the way it came instead, or towards the middle of the body.
            Vector3d back = new Vector3d(before).sub(point);
            if (back.lengthSquared() < 1.0e-8 || solids.at(before.x, before.y, before.z) != null) back = new Vector3d(position).sub(point);
            if (back.lengthSquared() > 1.0e-8) {
                contact.normal = back.normalize();
                double out = 0;
                // How far along that way the point is still in something solid.
                while (out < 0.1 && solids.at(point.x + contact.normal.x * out, point.y + contact.normal.y * out,
                        point.z + contact.normal.z * out) != null) {
                    out += 0.005;
                }
                contact.depth = Math.min(out, 0.1);
                return contact;
            }
        }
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

    /** How much the point at {@code arm} gives way to a push: more means lighter. */
    private double give(Vector3d arm, Vector3d way) {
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
