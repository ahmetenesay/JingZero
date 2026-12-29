package net.chiretallyn.jing_zero.ui.work;

import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import net.chiretallyn.jing_zero.threading.CpuThreadScheduler;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;
import java.util.Properties;

/**
 * Configuration and persistence for JingZero's CPU Work Strategy &amp; Thread Scheduling settings
 * ({@code tbbbind_2_5} hardware core binding vs Soft OS Focus assignment).
 */
public final class JZWorkStrategyConfig {

    /**
     * Primary soft OS core-focus hinting (SetThreadSelectedCpuSets + QoS) with full TBB work-stealing.
     */
    public static final int STRATEGY_SOFT_OS_FOCUS = 0;

    /**
     * Hardware core_type binding via Intel oneTBB {@code tbbbind_2_5} topology constraints.
     */
    public static final int STRATEGY_TBBBIND_2_5 = 1;

    // BLAS Batch Size Policies
    public static final int BLAS_BATCH_AUTO = 0;
    public static final int BLAS_BATCH_MANUAL = 1;

    // Coalesced TLAS Static Commit Wave Modes
    public static final int TLAS_WAVE_INSTANT = 0;
    public static final int TLAS_WAVE_BALANCED = 1;
    public static final int TLAS_WAVE_AGGRESSIVE = 2;
    public static final int TLAS_WAVE_BURST_END = 3;
    public static final int TLAS_WAVE_CUSTOM = 4;

    private static final Path CONFIG_PATH = Paths.get("config", "jing_zero_work_strategy.properties");
    private static volatile JZWorkStrategyConfig instance;

    /**
     * 0 = Soft OS Focus (default), 1 = tbbbind_2_5
     */
    public int strategyMode = STRATEGY_SOFT_OS_FOCUS;

    /**
     * Enables adaptive server tick priority escalation under TPS pressure.
     */
    public boolean adaptiveTickPriorityBoost = true;

    /**
     * Allows cross-tier TBB work-stealing across P/E/LP-E cores during burst stalls.
     */
    public boolean hybridWorkStealing = true;

    // --- Tab 2: Chunk & RT Streaming (Intel oneTBB + 3-Queue Async Vulkan BLAS/TLAS) ---

    /**
     * Enables full Intel oneTBB parallel chunk I/O prefetch, lock-free snapshot &amp; bitboard greedy meshing,
     * and eliminates duplicate per-section terrain BLAS builds.
     */
    public boolean tbbParallelChunkLoading = true;

    /**
     * Global TBB max_allowed_parallelism cap: 0 = Auto (ALL logical cores, HT/SMT topology-aware),
     * or explicit 1..logicalCores.
     */
    public int tbbGlobalMaxParallelism = 0;

    /**
     * TBB concurrent chunk meshing worker cap: 0 = Auto (ALL logical cores), or explicit 1..logicalCores.
     */
    public int tbbChunkWorkerBudget = 0;

    /**
     * TBB concurrent worldgen &amp; region prefetch worker cap: 0 = Auto (ALL logical cores), or explicit 1..logicalCores.
     */
    public int tbbWorldGenWorkerBudget = 0;

    /**
     * TBB concurrent Distant Horizons LOD worker cap: 0 = Auto (ALL logical cores), or explicit 1..logicalCores.
     */
    public int tbbDhWorkerBudget = 0;

    /**
     * TBB concurrent physics / BEPU simulation worker cap: 0 = Auto (ALL logical cores), or explicit 1..logicalCores.
     */
    public int tbbPhysicsWorkerBudget = 0;

    /**
     * TBB concurrent Zstd / SQLite WAL storage worker cap: 0 = Auto (ALL logical cores), or explicit 1..logicalCores.
     */
    public int tbbIoStorageWorkerBudget = 0;

    /**
     * Offloads batched OMM + BLAS builds and static BLAS compactions onto dedicated Vulkan Async Compute Queue 2
     * using 1-frame pipelined timeline semaphore sync (0ms Queue 0 stall).
     */
    public boolean asyncComputeBlasEnabled = true;

    /**
     * 0 = Auto Adaptive (GPU timestamp + queue depth + scratch byte budget), 1 = Manual fixed cap.
     */
    public int blasBatchPolicy = BLAS_BATCH_AUTO;

    /**
     * Manual BLAS builds per batch when {@code blasBatchPolicy == BLAS_BATCH_MANUAL} (range 4..64).
     */
    public int blasManualBatchSize = 16;

