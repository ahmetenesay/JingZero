package net.chiretallyn.jing_zero.profile;

import net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.chiretallyn.vtune.VtuneLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lightweight zero-allocation real-time subsystem profiler with optional
 * <b>NVIDIA NVTX 3</b> and <b>Intel VTune ITT</b> range markers and periodic
 * summary dumps to {@code latest.log}.
 * <p>
 * Designed to pinpoint exact millisecond bottlenecks during terrain loading,
 * meshlet/BLAS builds, cloth (banner/cape), and leash physics/rendering
 * with near-zero CPU overhead.
 */
public final class JzFrameProfiler {

    public static final int SLOT_MESHLET_BUILD = 0;
    public static final int SLOT_BLAS_BUILD = 1;
    public static final int SLOT_MESHLET_QUEUE = 2;
    public static final int SLOT_CLOTH = 3;
    public static final int SLOT_LEASH = 4;
    public static final int SLOT_FENCE_WAIT = 5;
    public static final int SLOT_ACQUIRE_IMG = 6;
    public static final int SLOT_QUEUE_SUBMIT = 7;
    public static final int SLOT_PRESENT = 8;
    public static final int SLOT_FRACTURE = 9;
    public static final int SLOT_STREAMLINE = 10;
    public static final int SLOT_COUNT = 11;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler");
    private static final JzFrameProfiler INSTANCE = new JzFrameProfiler();
    private static final String[] SLOT_LABELS = {
            "JZ::ChunkMeshletBuild",
            "JZ::ChunkBlasBuild",
            "JZ::ChunkMeshletQueue",
            "JZ::ClothSimRender",
            "JZ::LeashSimRender",
            "JZ::FenceWait",
            "JZ::AcquireImg",
            "JZ::QueueSubmit",
            "JZ::QueuePresent",
            "JZ::FractureBEPU",
            "JZ::Streamline"
    };

    // Persistent off-heap ASCII C-strings for zero-allocation NVTX pushes
    private static final Arena LABEL_ARENA = Arena.ofShared();
    private static final long[] LABEL_ADDRS = new long[SLOT_COUNT];
    private static final long REPORT_INTERVAL_NANOS = 2_000_000_000L; // 2.0 s
    private static final long SPIKE_THRESHOLD_NANOS = 120_000_000L;   // 120 ms
    private static final long SPIKE_COOLDOWN_NANOS = 1_000_000_000L;  // 1.0 s

    static {
        for (int i = 0; i < SLOT_COUNT; i++) {
            MemorySegment seg = LABEL_ARENA.allocateFrom(SLOT_LABELS[i]);
            LABEL_ADDRS[i] = seg.address();
        }
    }

    private final AtomicLong[] accNanos = new AtomicLong[SLOT_COUNT];
    private final AtomicInteger[] accCalls = new AtomicInteger[SLOT_COUNT];
    private final AtomicInteger frameCount = new AtomicInteger(0);
    private final AtomicLong windowStartNanos = new AtomicLong(System.nanoTime());
    private final AtomicLong peakFrameNanos = new AtomicLong(0L);
    private final AtomicLong lastFrameEndNanos = new AtomicLong(0L);
    private volatile long lastSpikeLogNanos = 0L;

    private JzFrameProfiler() {
        for (int i = 0; i < SLOT_COUNT; i++) {
            accNanos[i] = new AtomicLong(0L);
            accCalls[i] = new AtomicInteger(0);
        }
    }

    public static JzFrameProfiler getInstance() {
        return INSTANCE;
    }

    private static final ProfilerDomain[] SLOT_DOMAINS = {
            ProfilerDomain.JZ_MESHLET,
            ProfilerDomain.JZ_RAYTRACING,
            ProfilerDomain.JZ_MESHLET,
            ProfilerDomain.JZ_PHYSICS,
            ProfilerDomain.JZ_PHYSICS,
            ProfilerDomain.JZ_VULKAN,
            ProfilerDomain.JZ_VULKAN,
            ProfilerDomain.JZ_VULKAN,
            ProfilerDomain.JZ_VULKAN,
            ProfilerDomain.JZ_PHYSICS,
            ProfilerDomain.JZ_VULKAN
    };

    /**
     * Begins a timed profiler section and emits unified VTune + Advisor + NVTX + Timeline markers.
     *
     * @return start timestamp in nanoseconds from {@link System#nanoTime()}
     */
    public long begin(int slot) {
        if (slot >= 0 && slot < SLOT_COUNT && slot != SLOT_MESHLET_QUEUE && slot < SLOT_FENCE_WAIT) {
            JzProfilerManager pm = JzProfilerManager.getInstance();
            if (pm.isAnyNativeReady() || pm.isAnyTimelineRecording()) {
                pm.begin(SLOT_DOMAINS[slot], SLOT_LABELS[slot]);
            } else if (UniversalNativeFastBridge.isNvtxFastAvailable()) {
                UniversalNativeFastBridge.nvtxPushAscii(LABEL_ADDRS[slot]);
            }
        }
        return System.nanoTime();
    }

