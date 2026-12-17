package dev.lumaria.handson;

import net.minecraft.world.phys.Vec3;

/**
 * When pressing a hand into something may push you, and how far. Kept apart from the code that moves you so it
 * can be tested. The aims: a deliberate shove sends you off, but brushing a wall while walking does not, and
 * dragging your hands along a wall cannot climb it.
 */
public final class PushRules {
    /** How far, in blocks, one hand can push you in total before you next stand on something. */
    public static final double BUDGET = 1.2;
    /** How far up the hands can pull you on holds before they slip, until you rest. */
    public static final double CLIMB = 2.0;
    /** Rest regained per tick, per hand holding on, while hanging still. */
    public static final double REST = 0.1;
    /** Rest regained per tick with your feet on something, held on or not. */
    public static final double FEET = 0.3;
    /** Rest regained per tick with the hands free in the air. */
    public static final double FREE = 0.04;
    /** Ticks of standing on something before it counts as standing: brushing steps does not refill. */
    public static final int SETTLED = 4;

    private PushRules() {}

    /** How far to move away from the surface this tick: as far as the hand is pressed in, while there is budget. */
    public static double allowed(double depth, double budget) {
        return budget <= 0 || depth <= 0 ? 0 : Math.min(depth, budget);
    }

    /** The climbing stamina after this tick: spent going up, regained on your feet, hanging still, or letting go. */
    public static double climbed(double before, double rose, int hands, boolean still, boolean onFeet) {
        double now = before + Math.max(0, rose);
        if (onFeet) now -= FEET;
        else if (hands == 0) now -= FREE;
        else if (still) now -= REST * hands;
        return Math.max(0, now);
    }

    /** Whether the hands have given out. */
    public static boolean slips(double climbed) {
        return climbed > CLIMB;
    }

    /** Whether the budget starts again: when there is something solid to stand or hang on, or water. */
    public static boolean refills(int standingTicks, boolean inWater, boolean onLadder, boolean holdingHandle, boolean flying) {
        return standingTicks >= SETTLED || inWater || onLadder || holdingHandle || flying;
    }

    /**
     * A push adds only what the body is not already doing in its direction. Replacing the velocity outright held
     * a falling body still in the air whenever a hand rested on a wall.
     */
    public static Vec3 pushed(Vec3 current, Vec3 push) {
        double strength = push.length();
        if (strength < 1.0e-6) return current;
        Vec3 way = push.scale(1 / strength);
        double along = current.dot(way);
        return strength > along ? current.add(way.scale(strength - along)) : current;
    }
}
