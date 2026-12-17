package dev.lumaria.handson;

import com.mojang.logging.LogUtils;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;

/**
 * A tiny timer for finding out what Hands On costs. Off unless {@code profile=true} is in
 * {@code config/handson.properties} (or the game is started with -Dhandson.profile=true), and then free to read:
 * it logs, every 30 seconds, how many times each piece of work ran and how long it took on average and at worst.
 */
public final class Profile {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static volatile boolean enabled = Boolean.getBoolean("handson.profile");
    private static final Map<String, long[]> TOTALS = new TreeMap<>();
    private static long nextReport = System.nanoTime() + 30_000_000_000L;

    private Profile() {}

    /** Call before the work; hand the result to {@link #end}. */
    public static long start() {
        return enabled ? System.nanoTime() : 0;
    }

    public static void end(String what, long started) {
        if (started == 0) return;
        long now = System.nanoTime();
        long took = now - started;
        synchronized (TOTALS) {
            long[] t = TOTALS.computeIfAbsent(what, key -> new long[3]);
            t[0]++;
            t[1] += took;
            t[2] = Math.max(t[2], took);
            if (now >= nextReport) {
                report();
                nextReport = now + 30_000_000_000L;
            }
        }
    }

    /** A line in the log for what just happened, only while profiling: for working out what went wrong afterwards. */
    public static void note(String what) {
        if (enabled) LOGGER.info("Hands On: {}", what);
    }

    /** A plain count with no timing: reported as n and as the worst single value. */
    public static void count(String what, long amount) {
        if (!enabled) return;
        synchronized (TOTALS) {
            long[] t = TOTALS.computeIfAbsent(what, key -> new long[3]);
            t[0]++;
            t[1] += amount * 1000;
            t[2] = Math.max(t[2], amount * 1000);
        }
    }

    /** What has been measured so far, one line each, and start counting again. */
    public static String report() {
        StringBuilder out = new StringBuilder();
        synchronized (TOTALS) {
            for (Map.Entry<String, long[]> entry : TOTALS.entrySet()) {
                long[] t = entry.getValue();
                String line = String.format("%-18s n=%-8d avg=%7.1f us  worst=%8.1f us  total=%8.1f ms", entry.getKey(), t[0],
                    t[1] / 1000.0 / Math.max(1, t[0]), t[2] / 1000.0, t[1] / 1.0e6);
                out.append(line).append('\n');
                if (enabled) LOGGER.info("Hands On profile: {}", line);
            }
            TOTALS.clear();
        }
        return out.toString();
    }
}
