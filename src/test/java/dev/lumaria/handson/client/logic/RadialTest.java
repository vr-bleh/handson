package dev.lumaria.handson.client.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class RadialTest {
    private static final boolean[] ALL_BUT_CENTRE = {false, true, true, true, true, true, true, true, true};

    private static Vector3d random(Random r, double size) {
        return new Vector3d(r.nextGaussian(), r.nextGaussian(), r.nextGaussian()).mul(size);
    }

    /** Any head, any hand, pointing any way: the grid is sound. */
    @Test
    void theGridIsSoundHoweverTheHandIsHeld() {
        Random r = new Random(1);
        for (int i = 0; i < 200_000; i++) {
            Vector3d head = random(r, 2).add(0, 1.6, 0);
            Vector3d hand = new Vector3d(head).add(random(r, 0.5));
            // Now and then exactly up, down, back at the head, or nowhere.
            Vector3d pointing = switch (r.nextInt(12)) {
                case 0 -> new Vector3d(0, 1, 0);
                case 1 -> new Vector3d(0, -1, 0);
                case 2 -> new Vector3d(head).sub(hand);
                case 3 -> new Vector3d();
                default -> random(r, 1);
            };
            RadialGeometry grid = RadialGeometry.open(head, hand, pointing);
            String where = "head " + head + " hand " + hand + " pointing " + pointing;
            for (Vector3d v : new Vector3d[] {grid.normal, grid.across, grid.up, grid.centre}) {
                assertTrue(Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z), "not a number: " + where);
            }
            assertEquals(1, grid.normal.length(), 1e-9, "normal not unit: " + where);
            assertEquals(1, grid.across.length(), 1e-9, "across not unit: " + where);
            assertEquals(1, grid.up.length(), 1e-9, "up not unit: " + where);
            assertEquals(0, grid.normal.dot(grid.across), 1e-9, "not square: " + where);
            assertEquals(0, grid.normal.dot(grid.up), 1e-9, "not square: " + where);
            assertEquals(0, grid.across.y, 1e-9, "tilted sideways: " + where);
            assertTrue(grid.normal.y >= -1e-9, "leans forward (faces down): " + grid.normal + " " + where);
            assertTrue(grid.up.y >= -1e-9, "upside down: " + where);
            Vector3d toHead = new Vector3d(head).sub(grid.centre);
            Vector3d flat = new Vector3d(toHead.x, 0, toHead.z);
            if (flat.length() > 0.05) assertTrue(grid.normal.dot(toHead) > 0, "faces away from the head: " + where);
        }
    }

    @Test
    void eachSlotIsFoundWhereItIsAndNowhereElse() {
        Random r = new Random(2);
        for (int i = 0; i < 20_000; i++) {
            Vector3d head = random(r, 2).add(0, 1.6, 0);
            Vector3d hand = new Vector3d(head).add(random(r, 0.5));
            RadialGeometry grid = RadialGeometry.open(head, hand, random(r, 1));
            for (int place = 0; place < 9; place++) {
                int found = grid.placeNear(grid.place(place), ALL_BUT_CENTRE);
                assertEquals(place == 0 ? -1 : place, found, "place " + place);
                for (int other = place + 1; other < 9; other++) {
                    // The middle of one place is never within reach of another.
                    assertTrue(grid.place(place).distance(grid.place(other)) > RadialGeometry.REACH,
                        "places " + place + " and " + other + " overlap");
                }
                // A point in a place, a little off its middle, is still in it; one well in front of the grid is not.
                Vector3d near = grid.place(place).fma(RadialGeometry.REACH * 0.7, grid.across);
                if (place != 0) assertEquals(place, grid.placeNear(near, ALL_BUT_CENTRE), "just off the middle of " + place);
                assertEquals(-1, grid.placeNear(grid.place(place).fma(0.15, grid.normal), ALL_BUT_CENTRE), "found from in front");
            }
            assertEquals(RadialGeometry.OUT, grid.centre.distance(hand), 1e-9, "not opened beyond the hand");
        }
    }

    @Test
    void oneTapPerPush() {
        TapLogic tap = new TapLogic();
        long t = 100;
        // Pushed in and held there: one tap.
        int taps = 0;
        for (double depth = 0.05; depth > -0.06; depth -= 0.005) if (tap.update(true, true, depth, t++)) taps++;
        for (int i = 0; i < 40; i++) if (tap.update(true, true, -0.06, t++)) taps++;
        assertEquals(1, taps, "held in");
        // Out and in again after the pause: a second one.
        for (double depth = -0.06; depth < 0.05; depth += 0.01) if (tap.update(true, true, depth, t++)) taps++;
        t += TapLogic.PAUSE_TICKS;
        for (double depth = 0.05; depth > -0.06; depth -= 0.01) if (tap.update(true, true, depth, t++)) taps++;
        assertEquals(2, taps, "out and in again");
        // In and out fast, inside the pause: no third.
        for (double depth = -0.06; depth < 0.05; depth += 0.02) if (tap.update(true, true, depth, t++)) taps++;
        for (double depth = 0.05; depth > -0.06; depth -= 0.02) if (tap.update(true, true, depth, t++)) taps++;
        assertEquals(2, taps, "inside the pause");
    }

    @Test
    void noTapWithoutSomethingHeldOrAnEmptySlotOrAShallowSweep() {
        TapLogic tap = new TapLogic();
        long t = 0;
        for (int i = 0; i < 200; i++) {
            double depth = Math.sin(i * 0.3) * 0.05;
            assertTrue(!tap.update(false, true, depth, t++), "tapped holding nothing");
            assertTrue(!tap.update(true, false, depth, t++), "tapped an empty slot");
            // Brushing across the front of the picture, never through it.
            assertTrue(!tap.update(true, true, -0.004 + Math.sin(i) * 0.004, t++), "tapped by brushing");
        }
    }

    /** Random hand paths: never more taps than pushes through, never two inside the pause. */
    @Test
    void fuzzTaps() {
        for (long seed = 0; seed < 2000; seed++) {
            Random r = new Random(seed);
            TapLogic tap = new TapLogic();
            double depth = 0.05;
            boolean out = true;
            int pushes = 0, taps = 0;
            long lastTap = -1000;
            for (long t = 0; t < 2000; t++) {
                depth = Math.max(-0.1, Math.min(0.1, depth + r.nextGaussian() * 0.01));
                boolean holding = r.nextInt(50) > 0, taken = r.nextInt(50) > 0;
                double seen = r.nextInt(100) == 0 ? Double.NaN : depth;
                if (holding && taken && !Double.isNaN(seen)) {
                    if (depth > -TapLogic.OUT) out = true;
                    if (depth < -TapLogic.DEPTH && out) {
                        pushes++;
                        out = false;
                    }
                } else {
                    out = true;
                }
                if (tap.update(holding, taken, seen, t)) {
                    taps++;
                    assertTrue(t - lastTap > TapLogic.PAUSE_TICKS, "seed " + seed + ": two taps " + (t - lastTap) + " ticks apart");
                    lastTap = t;
                }
            }
            assertTrue(taps <= pushes, "seed " + seed + ": " + taps + " taps from " + pushes + " pushes");
        }
    }
}
