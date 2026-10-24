package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

/**
 * Intel oneTBB High-Resolution Hardware Clock.
 * <p>
 * Provides sub-microsecond CPU timestamping for frame profiling, simulation pacing,
 * and tick performance telemetry directly backed by {@code tbb::tick_count}.
 */
public final class TbbClock {

    private static final double SECONDS_PER_TICK;

    static {
        TbbLoader.ensureLoaded();
        double res = 1e-9;
        if (TbbLoader.isLoaded()) {
            try {
                res = TBBNative.tbb_tick_count_resolution();
                if (res <= 0.0) res = 1e-9;
            } catch (Throwable t) {
                res = 1e-9;
            }
        }
        SECONDS_PER_TICK = res;
    }

    private TbbClock() {}

    /**
     * Captures current hardware timestamp in raw ticks.
     */
    public static double now() {
        if (!TbbLoader.isLoaded()) {
            return (double) System.nanoTime();
        }
        try {
            return TBBNative.tbb_tick_count_now();
        } catch (Throwable t) {
            return (double) System.nanoTime();
        }
    }

    /**
     * Clock resolution in seconds per tick.
     */
    public static double resolution() {
        return SECONDS_PER_TICK;
    }

    /**
     * Converts raw tick difference to seconds.
     */
    public static double toSeconds(double startTick, double endTick) {
        return (endTick - startTick) * SECONDS_PER_TICK;
    }

    /**
     * Converts raw tick difference to milliseconds.
     */
    public static double toMillis(double startTick, double endTick) {
        return toSeconds(startTick, endTick) * 1000.0;
    }
}
