package net.chiretallyn.jing_zero.threading;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * <h1>HybridCoreFocusPolicy</h1>
 * Unified Soft Core-Focus Hinting &amp; oneTBB Work-Stealing Workload Registry for Hybrid,
 * Tri-Hybrid, Dual-CCD X3D, and Homogeneous CPUs.
 * <p>
 * <b>Core Philosophy (Soft Hinting over Hard Pinning):</b>
 * <ul>
 *   <li>Hard OS core affinity masks ({@code SetThreadAffinityMask} / {@code tbbbind_2_5 core_type != -1})
 *       cause pipeline stalls whenever hardware interrupts, OS drivers, or frame bursts pile onto P-cores.</li>
 *   <li>Instead, JingZero leaves all oneTBB arenas open to full work-stealing ({@code core_type = -1})
 *       while applying <i>soft</i> OS Thread Director core-focus hints ({@code SetThreadSelectedCpuSets}
 *       + Windows HighQoS / EcoQoS) via {@link CpuThreadScheduler}.</li>
 *   <li>Each subsystem naturally gravitates toward its ideal core tier (P-Core, P+E Compute, E-Core,
 *       or LP-E Island), yet idle E-cores freely steal stalled P-core work (and idle P-cores assist
 *       E-core bursts) to eliminate latency spikes and maximize utilization.</li>
 * </ul>
 */
public final class HybridCoreFocusPolicy {

    private static final EnumMap<WorkloadKind, FocusSpec> SPECS = new EnumMap<>(WorkloadKind.class);

    static {
        for (WorkloadKind kind : WorkloadKind.values()) {
            SPECS.put(kind, new FocusSpec(
                    kind,
                    kind.defaultFocusTier,
                    kind.defaultRole,
                    kind.workStealPolicy,
                    kind.rationale));
        }
    }

    private HybridCoreFocusPolicy() {
    }

    public static FocusSpec specOf(WorkloadKind kind) {
        return SPECS.get(kind);
    }

    public static Map<WorkloadKind, FocusSpec> allSpecs() {
        return java.util.Collections.unmodifiableMap(SPECS);
    }

    public static TbbTaskArena arenaFor(WorkloadKind kind) {
        if (kind == null) {
            return TbbTaskArena.COMPUTE_ARENA;
        }
        return switch (kind.defaultFocusTier) {
            case P_CORE_FOCUS -> (kind.defaultRole == CpuThreadScheduler.ThreadRole.AUDIO_REALTIME)
                    ? TbbTaskArena.AUDIO_ARENA
                    : TbbTaskArena.RENDER_ARENA;
            case ALL_COMPUTE_WORK_STEAL -> TbbTaskArena.COMPUTE_ARENA;
            case E_CORE_FOCUS -> TbbTaskArena.BACKGROUND_ARENA;
            case LPE_OR_E_FOCUS -> (kind == WorkloadKind.HARDWARE_TELEMETRY_AND_MONITOR)
                    ? TbbTaskArena.LOW_POWER_ISLAND_ARENA
                    : TbbTaskArena.IO_ARENA;
        };
    }

    /**
     * Executes {@code task} synchronously in the soft-hinted arena assigned to {@code kind}.
     */
    public static void executeWithFocus(WorkloadKind kind, Runnable task) {
        if (task == null) return;
        arenaFor(kind).execute(task);
    }

    /**
     * Executes {@code supplier} synchronously in the soft-hinted arena assigned to {@code kind}.
     */
    public static <T> T executeWithFocus(WorkloadKind kind, Supplier<T> supplier) {
        if (supplier == null) return null;
        return arenaFor(kind).execute(supplier);
    }

    /**
     * Enqueues {@code task} asynchronously onto the soft-hinted arena assigned to {@code kind}.
     */
    public static void enqueueWithFocus(WorkloadKind kind, Runnable task) {
        if (task == null) return;
        arenaFor(kind).enqueue(task);
    }

