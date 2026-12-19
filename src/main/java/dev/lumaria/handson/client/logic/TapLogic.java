package dev.lumaria.handson.client.logic;

/**
 * A tap on a radial slot: a hand holding something pushes it through the picture of a taken slot. One tap per push: the
 * hand has to come back out before another counts, and there is a pause between taps.
 */
public final class TapLogic {
    /** How far through the picture the hand has to go. */
    public static final double DEPTH = 0.025;
    /** How far back out it has to come before another push counts. */
    public static final double OUT = 0.01;
    public static final int PAUSE_TICKS = 20;

    private boolean pushed;
    private long last = -1000;

    /**
     * Once a tick. True when a tap happens now.
     *
     * @param depth how far in front of the slot's picture the hand is (negative: through it); NaN if not at a slot
     */
    public boolean update(boolean holding, boolean slotTaken, double depth, long now) {
        if (!holding || !slotTaken || Double.isNaN(depth)) {
            pushed = false;
            return false;
        }
        if (depth < -DEPTH && !pushed && now - last > PAUSE_TICKS) {
            pushed = true;
            last = now;
            return true;
        }
        if (depth > -OUT) pushed = false;
        return false;
    }
}