    /**
     * Coalesced TLAS static chunk commit wave profile:
     * 0 = Instant, 1 = Balanced Wave (16 chunks / 150ms), 2 = Aggressive Bulk (48 chunks / 350ms),
     * 3 = Burst-End Only (128 chunks / 750ms), 4 = Custom.
     */
    public int tlasCommitWaveMode = TLAS_WAVE_BALANCED;

    /**
     * Custom wave chunk accumulation threshold (4..128) when {@code tlasCommitWaveMode == TLAS_WAVE_CUSTOM}.
     */
    public int tlasWaveChunkThreshold = 16;

    /**
     * Custom wave max accumulation delay in milliseconds (50..1000) when {@code tlasCommitWaveMode == TLAS_WAVE_CUSTOM}.
     */
    public int tlasWaveMaxDelayMs = 150;

    private JZWorkStrategyConfig() {
        load();
        applyToEngine();
    }

    private JZWorkStrategyConfig(boolean skipLoad) {
        if (!skipLoad) {
            load();
        }
    }

    public static JZWorkStrategyConfig getInstance() {
        JZWorkStrategyConfig cur = instance;
        if (cur == null) {
            synchronized (JZWorkStrategyConfig.class) {
                cur = instance;
                if (cur == null) {
                    cur = new JZWorkStrategyConfig();
                    instance = cur;
                }
            }
        }
        return cur;
    }