    /**
     * Ends a timed profiler section and closes unified VTune + Advisor + NVTX + Timeline markers.
     */
    public void end(int slot, long startNanos) {
        long elapsed = System.nanoTime() - startNanos;
        if (slot >= 0 && slot < SLOT_COUNT) {
            accNanos[slot].addAndGet(Math.max(0L, elapsed));
            accCalls[slot].incrementAndGet();
            if (slot != SLOT_MESHLET_QUEUE && slot < SLOT_FENCE_WAIT) {
                JzProfilerManager pm = JzProfilerManager.getInstance();
                if (pm.isAnyNativeReady() || pm.isAnyTimelineRecording()) {
                    pm.end(SLOT_DOMAINS[slot], startNanos, SLOT_LABELS[slot]);
                } else if (UniversalNativeFastBridge.isNvtxFastAvailable()) {
                    UniversalNativeFastBridge.nvtxPop();
                }
            }
        }
    }

    /**
     * Zero-overhead wall-clock sample for high-frequency Vulkan sync/present spans.
     */
    public void recordSpan(int slot, long startNanos) {
        long elapsed = System.nanoTime() - startNanos;
        if (slot >= 0 && slot < SLOT_COUNT) {
            accNanos[slot].addAndGet(Math.max(0L, elapsed));
            accCalls[slot].incrementAndGet();
        }
    }

    /**
     * Records frame completion (called once per presented frame) and emits a compact
     * per-subsystem timing dump every 2 seconds (or on severe frame spikes).
     */
    public void markFramePresent() {
        long now = System.nanoTime();
        long prev = lastFrameEndNanos.getAndSet(now);
        if (prev > 0L) {
            long frameNs = now - prev;
            JzProfilerManager pm = JzProfilerManager.getInstance();
            if (pm.isAnyNativeReady() || pm.isAnyTimelineRecording()) {
                double frameMs = frameNs * 1e-6;
                pm.setCounter(ProfilerDomain.JZ_VULKAN, "FrameTimeMs", frameMs);
                if (frameMs > 0.01) {
                    pm.setCounter(ProfilerDomain.JZ_VULKAN, "InstantFPS", 1000.0 / frameMs);
                }
            }
            long curPeak = peakFrameNanos.get();
            while (frameNs > curPeak && !peakFrameNanos.compareAndSet(curPeak, frameNs)) {
                curPeak = peakFrameNanos.get();
            }
            if (frameNs > SPIKE_THRESHOLD_NANOS && (now - lastSpikeLogNanos) > SPIKE_COOLDOWN_NANOS) {
                lastSpikeLogNanos = now;
                flushReport(now, "SPIKE", frameNs);
                return;
            }
        }
        frameCount.incrementAndGet();
        long start = windowStartNanos.get();
        if (now - start >= REPORT_INTERVAL_NANOS) {
            flushReport(now, "2s", 0L);
        }
    }

    private void flushReport(long now, String tag, long spikeNs) {
        long start = windowStartNanos.getAndSet(now);
        long windowNs = Math.max(1L, now - start);
        int frames = Math.max(1, frameCount.getAndSet(0));
        long peakNs = peakFrameNanos.getAndSet(0L);
        if (spikeNs > peakNs) peakNs = spikeNs;

        long[] ns = new long[SLOT_COUNT];
        int[] calls = new int[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            ns[i] = accNanos[i].getAndSet(0L);
            calls[i] = accCalls[i].getAndSet(0);
        }

        double windowSec = windowNs * 1e-9;
        double fps = frames / Math.max(0.001, windowSec);
        double peakMs = peakNs * 1e-6;
        double mbMs = ns[SLOT_MESHLET_BUILD] * 1e-6;
        double bbMs = ns[SLOT_BLAS_BUILD] * 1e-6;
        double mqMs = ns[SLOT_MESHLET_QUEUE] * 1e-6;
        double clMs = ns[SLOT_CLOTH] * 1e-6;
        double lsMs = ns[SLOT_LEASH] * 1e-6;
        double fwMs = ns[SLOT_FENCE_WAIT] * 1e-6;
        double aqMs = ns[SLOT_ACQUIRE_IMG] * 1e-6;
        double sbMs = ns[SLOT_QUEUE_SUBMIT] * 1e-6;
        double prMs = ns[SLOT_PRESENT] * 1e-6;
        double frMs = ns[SLOT_FRACTURE] * 1e-6;
        double slMs = ns[SLOT_STREAMLINE] * 1e-6;

        boolean nvtxOn = UniversalNativeFastBridge.isNvtxFastAvailable();
        boolean vtuneOn = false;
        try {
            vtuneOn = VtuneLoader.isLoaded();
        } catch (Throwable ignored) {
        }

        LOGGER.info(String.format(
                "[JzProfiler:%s] fps=%.1f | peak=%.1fms | meshBuild=%.1fms(%d) | blasBuild=%.1fms(%d) | meshQueue=%.1fms(%d) | cloth=%.1fms(%d) | leash=%.1fms(%d) | fence=%.1fms | acq=%.1fms | submit=%.1fms | present=%.1fms | frac=%.1fms | sl=%.1fms | nvtx=%s vtune=%s",
                tag, fps, peakMs,
                mbMs, calls[SLOT_MESHLET_BUILD],
                bbMs, calls[SLOT_BLAS_BUILD],
                mqMs, calls[SLOT_MESHLET_QUEUE],
                clMs, calls[SLOT_CLOTH],
                lsMs, calls[SLOT_LEASH],
                fwMs, aqMs, sbMs, prMs, frMs, slMs,
                nvtxOn ? "ON" : "off",
                vtuneOn ? "ON" : "off"
        ));
    }
}
