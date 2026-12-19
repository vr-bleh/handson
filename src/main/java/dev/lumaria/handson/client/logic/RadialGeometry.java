package dev.lumaria.handson.client.logic;

import org.joml.Vector3d;

/**
 * Where the radial grid opens and where its slots are, apart from Visor and Minecraft so it can be tested on its own.
 * The grid is Visor's 98 pixel picture of a 3 by 3 grid; each place is the middle of its cell.
 */
public final class RadialGeometry {
    /** The middle of each place, in pixels of the picture: the centre, then clockwise from the top. */
    public static final int[][] CELL = {{49, 49}, {49, 13}, {85, 13}, {85, 49}, {85, 85}, {49, 85}, {13, 85}, {13, 49}, {13, 13}};
    public static final int PICTURE_SIZE = 98;
    /** Metres to a pixel of the picture. */
    public static final double PIXEL = 0.0034;
    /** How near a hand has to be to a place to be in it. */
    public static final double REACH = 0.065;
    /** How far beyond the hand it opens. */
    public static final double OUT = 0.2;

    public final Vector3d centre, across, up, normal;

    private RadialGeometry(Vector3d centre, Vector3d across, Vector3d up, Vector3d normal) {
        this.centre = centre;
        this.across = across;
        this.up = up;
        this.normal = normal;
    }

    /**
     * Opened from a hand: just beyond it along the way it points, square to that way (tilting the hand tilts the grid),
     * facing the head. It may lean back (hand pointing down) but never forward (hand pointing up): then it stands upright.
     * If it would face away from the head, it faces the head.
     */
    public static RadialGeometry open(Vector3d head, Vector3d hand, Vector3d pointing) {
        Vector3d way = new Vector3d(pointing);
        if (way.lengthSquared() < 1.0e-8) way = new Vector3d(hand).sub(head);
        if (way.lengthSquared() < 1.0e-8) way = new Vector3d(0, 0, -1);
        way.normalize();
        Vector3d centre = new Vector3d(hand).fma(OUT, way);
        Vector3d toHead = new Vector3d(head).sub(centre);
        if (toHead.lengthSquared() < 1.0e-8) toHead = new Vector3d(way).negate();
        toHead.normalize();
        Vector3d facing = new Vector3d(way).negate();
        if (facing.y < 0) facing.y = 0;
        if (facing.lengthSquared() < 0.01) facing.set(toHead);
        facing.normalize();
        if (facing.dot(toHead) < 0.2) facing.set(toHead);
        // Facing the head may itself point down (the head below the grid): upright then too, still towards the head.
        if (facing.y < 0) {
            facing.y = 0;
            if (facing.lengthSquared() < 1.0e-12) facing.set(-way.x, 0, -way.z);
            if (facing.lengthSquared() < 1.0e-12) facing.set(0, 0, 1);
            facing.normalize();
        }
        Vector3d across = new Vector3d(0, 1, 0).cross(facing);
        if (across.lengthSquared() < 1.0e-12) across.set(toHead.z, 0, -toHead.x);
        if (across.lengthSquared() < 1.0e-8) across.set(1, 0, 0);
        // Lying almost flat (facing straight up) the sideways direction came from the head instead: make it square.
        across.fma(-across.dot(facing), facing);
        if (across.lengthSquared() < 1.0e-12) across.set(1, 0, 0).fma(-facing.x, facing);
        across.normalize();
        Vector3d up = new Vector3d(facing).cross(across).normalize();
        return new RadialGeometry(centre, across, up, facing);
    }

    /** The middle of a place, in the world. */
    public Vector3d place(int index) {
        double x = (CELL[index][0] - PICTURE_SIZE / 2.0) * PIXEL, y = -(CELL[index][1] - PICTURE_SIZE / 2.0) * PIXEL;
        return new Vector3d(centre).fma(x, across).fma(y, up);
    }

    /** The place this point is in, of those that can be used, or -1. The nearest if it is near more than one. */
    public int placeNear(Vector3d point, boolean[] usable) {
        int best = -1;
        double bestDistance = REACH;
        for (int index = 0; index < 9; index++) {
            if (!usable[index]) continue;
            double distance = place(index).distance(point);
            if (distance <= bestDistance) {
                best = index;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** How far in front of the picture at that place the point is (negative: behind it, pushed through). */
    public double depth(Vector3d point, int index) {
        return new Vector3d(point).sub(place(index)).dot(normal);
    }
}
