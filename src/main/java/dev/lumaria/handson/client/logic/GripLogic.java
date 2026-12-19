package dev.lumaria.handson.client.logic;

/**
 * When a hand lets go, decided apart from Visor and Minecraft so it can be tested on its own. Hands are 0 (main) and 1
 * (off hand). The caller reports the grip's press and release events, whether it acted on a press ({@link #claim}),
 * and once a tick what it knows: whether the button is really down, whether the server shows something in the hand,
 * whether the hand is waiting to catch something, and whether a screen is open. It then sends a let-go when told to.
 *
 * <p>The rules: a let-go is sent for a release of a press that was acted on; a release whose event never came is
 * noticed from the button itself; something the server still shows in an open hand is let go of (after a short wait,
 * longer if the press was ours); and once a let-go is sent, no second one is sent while the server has not caught up,
 * unless it takes far too long. A hand whose button is really down never lets go on its own.
 */
public final class GripLogic {
    /** Ticks an open hand may show something it did not take before it is let go of. */
    public static final int UNSTICK_AFTER = 6;
    /** Ticks an open hand that did take it may still show it (a release that went astray) before it is let go of. */
    public static final int CLAIM_TIMEOUT = 40;
    /** Ticks to wait for the server to show a let-go before thinking it was lost. */
    public static final int LET_GO_WAIT = 40;

    public enum Action { NONE, LET_GO }

    private final boolean[] down = new boolean[2];
    private final boolean[] claimed = new boolean[2];
    private final int[] stuck = new int[2];
    /** Ticks since a let-go was sent that the server has not shown yet, or -1. */
    private final int[] awaiting = {-1, -1};
    /** Whether the server has been seen holding something in that hand since the let-go was sent. */
    private final boolean[] seenSince = new boolean[2];

    public void press(int hand) {
        down[hand] = true;
    }

    /** The press of this hand was acted on (something was grabbed, or is on its way): its release lets go. */
    public void claim(int hand) {
        claimed[hand] = true;
    }

    public boolean isDown(int hand) {
        return down[hand];
    }

    public boolean isClaimed(int hand) {
        return claimed[hand];
    }

    /** The release event. True if a let-go is to be sent now. */
    public boolean release(int hand) {
        down[hand] = false;
        if (!claimed[hand]) return false;
        claimed[hand] = false;
        sent(hand);
        return true;
    }

    private void sent(int hand) {
        awaiting[hand] = 0;
        stuck[hand] = 0;
        seenSince[hand] = false;
    }

    /**
     * Once a tick for each hand.
     *
     * @param physicallyDown whether the button is down, read from it directly; null if that cannot be read
     * @param holding        whether the server shows something in this hand
     * @param catching       whether the hand is squeezing for something still on its way
     * @param screenOpen     whether a menu is open (the grip's events do not reach the game then)
     */
    public Action tick(int hand, Boolean physicallyDown, boolean holding, boolean catching, boolean screenOpen) {
        if (physicallyDown != null) {
            // A press whose event never came: the hand is squeezing, whatever the events said, so it is not open.
            if (physicallyDown && !down[hand]) down[hand] = true;
            // A release whose event never came.
            if (!physicallyDown && down[hand]) {
                down[hand] = false;
                if (claimed[hand]) {
                    claimed[hand] = false;
                    sent(hand);
                    return Action.LET_GO;
                }
            }
        }
        if (awaiting[hand] >= 0) {
            // Sent, and the server has not shown it yet: do not send it again. "Shown" is the hand seen holding and then
            // empty: with lag, a quick grab and let-go reach this computer as empty, then holding (the grab), then empty
            // (the let-go), and the holding in between is not a hand that needs letting go again.
            if (holding) seenSince[hand] = true;
            if (seenSince[hand] && !holding || ++awaiting[hand] >= LET_GO_WAIT) {
                awaiting[hand] = -1;
            } else {
                return Action.NONE;
            }
        }
        boolean shut = holding && !down[hand] && !catching && !screenOpen;
        if (!shut) {
            stuck[hand] = 0;
            return Action.NONE;
        }
        stuck[hand]++;
        boolean open = !claimed[hand] || stuck[hand] > CLAIM_TIMEOUT;
        if (open && (stuck[hand] >= UNSTICK_AFTER)) {
            claimed[hand] = false;
            sent(hand);
            return Action.LET_GO;
        }
        return Action.NONE;
    }
}
