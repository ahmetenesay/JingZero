package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.chiretallyn.vulkan.PFN_vkCmdBeginDebugUtilsLabelEXT;
import net.chiretallyn.vulkan.PFN_vkCmdEndDebugUtilsLabelEXT;
import net.chiretallyn.vulkan.VkDebugUtilsLabelEXT;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;

/**
 * Per-pass Vulkan Hardware GPU Timestamp Query + {@code VK_EXT_debug_utils} label profiler.
 * <p>
 * Records exact hardware GPU milliseconds per 3D and 2D pass using a non-blocking per-frame-slot
 * {@code VkQueryPool} (16 named passes = 32 timestamp slots per frame), independent of external
 * driver-layer interception, while also emitting color-coded {@code vkCmdBeginDebugUtilsLabelEXT}
 * markers visible directly inside NVIDIA Nsight Systems and RenderDoc.
 */
public final class VulkanGpuProfiler {

    public static final int PASS_COUNT = GpuPass.values().length; // 16
    public static final int QUERIES_PER_FRAME = PASS_COUNT * 2;   // 32
    private static final Logger LOGGER = LogManager.getLogger("JingZero-GpuProfiler");
    private static final int VK_STRUCTURE_TYPE_DEBUG_UTILS_LABEL_EXT = 1000128002;
    private static final int STAGE_TOP_OF_PIPE = 0x00000001;
    private static final int STAGE_BOTTOM_OF_PIPE = 0x00002000;
    private static final int STAGE_ALL_COMMANDS = 0x00010000;
    private static final VulkanGpuProfiler INSTANCE = new VulkanGpuProfiler();
    private static final GpuPass[] ALL_PASSES = GpuPass.values();
    private final MemorySegment[] labelStructs = new MemorySegment[PASS_COUNT];
    private final boolean[][] slotPassStarted = new boolean[VulkanContext.MAX_FRAMES_IN_FLIGHT][PASS_COUNT];
    private final boolean[][] slotPassEnded = new boolean[VulkanContext.MAX_FRAMES_IN_FLIGHT][PASS_COUNT];
    private final double[] emaMs = new double[PASS_COUNT];
    private final double[] lastMs = new double[PASS_COUNT];
    private final double[] minMs = new double[PASS_COUNT];
    private final double[] maxMs = new double[PASS_COUNT];
    private final double[] sumMs = new double[PASS_COUNT];
    private final long[] sampleCount = new long[PASS_COUNT];
    private volatile boolean queryPoolReady = false;
    private long queryPoolAddr = 0L;
    private float timestampPeriodNs = 0.0f;
    private long timestampValidMask = -1L;
    private Arena labelArena = null;
    private volatile MemorySegment pfnBeginLabel = MemorySegment.NULL;
    private volatile MemorySegment pfnEndLabel = MemorySegment.NULL;
    private volatile boolean debugLabelsEnabled = false;
    private long lastLogWallNs = 0L;
    private VulkanGpuProfiler() {
        Arrays.fill(minMs, Double.POSITIVE_INFINITY);
    }

    public static VulkanGpuProfiler getInstance() {
        return INSTANCE;
    }

    public synchronized void bindQueryPool(MemorySegment queryPool, float periodNs, long validMask) {
        if (queryPool != null && !queryPool.equals(MemorySegment.NULL) && periodNs > 0.0f) {
            this.queryPoolAddr = queryPool.address();
            this.timestampPeriodNs = periodNs;
            this.timestampValidMask = validMask;
            this.queryPoolReady = true;
        } else {
            this.queryPoolAddr = 0L;
            this.queryPoolReady = false;
        }
    }