    /**
     * Formats a compact diagnostic table of all engine workloads and their hybrid focus policy.
     */
    public static String formatFocusSummary() {
        StringBuilder sb = new StringBuilder(1024);
        String mode = TbbTaskArena.isSoftCoreFocusHintingEnabled()
                ? "SOFT_OS_HINT_PRIMARY"
                : (TbbTaskArena.isTbbBindFallbackActive() ? "TBBBIND_2_5_FALLBACK" : "UNCONSTRAINED");
        sb.append("Arch=").append(CpuArchitecture.getArchitectureType())
                .append(" (P=").append(CpuArchitecture.getPCoreCount())
                .append(", E=").append(CpuArchitecture.getECoreCount())
                .append(", LP-E=").append(CpuArchitecture.getLpeCoreCount())
                .append(", mode=").append(mode)
                .append(")\n");
        for (WorkloadKind kind : WorkloadKind.values()) {
            sb.append(" - ").append(kind.name())
                    .append(" => focus=").append(kind.defaultFocusTier)
                    .append(", role=").append(kind.defaultRole)
                    .append(", spill=").append(kind.workStealPolicy)
                    .append('\n');
        }
        return sb.toString();
    }

    public enum CoreFocusTier {
        /**
         * Soft preference for primary physical P-Cores (or 3D V-Cache CCD) via {@code SetThreadSelectedCpuSets}
         * + HighQoS, with TBB {@code core_type = -1} so idle E-Cores can steal on P-Core IRQ/burst stalls.
         */
        P_CORE_FOCUS,
        /**
         * Full-width P+E compute-tile TBB work-stealing + HighQoS (excludes slow LP-E stragglers on Tri-Hybrid).
         */
        ALL_COMPUTE_WORK_STEAL,
        /**
         * Soft preference for Compute-Tile E-Cores (or non-V-Cache CCD) + EcoQoS, spilling to idle P-Cores on bursts.
         */
        E_CORE_FOCUS,
        /**
         * Soft preference for LP-E SoC Island (Tri-Hybrid) or E-Cores + EcoQoS for continuous I/O and telemetry.
         */
        LPE_OR_E_FOCUS
    }

    public enum WorkStealSpillPolicy {
        /**
         * Primary thread stays P-focused; parallel helper tasks may be stolen by idle E-Cores on IRQ/saturation.
         */
        E_CORE_SPILL_ON_STALL,
        /**
         * Full symmetric oneTBB work-stealing across all P+E cores with zero hard barrier.
         */
        SYMMETRIC_PE_STEAL,
        /**
         * Starts on E-Cores to keep P-Cores cool for frame pacing; idle P-Cores may steal during loading bursts.
         */
        IDLE_P_CORE_ASSIST,
        /**
         * Background/I/O throttled to LP-E/E-Cores; spills to any idle E-Core under WAL/IO queue spikes.
         */
        LOW_POWER_SPILL_TO_E
    }

