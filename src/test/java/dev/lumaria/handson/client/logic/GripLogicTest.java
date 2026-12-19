package dev.lumaria.handson.client.logic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.lumaria.handson.client.logic.GripLogic.Action;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class GripLogicTest {
    private static final int HAND = 0;

    @Test
    void aClaimedReleaseLetsGoOnceEvenIfTheServerIsSlow() {
        GripLogic grips = new GripLogic();
        grips.press(HAND);
        grips.claim(HAND);
        assertTrue(grips.release(HAND), "the release did not let go");
        // The server still shows it for a while (lag): no second let-go meanwhile.
        for (int t = 0; t < GripLogic.LET_GO_WAIT - 1; t++) {
            assertEquals(Action.NONE, grips.tick(HAND, false, true, false, false), "a second let-go at tick " + t);
        }
    }

    @Test
    void aReleaseWithoutAnEventIsNoticedFromTheButton() {
        GripLogic grips = new GripLogic();
        grips.press(HAND);
        grips.claim(HAND);
        assertEquals(Action.NONE, grips.tick(HAND, true, true, false, false));
        assertEquals(Action.LET_GO, grips.tick(HAND, false, true, false, false), "the lost release was not noticed");
        assertEquals(Action.NONE, grips.tick(HAND, false, true, false, false), "let go twice");
    }

    @Test
    void aHandThatIsReallySqueezingNeverLetsGoOnItsOwn() {
        GripLogic grips = new GripLogic();
        // Its press event never came, and it was not claimed: still squeezing.
        for (int t = 0; t < 500; t++) {
            assertEquals(Action.NONE, grips.tick(HAND, true, true, false, false), "dropped while squeezing at tick " + t);
        }
    }

    @Test
    void somethingShownInAnOpenHandIsLetGoOf() {
        GripLogic grips = new GripLogic();
        int letGo = -1;
        for (int t = 0; t < 100 && letGo < 0; t++) {
            if (grips.tick(HAND, false, true, false, false) == Action.LET_GO) letGo = t;
        }
        assertTrue(letGo >= 0, "never let go of");
        assertTrue(letGo + 1 >= GripLogic.UNSTICK_AFTER, "let go of too soon: " + letGo);
    }

    @Test
    void aMenuOrACatchKeepsItInTheHand() {
        GripLogic grips = new GripLogic();
        for (int t = 0; t < 100; t++) {
            assertEquals(Action.NONE, grips.tick(HAND, false, true, false, true), "let go of under a menu");
            assertEquals(Action.NONE, grips.tick(1, false, true, true, false), "let go of while catching");
        }
    }

    /**
     * A player and a server with lag, many times over: the grip goes down and up, now and then an event is lost or a
     * menu is open, the server takes a while each way. Nothing may be let go of while the button is down, no hold may be
     * let go of twice, and nothing may stay in a hand that has been open for long.
     */
    @Test
    void fuzzAgainstALaggyServer() {
        for (long seed = 0; seed < Long.getLong("handson.fuzzSeeds", 3000); seed++) run(seed);
    }

    private record Packet(int arrives, boolean grab) {}

    private static void run(long seed) {
        Random random = new Random(seed);
        GripLogic grips = new GripLogic();
        int up = 1 + random.nextInt(8), down = 1 + random.nextInt(8);
        double lose = random.nextDouble() * 0.2;
        boolean canRead = random.nextInt(4) > 0;
        boolean button = false, screen = false;
        boolean serverHolds = false;
        Deque<Packet> toServer = new ArrayDeque<>();
        // What the client sees of the server: its holding state some ticks ago.
        boolean[] seen = new boolean[1000 + down + 1];
        int letGosThisHold = 0, openFor = 0, lastLetGo = -1000, allowed = 1;
        List<String> log = new ArrayList<>();
        for (int t = 0; t < 1000; t++) {
            // The player.
            if (random.nextInt(20) == 0) {
                button = !button;
                boolean delivered = random.nextDouble() >= lose;
                if (button) {
                    log.add(t + " press" + (delivered ? "" : " (lost)") + (screen ? " under a menu" : ""));
                    if (delivered) {
                        grips.press(HAND);
                        // Something to take, and no menu: the press is acted on and a grab sent.
                        if (!screen && random.nextInt(3) > 0) {
                            grips.claim(HAND);
                            toServer.add(new Packet(t + up, true));
                            letGosThisHold = 0;
                            // Grabbed again while the last let-go may not have shown yet: this computer cannot tell the two
                            // holds apart, and may let go of this one twice (the second does nothing).
                            allowed = t - lastLetGo <= up + down + GripLogic.LET_GO_WAIT ? 2 : 1;
                        }
                    }
                } else {
                    log.add(t + " release" + (delivered ? "" : " (lost)"));
                    if (delivered && grips.release(HAND)) {
                        if (button) fail(seed, "let go while squeezing", log);
                        toServer.add(new Packet(t + up, false));
                        letGosThisHold++;
                        lastLetGo = t;
                        log.add(t + " let go (release)");
                    }
                }
            }
            if (random.nextInt(150) == 0) {
                screen = !screen;
                log.add(t + (screen ? " menu opens" : " menu closes"));
            }
            // The server.
            while (!toServer.isEmpty() && toServer.peek().arrives <= t) {
                Packet p = toServer.poll();
                if (p.grab && !serverHolds) {
                    serverHolds = true;
                    letGosThisHold = 0;
                    log.add(t + " server: held");
                } else if (!p.grab && serverHolds) {
                    serverHolds = false;
                    log.add(t + " server: let go");
                }
            }
            seen[t + down] = serverHolds;
            boolean shown = seen[t];
            // The client's tick.
            Action action = grips.tick(HAND, canRead ? button : null, shown, false, screen);
            if (action == Action.LET_GO) {
                log.add(t + " let go (tick)");
                if (button && canRead) fail(seed, "let go while squeezing", log);
                letGosThisHold++;
                lastLetGo = t;
                toServer.add(new Packet(t + up, false));
            }
            if (letGosThisHold > allowed) fail(seed, "one hold let go of " + letGosThisHold + " times", log);
            // Not stuck: open, no menu, for long enough, and the server still holds it.
            openFor = !button && !screen ? openFor + 1 : 0;
            int enough = up + down + GripLogic.CLAIM_TIMEOUT + GripLogic.LET_GO_WAIT + 10;
            // (Without the button to read, a lost release cannot be told from a hand still squeezing: only then may it stick.)
            if (canRead && openFor > enough && serverHolds) fail(seed, "stuck in a hand open for " + openFor + " ticks", log);
        }
    }

    private static void fail(long seed, String what, List<String> log) {
        List<String> last = log.subList(Math.max(0, log.size() - 14), log.size());
        org.junit.jupiter.api.Assertions.fail("seed " + seed + ": " + what + " after: " + String.join(" | ", last));
    }
}
