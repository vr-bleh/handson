package dev.lumaria.handson;

import net.minecraft.world.phys.Vec3;

/**
 * When pressing a hand into something may push you, and how far. Kept apart from the code that moves you so it
 * can be tested. The aims: a deliberate shove sends you off, but brushing a wall while walking does not, and
 * dragging your hands along a wall cannot climb it.
 */
public final class PushRules {
    /** How far, in blocks, one hand can push you in total before you next stand on something. */
    public static final double BUDGET = 0.9;
    /** Pressing less than this deep is just touching. */
    public static final double DEADZONE = 0.02;
    /** A surface this flat on top counts as something to push down on. */
    private static final double TOP = 0.7;

    private PushRules() {}

    /**
     * How far to move away from the surface this tick, 0 for none.
     * @param normal   which way the surface faces (away from it)
     * @param depth    how far the controller is past the surface
     * @param budget   what is left of this hand's push
     */
    public static double allowed(boolean onGround, Vec3 normal, double depth, double budget) {
        if (budget <= 0 || depth <= DEADZONE) return 0;
        // With your feet down they do the holding: walking into a wall, or leaning on one, is not a push.
        // Pressing down on a top surface still lifts you.
        if (onGround && normal.y < TOP) return 0;
        return Math.min(depth - DEADZONE, budget);
    }

    /** Whether the budget starts again: when there is something solid to stand or hang on, or water. */
    public static boolean refills(boolean standing, boolean inWater, boolean onLadder, boolean holdingHandle, boolean flying) {
        return standing || inWater || onLadder || holdingHandle || flying;
    }
}
