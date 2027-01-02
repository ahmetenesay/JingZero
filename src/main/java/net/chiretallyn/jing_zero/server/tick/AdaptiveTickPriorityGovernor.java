package net.chiretallyn.jing_zero.server.tick;

import net.chiretallyn.jing_zero.threading.CpuThreadScheduler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <h1>AdaptiveTickPriorityGovernor</h1>
 * Closed-loop TPS / MSPT priority governor for JingZero's multithreaded server tick engine.
 * <p>
 * Dynamically elevates Server Thread and oneTBB tick-worker OS scheduling priority when
 * server MSPT rises (threatening 20 TPS), and smoothly returns to {@code NORMAL} with
 * hysteresis once load subsides — while enforcing a strict <b>Client Render Protection Ceiling</b>:
 * <ul>
 *   <li>Server tick priority is NEVER elevated to {@code REALTIME} / {@code TIME_CRITICAL}.</li>
 *   <li>On integrated singleplayer clients, if client frame time exceeds {@link #CLIENT_STRESS_FRAME_MS}
 *       (~54 FPS), server priority boost is immediately yielded back to {@code NORMAL (0)} so
 *       client GPU feeding and input latency are never choked.</li>
 *   <li>Even in {@link PriorityTier#BURST_RECOVERY}, server workers stay at or below the
 *       Render Thread's ceiling ({@code ABOVE_NORMAL (+1)} on integrated client; {@code HIGHEST (+2)}
 *       only on dedicated/headless servers with zero active client renderer).</li>
 * </ul>
 */
public final class AdaptiveTickPriorityGovernor {

    public static final double ELEVATE_MSPT_THRESHOLD_MS = 36.0;
    public static final double BURST_MSPT_THRESHOLD_MS = 48.0;
    public static final double COOLDOWN_MSPT_THRESHOLD_MS = 28.0;
    public static final double CLIENT_HEADROOM_FRAME_MS = 16.0;
    public static final double CLIENT_BURST_HEADROOM_FRAME_MS = 13.5;
    public static final double CLIENT_STRESS_FRAME_MS = 18.5;
    public static final int ELEVATE_STREAK_TICKS = 6;
    public static final int BURST_STREAK_TICKS = 10;
    public static final int COOLDOWN_STREAK_TICKS = 40;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-TickGovernor");
    private static final AdaptiveTickPriorityGovernor INSTANCE = new AdaptiveTickPriorityGovernor();
    private static final long CLIENT_ACTIVITY_TIMEOUT_NANOS = 2_000_000_000L; // 2 seconds

    private final AtomicReference<PriorityTier> currentTier = new AtomicReference<>(PriorityTier.NORMAL);
    private final AtomicLong totalBoostTransitions = new AtomicLong(0L);
    private final AtomicLong totalClientYields = new AtomicLong(0L);
    private final AtomicLong lastClientFrameTimestampNanos = new AtomicLong(0L);

    private volatile double msptEmaMs = 5.0;
    private volatile double lastMsptMs = 5.0;
    private volatile double clientFrameEmaMs = 8.0;
    private volatile double lastClientFrameMs = 8.0;
    private volatile int highLoadStreak = 0;
    private volatile int burstLoadStreak = 0;
    private volatile int lowLoadStreak = 0;
    private volatile int lastAppliedServerWinPrio = CpuThreadScheduler.WIN_PRIO_NORMAL;
    private volatile long activeTickStartNanos = 0L;

    private AdaptiveTickPriorityGovernor() {
    }

    public static AdaptiveTickPriorityGovernor getInstance() {
        return INSTANCE;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /**
     * Records a client render frame duration (called from {@code RenderSystemMixin.flipFrame}).
     * Enables real-time client CPU protection when integrated server + client share one machine.
     */
    public void recordClientFrameNanos(long frameNanos) {
        if (frameNanos <= 0L) return;
        double frameMs = Math.min(250.0, frameNanos / 1_000_000.0);
        lastClientFrameMs = frameMs;
        clientFrameEmaMs = (clientFrameEmaMs * 0.85) + (frameMs * 0.15);
        lastClientFrameTimestampNanos.set(System.nanoTime());
    }

    public void onServerTickBegin() {
        activeTickStartNanos = System.nanoTime();
        applyCurrentPriorityToCallingServerThread();
    }

    public void onServerTickEnd() {
        long start = activeTickStartNanos;
        if (start > 0L) {
            long elapsed = Math.max(0L, System.nanoTime() - start);
            activeTickStartNanos = 0L;
            recordServerTickNanos(elapsed);
        }
    }

    /**
     * Evaluates tick latency and transitions the adaptive priority state machine.
     * Exposed publicly for deterministic unit verification as well as live server ticks.
     */
    public PriorityTier recordServerTickNanos(long tickNanos) {
        double mspt = Math.max(0.0, Math.min(500.0, tickNanos / 1_000_000.0));
        lastMsptMs = mspt;
        msptEmaMs = (msptEmaMs * 0.80) + (mspt * 0.20);

        boolean clientActive = isClientRendererActive();
        double clientMs = clientActive ? clientFrameEmaMs : 0.0;

        PriorityTier prev = currentTier.get();
        PriorityTier next = prev;

        // Hard Client Protection Guard: never let boosted server ticks choke an active client below ~54 FPS
        if (clientActive && clientMs > CLIENT_STRESS_FRAME_MS) {
            highLoadStreak = 0;
            burstLoadStreak = 0;
            lowLoadStreak = 0;
            if (prev != PriorityTier.NORMAL) {
                next = PriorityTier.NORMAL;
                totalClientYields.incrementAndGet();
            }
            transitionTo(prev, next, "client-protection clientFrameMs=" + round1(clientMs));
            return next;
        }

        // Track load streaks using max(ema, 0.92 * instant) for snappy surge response without single-tick noise
        double effectiveMspt = Math.max(msptEmaMs, mspt * 0.92);
        if (effectiveMspt >= BURST_MSPT_THRESHOLD_MS) {
            burstLoadStreak++;
            highLoadStreak++;
            lowLoadStreak = 0;
        } else if (effectiveMspt >= ELEVATE_MSPT_THRESHOLD_MS) {
            highLoadStreak++;
            burstLoadStreak = Math.max(0, burstLoadStreak - 1);
            lowLoadStreak = 0;
        } else if (effectiveMspt < COOLDOWN_MSPT_THRESHOLD_MS) {
            lowLoadStreak++;
            highLoadStreak = 0;
            burstLoadStreak = 0;
        } else {
            // Hysteresis deadband [28ms .. 36ms): hold current state steadily
            lowLoadStreak = 0;
        }

        boolean canElevate = !clientActive || clientMs <= CLIENT_HEADROOM_FRAME_MS;
        boolean canBurst = !clientActive || clientMs <= CLIENT_BURST_HEADROOM_FRAME_MS;

        if (burstLoadStreak >= BURST_STREAK_TICKS && canBurst) {
            next = PriorityTier.BURST_RECOVERY;
        } else if (highLoadStreak >= ELEVATE_STREAK_TICKS && canElevate) {
            if (prev == PriorityTier.NORMAL) {
                next = PriorityTier.ELEVATED;
            }
        } else if (lowLoadStreak >= COOLDOWN_STREAK_TICKS) {
            if (prev == PriorityTier.BURST_RECOVERY) {
                next = PriorityTier.ELEVATED;
                lowLoadStreak = 0;
            } else if (prev == PriorityTier.ELEVATED) {
                next = PriorityTier.NORMAL;
                lowLoadStreak = 0;
            }
        }

        transitionTo(prev, next, "mspt=" + round1(mspt) + "ms ema=" + round1(msptEmaMs) + "ms tps=" + round1(getEstimatedTps()));
        return next;
    }

    private void transitionTo(PriorityTier prev, PriorityTier next, String reason) {
        if (prev == next) {
            return;
        }
        currentTier.set(next);
        if (next.ordinal() > prev.ordinal()) {
            totalBoostTransitions.incrementAndGet();
        }
        LOGGER.info("[AdaptiveTickPriorityGovernor] Priority tier {} -> {} ({}, clientActive={}, winPrio={})",
                prev, next, reason, isClientRendererActive(), getCurrentServerWindowsPriority());
        applyCurrentPriorityToCallingServerThread();
    }

    /**
     * Applies the active server OS + JVM priority to the calling server thread (no-op if unchanged).
     */
    public void applyCurrentPriorityToCallingServerThread() {
        int desiredWin = getCurrentServerWindowsPriority();
        if (desiredWin != lastAppliedServerWinPrio) {
            lastAppliedServerWinPrio = desiredWin;
            CpuThreadScheduler.applyDynamicOsPriority(
                    CpuThreadScheduler.ThreadRole.SERVER_TICK_ADAPTIVE, desiredWin, /*isPooledWorker=*/false);
            int javaPrio = switch (currentTier.get()) {
                case NORMAL -> Thread.NORM_PRIORITY;
                case ELEVATED -> 7;
                case BURST_RECOVERY -> isClientRendererActive() ? 7 : 8;
            };
            try {
                Thread.currentThread().setPriority(javaPrio);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Applies adaptive worker boost on entering a TBB server tick worker slice.
     *
     * @return {@code true} if the worker priority was elevated and must be restored in {@code finally}
     */
    public boolean enterParallelTickWorker() {
        PriorityTier tier = currentTier.get();
        if (tier == PriorityTier.NORMAL) {
            return false;
        }
        int workerWinPrio = getCurrentWorkerWindowsPriority();
        if (workerWinPrio > CpuThreadScheduler.WIN_PRIO_NORMAL) {
            CpuThreadScheduler.applyDynamicOsPriority(
                    CpuThreadScheduler.ThreadRole.SERVER_TICK_ADAPTIVE, workerWinPrio, /*isPooledWorker=*/true);
            return true;
        }
        return false;
    }

    /**
     * Restores a TBB tick worker's OS priority back to {@code NORMAL (0)} when leaving a tick slice.
     */
    public void exitParallelTickWorker(boolean wasBoosted) {
        if (wasBoosted) {
            CpuThreadScheduler.applyDynamicOsPriority(
                    CpuThreadScheduler.ThreadRole.SERVER_TICK_ADAPTIVE, CpuThreadScheduler.WIN_PRIO_NORMAL, /*isPooledWorker=*/true);
        }
    }

    /**
     * Returns the safe Windows relative thread priority for the Server Thread.
     * Strictly capped at {@code ABOVE_NORMAL (+1)} when a client renderer is active so
     * Render Thread ({@code ABOVE_NORMAL/+1} or {@code HIGHEST/+2}) is never starved!
     */
    public int getCurrentServerWindowsPriority() {
        boolean clientActive = isClientRendererActive();
        return switch (currentTier.get()) {
            case NORMAL -> CpuThreadScheduler.WIN_PRIO_NORMAL;
            case ELEVATED -> CpuThreadScheduler.WIN_PRIO_ABOVE_NORMAL;
            case BURST_RECOVERY -> clientActive
                    ? CpuThreadScheduler.WIN_PRIO_ABOVE_NORMAL
                    : CpuThreadScheduler.WIN_PRIO_HIGHEST;
        };
    }

    /**
     * Returns the safe Windows relative thread priority for TBB parallel server tick workers.
     */
    public int getCurrentWorkerWindowsPriority() {
        return switch (currentTier.get()) {
            case NORMAL -> CpuThreadScheduler.WIN_PRIO_NORMAL;
            case ELEVATED, BURST_RECOVERY -> CpuThreadScheduler.WIN_PRIO_ABOVE_NORMAL;
        };
    }

    /**
     * Returns cooperative wait park duration in nanos (tighter during burst recovery).
     */
    public long getCooperativeParkNanos() {
        return switch (currentTier.get()) {
            case NORMAL -> 25_000L;
            case ELEVATED -> 12_000L;
            case BURST_RECOVERY -> 5_000L;
        };
    }

    public boolean isClientRendererActive() {
        long ts = lastClientFrameTimestampNanos.get();
        return ts > 0L && (System.nanoTime() - ts) <= CLIENT_ACTIVITY_TIMEOUT_NANOS;
    }

    public PriorityTier getCurrentTier() {
        return currentTier.get();
    }

    public double getMsptEmaMs() {
        return msptEmaMs;
    }

    public double getLastMsptMs() {
        return lastMsptMs;
    }

    public double getClientFrameEmaMs() {
        return clientFrameEmaMs;
    }

    public double getEstimatedTps() {
        double denom = Math.max(50.0, msptEmaMs);
        return Math.min(20.0, 1000.0 / denom);
    }

    public long getTotalBoostTransitions() {
        return totalBoostTransitions.get();
    }

    public long getTotalClientYields() {
        return totalClientYields.get();
    }

    /**
     * Resets state (intended exclusively for deterministic unit tests).
     */
    public void resetForTesting() {
        currentTier.set(PriorityTier.NORMAL);
        msptEmaMs = 5.0;
        lastMsptMs = 5.0;
        clientFrameEmaMs = 8.0;
        lastClientFrameMs = 8.0;
        highLoadStreak = 0;
        burstLoadStreak = 0;
        lowLoadStreak = 0;
        lastAppliedServerWinPrio = CpuThreadScheduler.WIN_PRIO_NORMAL;
        lastClientFrameTimestampNanos.set(0L);
        totalBoostTransitions.set(0L);
        totalClientYields.set(0L);
    }

    public enum PriorityTier {
        NORMAL,
        ELEVATED,
        BURST_RECOVERY
    }
}
