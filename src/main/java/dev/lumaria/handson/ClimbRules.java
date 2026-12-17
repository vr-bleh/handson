package dev.lumaria.handson;

/** The climbing stamina rules, kept apart from the code that moves you so they can be tested. */
public final class ClimbRules {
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

    private ClimbRules() {}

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
}