    public synchronized void initDebugUtils(MemorySegment vkInstance, boolean extEnabled) {
        this.debugLabelsEnabled = false;
        this.pfnBeginLabel = MemorySegment.NULL;
        this.pfnEndLabel = MemorySegment.NULL;
        if (!extEnabled || vkInstance == null || vkInstance.equals(MemorySegment.NULL)) {
            return;
        }
        try {
            if (labelArena == null) {
                labelArena = Arena.ofShared();
                for (GpuPass pass : ALL_PASSES) {
                    MemorySegment lbl = VkDebugUtilsLabelEXT.allocate(labelArena);
                    VkDebugUtilsLabelEXT.sType(lbl, VK_STRUCTURE_TYPE_DEBUG_UTILS_LABEL_EXT);
                    VkDebugUtilsLabelEXT.pNext(lbl, MemorySegment.NULL);
                    VkDebugUtilsLabelEXT.pLabelName(lbl, labelArena.allocateFrom(pass.label));
                    MemorySegment col = VkDebugUtilsLabelEXT.color(lbl);
                    col.setAtIndex(ValueLayout.JAVA_FLOAT, 0, pass.r);
                    col.setAtIndex(ValueLayout.JAVA_FLOAT, 1, pass.g);
                    col.setAtIndex(ValueLayout.JAVA_FLOAT, 2, pass.b);
                    col.setAtIndex(ValueLayout.JAVA_FLOAT, 3, 1.0f);
                    labelStructs[pass.ordinal()] = lbl;
                }
            }
            try (Arena tmp = Arena.ofConfined()) {
                MemorySegment pBegin = Vulkan.vkGetInstanceProcAddr(vkInstance, tmp.allocateFrom("vkCmdBeginDebugUtilsLabelEXT"));
                MemorySegment pEnd = Vulkan.vkGetInstanceProcAddr(vkInstance, tmp.allocateFrom("vkCmdEndDebugUtilsLabelEXT"));
                if (pBegin != null && !pBegin.equals(MemorySegment.NULL)
                        && pEnd != null && !pEnd.equals(MemorySegment.NULL)) {
                    this.pfnBeginLabel = pBegin;
                    this.pfnEndLabel = pEnd;
                    this.debugLabelsEnabled = true;
                    LOGGER.info("[VulkanGpuProfiler] VK_EXT_debug_utils GPU pass markers ENABLED ({} named passes).", PASS_COUNT);
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGpuProfiler] VK_EXT_debug_utils init skipped: {}", t.getMessage());
        }
    }

    public synchronized void shutdown() {
        this.queryPoolReady = false;
        this.queryPoolAddr = 0L;
        this.debugLabelsEnabled = false;
        this.pfnBeginLabel = MemorySegment.NULL;
        this.pfnEndLabel = MemorySegment.NULL;
        for (int s = 0; s < VulkanContext.MAX_FRAMES_IN_FLIGHT; s++) {
            Arrays.fill(slotPassStarted[s], false);
            Arrays.fill(slotPassEnded[s], false);
        }
    }

    public void resetFrameSlot(long cmdAddr, int slot) {
        int s = Math.floorMod(slot, VulkanContext.MAX_FRAMES_IN_FLIGHT);
        Arrays.fill(slotPassStarted[s], false);
        Arrays.fill(slotPassEnded[s], false);
        if (queryPoolReady && queryPoolAddr != 0L) {
            VulkanFastCmd.cmdResetQueryPool(cmdAddr, queryPoolAddr, s * QUERIES_PER_FRAME, QUERIES_PER_FRAME);
        }
    }

    public void beginPass(MemorySegment cmd, int slot, GpuPass pass) {
        if (cmd == null || pass == null) return;
        int s = Math.floorMod(slot, VulkanContext.MAX_FRAMES_IN_FLIGHT);
        int idx = pass.ordinal();
        if (debugLabelsEnabled) {
            MemorySegment pfn = pfnBeginLabel;
            MemorySegment lbl = labelStructs[idx];
            if (pfn != null && !pfn.equals(MemorySegment.NULL) && lbl != null) {
                try {
                    PFN_vkCmdBeginDebugUtilsLabelEXT.invoke(pfn, cmd, lbl);
                } catch (Throwable ignored) {
                }
            }
        }
        if (queryPoolReady && queryPoolAddr != 0L) {
            // Always use TOP_OF_PIPE for pass start timestamps (zero artificial ALL_COMMANDS pipeline stalls!)
            int queryIndex = s * QUERIES_PER_FRAME + (idx * 2);
            VulkanFastCmd.cmdWriteTimestamp(cmd.address(), STAGE_TOP_OF_PIPE, queryPoolAddr, queryIndex);
            slotPassStarted[s][idx] = true;
            slotPassEnded[s][idx] = false;
        }
    }

    public void endPass(MemorySegment cmd, int slot, GpuPass pass) {
        if (cmd == null || pass == null) return;
        int s = Math.floorMod(slot, VulkanContext.MAX_FRAMES_IN_FLIGHT);
        int idx = pass.ordinal();
        if (queryPoolReady && queryPoolAddr != 0L && slotPassStarted[s][idx]) {
            int queryIndex = s * QUERIES_PER_FRAME + (idx * 2) + 1;
            VulkanFastCmd.cmdWriteTimestamp(cmd.address(), STAGE_BOTTOM_OF_PIPE, queryPoolAddr, queryIndex);
            slotPassEnded[s][idx] = true;
        }
        if (debugLabelsEnabled) {
            MemorySegment pfn = pfnEndLabel;
            if (pfn != null && !pfn.equals(MemorySegment.NULL)) {
                try {
                    PFN_vkCmdEndDebugUtilsLabelEXT.invoke(pfn, cmd);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * Reads all 32 timestamps from a completed frame slot (non-blocking) and returns
     * the total GPU frame duration in nanoseconds (or -1.0 if unavailable).
     */
    public double readCompletedSlot(long deviceAddr, int slot, Arena arena) {
        if (!queryPoolReady || queryPoolAddr == 0L) return -1.0;
        int s = Math.floorMod(slot, VulkanContext.MAX_FRAMES_IN_FLIGHT);
        // Single batched vkGetQueryPoolResults for ALL queries in this slot (1 FFM call instead of 15!)
        // WITH_AVAILABILITY_BIT ensures unwritten/culled optional passes never fail the batch.
        long dataBytes = (long) QUERIES_PER_FRAME * 16L; // [uint64 timestamp, uint64 availability] per query
        MemorySegment pAll = arena.allocate(dataBytes, 8L);
        int baseQuery = s * QUERIES_PER_FRAME;
        int res = VulkanFastCmd.getQueryPoolResults(
                deviceAddr,
                queryPoolAddr,
                baseQuery,
                QUERIES_PER_FRAME,
                dataBytes,
                pAll.address(),
                16L,
                Vulkan.VK_QUERY_RESULT_64_BIT() | Vulkan.VK_QUERY_RESULT_WITH_AVAILABILITY_BIT()
        );
        if (res != Vulkan.VK_SUCCESS() && res != Vulkan.VK_NOT_READY()) {
            return -1.0;
        }
        var prof = JzProfilerManager.getInstance();
        boolean profOn = prof.isAnyNativeReady() || prof.isAnyTimelineRecording();
        double totalGpuNs = -1.0;
        for (int i = 0; i < PASS_COUNT; i++) {
            if (!slotPassEnded[s][i]) {
                // Decay idle/skipped passes so stale timings (e.g. BlasBuild on main menu) drop cleanly to 0
                if (emaMs[i] > 0.0) {
                    emaMs[i] *= 0.85;
                    if (emaMs[i] < 0.001) {
                        emaMs[i] = 0.0;
                    }
                }
                continue;
            }
            long q0Off = (long) (i * 2L) * 16L;
            long q1Off = (long) (i * 2L + 1) * 16L;
            long avail0 = pAll.get(ValueLayout.JAVA_LONG, q0Off + 8L);
            long avail1 = pAll.get(ValueLayout.JAVA_LONG, q1Off + 8L);
            if (avail0 == 0L || avail1 == 0L) continue;
            long t0 = pAll.get(ValueLayout.JAVA_LONG, q0Off);
            long t1 = pAll.get(ValueLayout.JAVA_LONG, q1Off);
            long deltaTicks = (t1 - t0) & timestampValidMask;
            double gpuNs = (double) deltaTicks * (double) timestampPeriodNs;
            if (gpuNs < 0.0 || gpuNs > 2_000_000_000.0) continue;
            double ms = gpuNs * 1e-6;
            lastMs[i] = ms;
            emaMs[i] = (sampleCount[i] == 0L) ? ms : (emaMs[i] * 0.85 + ms * 0.15);
            if (ms < minMs[i]) minMs[i] = ms;
            if (ms > maxMs[i]) maxMs[i] = ms;
            sumMs[i] += ms;
            sampleCount[i]++;
            if (i == GpuPass.TOTAL_FRAME.ordinal()) {
                totalGpuNs = gpuNs;
            }
            if (profOn) {
                prof.setCounter(ProfilerDomain.JZ_VULKAN, "GPU_US::" + ALL_PASSES[i].label, Math.round(gpuNs * 0.001));
            }
        }
        maybeLogPeriodicSummary();
        return totalGpuNs;
    }

    private void maybeLogPeriodicSummary() {
        long now = System.nanoTime();
        if (lastLogWallNs == 0L) {
            lastLogWallNs = now;
            return;
        }
        if ((now - lastLogWallNs) < 2_000_000_000L) {
            return;
        }
        lastLogWallNs = now;
        var pm = JzProfilerManager.getInstance();
        if (!pm.isAnyNativeReady() && !pm.isAnyTimelineRecording()
                && emaMs[GpuPass.TOTAL_FRAME.ordinal()] < 16.0) {
            return;
        }
        String line = formatCompactSummaryLine();
        if (!line.isEmpty()) {
            LOGGER.info("[JzGpuPass:2s] {}", line);
        }
    }

    public String formatCompactSummaryLine() {
        double total = Math.max(0.001, emaMs[GpuPass.TOTAL_FRAME.ordinal()]);
        Integer[] order = new Integer[PASS_COUNT - 1];
        int n = 0;
        for (int i = 0; i < PASS_COUNT; i++) {
            if (i != GpuPass.TOTAL_FRAME.ordinal()) {
                order[n++] = i;
            }
        }
        Arrays.sort(order, (a, b) -> Double.compare(emaMs[b], emaMs[a]));
        StringBuilder sb = new StringBuilder(256);
        sb.append(String.format("Total=%.2fms", total));
        int shown = 0;
        for (int idx : order) {
            if (sampleCount[idx] == 0L || emaMs[idx] < 0.01) continue;
            double pct = (emaMs[idx] / total) * 100.0;
            sb.append(String.format(" | %s=%.2fms(%.0f%%)", ALL_PASSES[idx].label, emaMs[idx], pct));
            if (++shown >= 10) break;
        }
        return sb.toString();
    }

    public double getLastMs(GpuPass pass) {
        return lastMs[pass.ordinal()];
    }

    public double getEmaMs(GpuPass pass) {
        return emaMs[pass.ordinal()];
    }

    public boolean isDebugLabelsEnabled() {
        return debugLabelsEnabled;
    }

    public boolean writeReport(Path filePath) {
        try {
            if (filePath.getParent() != null) {
                Files.createDirectories(filePath.getParent());
            }
            double totalAvg = sampleCount[GpuPass.TOTAL_FRAME.ordinal()] > 0
                    ? sumMs[GpuPass.TOTAL_FRAME.ordinal()] / sampleCount[GpuPass.TOTAL_FRAME.ordinal()]
                    : 0.0;
            Integer[] order = new Integer[PASS_COUNT];
            for (int i = 0; i < PASS_COUNT; i++) order[i] = i;
            Arrays.sort(order, Comparator.comparingDouble((Integer i) ->
                    sampleCount[i] > 0 ? sumMs[i] / sampleCount[i] : 0.0).reversed());

            StringBuilder sb = new StringBuilder(2048);
            sb.append("JingZero Vulkan Hardware GPU Pass Breakdown (VkQueryPool 64-bit)\n");
            sb.append(String.format("%-28s %8s %9s %9s %9s %7s%n",
                    "PASS", "SAMPLES", "AVG_MS", "MIN_MS", "MAX_MS", "%TOTAL"));
            sb.append("-".repeat(78)).append('\n');
            for (int idx : order) {
                long c = sampleCount[idx];
                if (c == 0L) continue;
                double avg = sumMs[idx] / c;
                double pct = (totalAvg > 0.0001) ? (avg / totalAvg) * 100.0 : 0.0;
                sb.append(String.format("%-28s %8d %9.3f %9.3f %9.3f %6.1f%%%n",
                        ALL_PASSES[idx].label, c, avg, minMs[idx], maxMs[idx], pct));
            }
            Files.writeString(filePath, sb.toString(), StandardCharsets.UTF_8);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGpuProfiler] Failed writing report {}: {}", filePath, t.getMessage());
            return false;
        }
    }

    public enum GpuPass {
        TOTAL_FRAME("Frame::Total", false, 0.92f, 0.92f, 0.96f),
        TEX_UPLOAD("3D::TexUpload", false, 0.25f, 0.65f, 0.95f),
        ASYNC_COMPUTE("3D::AsyncCompute", false, 0.15f, 0.85f, 0.85f),
        BLAS_BUILD("3D::BlasBuild", false, 0.95f, 0.65f, 0.15f),
        MESHLET_GBUF("3D::MeshletGBuffer", false, 0.10f, 0.90f, 0.95f),
        MESHLET_SHADOW("3D::MeshletShadowMap", false, 0.95f, 0.85f, 0.15f),
        HWRT_UBO_SSBO("3D::UboAndInstanceSSBO", false, 0.75f, 0.55f, 0.25f),
        OPENVKL_ATMO("3D::OpenVKL_Atmo", false, 0.40f, 0.78f, 1.00f),
        FLUID_NS("3D::Fluid_NavierStokes", false, 0.10f, 0.95f, 0.70f),
        TLAS_BUILD("3D::TlasBuild", false, 1.00f, 0.50f, 0.10f),
        HWRT_TRACE("3D::HWRT_TraceRays", false, 0.92f, 0.25f, 0.95f),
        DENOISER_SVGF("3D::Denoiser_SVGF", false, 0.62f, 0.28f, 1.00f),
        GLARE_POST("3D::Glare_And_Post", false, 1.00f, 0.35f, 0.68f),
        HIZ_DOWNSAMPLE("3D::HiZ_Downsample", false, 0.15f, 0.75f, 0.75f),
        UPSCALER("3D::Upscaler_DLSS_XeSS", false, 0.45f, 1.00f, 0.20f),
        OFFSCREEN_2D("2D::Offscreen_Post_Blit", true, 0.95f, 0.90f, 0.20f),
        DRAWBRIDGE_2D("2D::DrawBridge_HUD_UI", true, 0.20f, 0.95f, 0.35f);

        public final String label;
        public final boolean is2D;
        public final float r, g, b;

        GpuPass(String label, boolean is2D, float r, float g, float b) {
            this.label = label;
            this.is2D = is2D;
            this.r = r;
            this.g = g;
            this.b = b;
        }
    }
}