    public enum WorkloadKind {
        VULKAN_GPU_FEED(
                CoreFocusTier.P_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS,
                WorkStealSpillPolicy.E_CORE_SPILL_ON_STALL,
                "Vulkan queue submit, present, descriptor updates, frame pacing"),
        VULKAN_GEOMETRY_BLAS_TLAS(
                CoreFocusTier.P_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS,
                WorkStealSpillPolicy.E_CORE_SPILL_ON_STALL,
                "Secondary command recording, meshlet/DIBSS culling, BLAS/TLAS prep"),
        SKIA_UI_AND_F3_OVERLAY(
                CoreFocusTier.P_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS,
                WorkStealSpillPolicy.E_CORE_SPILL_ON_STALL,
                "Skia 2D Ganesh/Raster UI, tooltips, font shaping, F3 telemetry"),
        INPUT_AND_WINDOW_PUMP(
                CoreFocusTier.P_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS,
                WorkStealSpillPolicy.E_CORE_SPILL_ON_STALL,
                "GLFW/SDL3 input polling and zero-jitter cursor/controller events"),
        SERVER_TICK_4COLOR_DAG(
                CoreFocusTier.ALL_COMPUTE_WORK_STEAL,
                CpuThreadScheduler.ThreadRole.SERVER_TICK_ADAPTIVE,
                WorkStealSpillPolicy.SYMMETRIC_PE_STEAL,
                "4-color spatial checkerboard chunk/entity ticks + lock-free DAG"),
        BEPU_PHYSICS_AND_LEASH(
                CoreFocusTier.ALL_COMPUTE_WORK_STEAL,
                CpuThreadScheduler.ThreadRole.COMPUTE_PARALLEL,
                WorkStealSpillPolicy.SYMMETRIC_PE_STEAL,
                "BEPUphysics v2 solver, 64-segment leash constraints, broadphase"),
        MINIAUDIO_REALTIME_DSP(
                CoreFocusTier.P_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.AUDIO_REALTIME,
                WorkStealSpillPolicy.E_CORE_SPILL_ON_STALL,
                "Miniaudio WASAPI/ALSA callback, HRTF/DSP mixing (prio < Render)"),
        EMBREE4_ACOUSTIC_RAYTRACING(
                CoreFocusTier.P_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.AUDIO_REALTIME,
                WorkStealSpillPolicy.E_CORE_SPILL_ON_STALL,
                "Embree 4 CPU acoustic ray tracing, occlusion, reverb probes"),
        MKL_NOISE_AND_WORLDGEN(
                CoreFocusTier.ALL_COMPUTE_WORK_STEAL,
                CpuThreadScheduler.ThreadRole.COMPUTE_PARALLEL,
                WorkStealSpillPolicy.SYMMETRIC_PE_STEAL,
                "Intel oneMKL VML/BLAS noise, density functions, biome generation"),
        CHUNK_GREEDY_MESH_AND_SVO(
                CoreFocusTier.ALL_COMPUTE_WORK_STEAL,
                CpuThreadScheduler.ThreadRole.COMPUTE_PARALLEL,
                WorkStealSpillPolicy.SYMMETRIC_PE_STEAL,
                "Chunk greedy meshing, light propagation, SVO/visibility builds"),
        DISTANT_HORIZONS_LOD_GEN(
                CoreFocusTier.E_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER,
                WorkStealSpillPolicy.IDLE_P_CORE_ASSIST,
                "64x64 Distant Horizons LOD generation, height/palette sampling"),
        SQLITE_WAL_AND_ZSTD_LIVE_IO(
                CoreFocusTier.LPE_OR_E_FOCUS,
                CpuThreadScheduler.ThreadRole.IO_LOW_POWER,
                WorkStealSpillPolicy.LOW_POWER_SPILL_TO_E,
                "SQLite WAL async chunk read/write + streaming Zstd CCtx/DCtx"),
        ZSTD_SOLID_JZPACK_FINALPACK(
                CoreFocusTier.E_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER,
                WorkStealSpillPolicy.IDLE_P_CORE_ASSIST,
                "High-ratio solid .jzpack dictionary training & final-pack archiving"),
        CHUNK_DATA_REPAIR_AI(
                CoreFocusTier.E_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER,
                WorkStealSpillPolicy.IDLE_P_CORE_ASSIST,
                "4-stage Zstd bitstream carving, NBT repair, spatial reconstruction"),
        KTX2_UASTC_ASSET_TRANSCODE(
                CoreFocusTier.E_CORE_FOCUS,
                CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER,
                WorkStealSpillPolicy.IDLE_P_CORE_ASSIST,
                "KTX2 UASTC -> BC7/ASTC texture transcoding & mipmap staging"),
        HARDWARE_TELEMETRY_AND_MONITOR(
                CoreFocusTier.LPE_OR_E_FOCUS,
                CpuThreadScheduler.ThreadRole.IO_LOW_POWER,
                WorkStealSpillPolicy.LOW_POWER_SPILL_TO_E,
                "10ms hardware telemetry polling (CPU/GPU/RAM/temp sensors)");

        private final CoreFocusTier defaultFocusTier;
        private final CpuThreadScheduler.ThreadRole defaultRole;
        private final WorkStealSpillPolicy workStealPolicy;
        private final String rationale;

        WorkloadKind(CoreFocusTier focusTier,
                     CpuThreadScheduler.ThreadRole role,
                     WorkStealSpillPolicy spillPolicy,
                     String rationale) {
            this.defaultFocusTier = focusTier;
            this.defaultRole = role;
            this.workStealPolicy = spillPolicy;
            this.rationale = rationale;
        }

        public CoreFocusTier focusTier() {
            return defaultFocusTier;
        }

        public CpuThreadScheduler.ThreadRole role() {
            return defaultRole;
        }

        public WorkStealSpillPolicy spillPolicy() {
            return workStealPolicy;
        }

        public String rationale() {
            return rationale;
        }
    }

    public record FocusSpec(
            WorkloadKind workload,
            CoreFocusTier focusTier,
            CpuThreadScheduler.ThreadRole threadRole,
            WorkStealSpillPolicy spillPolicy,
            String rationale) {
    }
}