    private static int parseInt(String val, int def, int min, int max) {
        if (val == null) return def;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(val.trim())));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static boolean parseBool(String val, boolean def) {
        if (val == null) return def;
        return Boolean.parseBoolean(val.trim());
    }

    public boolean isTbbBindSelected() {
        return strategyMode == STRATEGY_TBBBIND_2_5;
    }

    public String getEffectiveActiveModeLabel() {
        if (strategyMode == STRATEGY_TBBBIND_2_5) {
            return CpuArchitecture.isTbbBindActive()
                    ? "tbbbind_2_5 (Active)"
                    : "tbbbind_2_5 (Unavailable - OS Default)";
        }
        return CpuThreadScheduler.isSoftCoreFocusHintingAvailable()
                ? "Soft OS Focus (SetThreadSelectedCpuSets + Work-Steal)"
                : (CpuArchitecture.isTbbBindActive() ? "tbbbind_2_5 (Auto Fallback)" : "Unconstrained TBB");
    }

    public static int getMaxLogicalThreadBudget() {
        return Math.max(1, CpuArchitecture.getLogicalCores());
    }

    private static int resolveBudget(int raw) {
        int max = getMaxLogicalThreadBudget();
        return (raw <= 0) ? max : Math.max(1, Math.min(max, raw));
    }

    public int getEffectiveGlobalParallelism() {
        return resolveBudget(tbbGlobalMaxParallelism);
    }

    public int getEffectiveTbbChunkWorkers() {
        return resolveBudget(tbbChunkWorkerBudget);
    }

    public int getEffectiveTbbWorldGenWorkers() {
        return resolveBudget(tbbWorldGenWorkerBudget);
    }

    public int getEffectiveTbbDhWorkers() {
        return resolveBudget(tbbDhWorkerBudget);
    }

    public int getEffectiveTbbPhysicsWorkers() {
        return resolveBudget(tbbPhysicsWorkerBudget);
    }

    public int getEffectiveTbbIoStorageWorkers() {
        return resolveBudget(tbbIoStorageWorkerBudget);
    }

    public int getEffectiveTlasWaveChunkThreshold() {
        return switch (tlasCommitWaveMode) {
            case TLAS_WAVE_INSTANT -> 1;
            case TLAS_WAVE_BALANCED -> 16;
            case TLAS_WAVE_AGGRESSIVE -> 48;
            case TLAS_WAVE_BURST_END -> 128;
            default -> Math.max(4, Math.min(128, tlasWaveChunkThreshold));
        };
    }

    public int getEffectiveTlasWaveMaxDelayMs() {
        return switch (tlasCommitWaveMode) {
            case TLAS_WAVE_INSTANT -> 0;
            case TLAS_WAVE_BALANCED -> 150;
            case TLAS_WAVE_AGGRESSIVE -> 350;
            case TLAS_WAVE_BURST_END -> 750;
            default -> Math.max(50, Math.min(1000, tlasWaveMaxDelayMs));
        };
    }

    public void applyToEngine() {
        int maxLog = getMaxLogicalThreadBudget();
        strategyMode = (strategyMode == STRATEGY_TBBBIND_2_5) ? STRATEGY_TBBBIND_2_5 : STRATEGY_SOFT_OS_FOCUS;
        tbbGlobalMaxParallelism = Math.max(0, Math.min(maxLog, tbbGlobalMaxParallelism));
        tbbChunkWorkerBudget = Math.max(0, Math.min(maxLog, tbbChunkWorkerBudget));
        tbbWorldGenWorkerBudget = Math.max(0, Math.min(maxLog, tbbWorldGenWorkerBudget));
        tbbDhWorkerBudget = Math.max(0, Math.min(maxLog, tbbDhWorkerBudget));
        tbbPhysicsWorkerBudget = Math.max(0, Math.min(maxLog, tbbPhysicsWorkerBudget));
        tbbIoStorageWorkerBudget = Math.max(0, Math.min(maxLog, tbbIoStorageWorkerBudget));
        blasBatchPolicy = (blasBatchPolicy == BLAS_BATCH_MANUAL) ? BLAS_BATCH_MANUAL : BLAS_BATCH_AUTO;
        blasManualBatchSize = Math.max(4, Math.min(64, blasManualBatchSize));
        tlasCommitWaveMode = Math.max(TLAS_WAVE_INSTANT, Math.min(TLAS_WAVE_CUSTOM, tlasCommitWaveMode));
        tlasWaveChunkThreshold = Math.max(4, Math.min(128, tlasWaveChunkThreshold));
        tlasWaveMaxDelayMs = Math.max(50, Math.min(1000, tlasWaveMaxDelayMs));
        CpuThreadScheduler.setPreferTbbBindMode(strategyMode == STRATEGY_TBBBIND_2_5);
        TbbTaskArena.setPreferredWorkStrategy(strategyMode);
        TbbThreadingBridge.applyGlobalMaxParallelism(getEffectiveGlobalParallelism());
    }

    public void copyFrom(JZWorkStrategyConfig other) {
        if (other == null) return;
        this.strategyMode = other.strategyMode;
        this.adaptiveTickPriorityBoost = other.adaptiveTickPriorityBoost;
        this.hybridWorkStealing = other.hybridWorkStealing;
        this.tbbGlobalMaxParallelism = other.tbbGlobalMaxParallelism;
        this.tbbParallelChunkLoading = other.tbbParallelChunkLoading;
        this.tbbChunkWorkerBudget = other.tbbChunkWorkerBudget;
        this.tbbWorldGenWorkerBudget = other.tbbWorldGenWorkerBudget;
        this.tbbDhWorkerBudget = other.tbbDhWorkerBudget;
        this.tbbPhysicsWorkerBudget = other.tbbPhysicsWorkerBudget;
        this.tbbIoStorageWorkerBudget = other.tbbIoStorageWorkerBudget;
        this.asyncComputeBlasEnabled = other.asyncComputeBlasEnabled;
        this.blasBatchPolicy = other.blasBatchPolicy;
        this.blasManualBatchSize = other.blasManualBatchSize;
        this.tlasCommitWaveMode = other.tlasCommitWaveMode;
        this.tlasWaveChunkThreshold = other.tlasWaveChunkThreshold;
        this.tlasWaveMaxDelayMs = other.tlasWaveMaxDelayMs;
    }

    public JZWorkStrategyConfig snapshot() {
        JZWorkStrategyConfig snap = new JZWorkStrategyConfig(true);
        snap.copyFrom(this);
        return snap;
    }

    public void resetDefaults() {
        this.strategyMode = STRATEGY_SOFT_OS_FOCUS;
        this.adaptiveTickPriorityBoost = true;
        this.hybridWorkStealing = true;
        this.tbbGlobalMaxParallelism = 0;
        this.tbbParallelChunkLoading = true;
        this.tbbChunkWorkerBudget = 0;
        this.tbbWorldGenWorkerBudget = 0;
        this.tbbDhWorkerBudget = 0;
        this.tbbPhysicsWorkerBudget = 0;
        this.tbbIoStorageWorkerBudget = 0;
        this.asyncComputeBlasEnabled = true;
        this.blasBatchPolicy = BLAS_BATCH_AUTO;
        this.blasManualBatchSize = 16;
        this.tlasCommitWaveMode = TLAS_WAVE_BALANCED;
        this.tlasWaveChunkThreshold = 16;
        this.tlasWaveMaxDelayMs = 150;
    }

    public void load() {
        java.util.Map<String, String> entries = JZUnifiedXmlConfig.readSectionWithLegacyFallback("workStrategy", CONFIG_PATH);
        if (entries.isEmpty()) {
            return;
        }
        Properties p = JZUnifiedXmlConfig.toProperties(entries);
        int maxLog = getMaxLogicalThreadBudget();
        try {
            strategyMode = parseInt(p.getProperty("strategyMode"), STRATEGY_SOFT_OS_FOCUS, 0, 1);
            adaptiveTickPriorityBoost = parseBool(p.getProperty("adaptiveTickPriorityBoost"), true);
            hybridWorkStealing = parseBool(p.getProperty("hybridWorkStealing"), true);
            tbbGlobalMaxParallelism = parseInt(p.getProperty("tbbGlobalMaxParallelism"), 0, 0, maxLog);
            tbbParallelChunkLoading = parseBool(p.getProperty("tbbParallelChunkLoading"), true);
            tbbChunkWorkerBudget = parseInt(p.getProperty("tbbChunkWorkerBudget"), 0, 0, maxLog);
            tbbWorldGenWorkerBudget = parseInt(p.getProperty("tbbWorldGenWorkerBudget"), 0, 0, maxLog);
            tbbDhWorkerBudget = parseInt(p.getProperty("tbbDhWorkerBudget"), 0, 0, maxLog);
            tbbPhysicsWorkerBudget = parseInt(p.getProperty("tbbPhysicsWorkerBudget"), 0, 0, maxLog);
            tbbIoStorageWorkerBudget = parseInt(p.getProperty("tbbIoStorageWorkerBudget"), 0, 0, maxLog);
            asyncComputeBlasEnabled = parseBool(p.getProperty("asyncComputeBlasEnabled"), true);
            blasBatchPolicy = parseInt(p.getProperty("blasBatchPolicy"), BLAS_BATCH_AUTO, 0, 1);
            blasManualBatchSize = parseInt(p.getProperty("blasManualBatchSize"), 16, 4, 64);
            tlasCommitWaveMode = parseInt(p.getProperty("tlasCommitWaveMode"), TLAS_WAVE_BALANCED, 0, 4);
            tlasWaveChunkThreshold = parseInt(p.getProperty("tlasWaveChunkThreshold"), 16, 4, 128);
            tlasWaveMaxDelayMs = parseInt(p.getProperty("tlasWaveMaxDelayMs"), 150, 50, 1000);
        } catch (RuntimeException ignored) {
        }
    }

    public void save() {
        applyToEngine();
        try {
            Properties p = new Properties();
            p.setProperty("strategyMode", Integer.toString(strategyMode));
            p.setProperty("adaptiveTickPriorityBoost", Boolean.toString(adaptiveTickPriorityBoost));
            p.setProperty("hybridWorkStealing", Boolean.toString(hybridWorkStealing));
            p.setProperty("tbbGlobalMaxParallelism", Integer.toString(tbbGlobalMaxParallelism));
            p.setProperty("tbbParallelChunkLoading", Boolean.toString(tbbParallelChunkLoading));
            p.setProperty("tbbChunkWorkerBudget", Integer.toString(tbbChunkWorkerBudget));
            p.setProperty("tbbWorldGenWorkerBudget", Integer.toString(tbbWorldGenWorkerBudget));
            p.setProperty("tbbDhWorkerBudget", Integer.toString(tbbDhWorkerBudget));
            p.setProperty("tbbPhysicsWorkerBudget", Integer.toString(tbbPhysicsWorkerBudget));
            p.setProperty("tbbIoStorageWorkerBudget", Integer.toString(tbbIoStorageWorkerBudget));
            p.setProperty("asyncComputeBlasEnabled", Boolean.toString(asyncComputeBlasEnabled));
            p.setProperty("blasBatchPolicy", Integer.toString(blasBatchPolicy));
            p.setProperty("blasManualBatchSize", Integer.toString(blasManualBatchSize));
            p.setProperty("tlasCommitWaveMode", Integer.toString(tlasCommitWaveMode));
            p.setProperty("tlasWaveChunkThreshold", Integer.toString(tlasWaveChunkThreshold));
            p.setProperty("tlasWaveMaxDelayMs", Integer.toString(tlasWaveMaxDelayMs));
            JZUnifiedXmlConfig.writeSection("workStrategy", JZUnifiedXmlConfig.fromProperties(p));
        } catch (RuntimeException ignored) {
        }
    }
}
