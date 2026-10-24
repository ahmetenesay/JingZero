package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * Universal CPU Architecture & SRAM Topology Engine.
 * <p>
 * Implements hardware-near CPU classification and telemetry for consumer architectures
 * spanning minimum Intel 7th Gen (Kaby Lake) / AMD 5th Gen (Zen / Ryzen 1000+) up to
 * modern Intel Arrow Lake Core Ultra (e.g. Core Ultra 5 245K) and AMD Ryzen 3D V-Cache (X3D).
 * <p>
 * Classifications:
 * <ul>
 *   <li>{@link #HOMOGENEOUS_SMT}: Homogeneous identical cores with SMT/HT (e.g. AMD Zen 1-5, Intel 7th-10th gen i7/i9)</li>
 *   <li>{@link #HOMOGENEOUS_NON_SMT}: Homogeneous identical cores without SMT/HT (e.g. Intel i7-9700K 8c/8t, i5-9600K 6c/6t, AMD non-SMT)</li>
 *   <li>{@link #HYBRID_SMT}: Heterogeneous P-Cores + E-Cores with SMT on P-Cores (e.g. Intel Alder Lake 12th Gen, Raptor Lake 13th/14th Gen)</li>
 *   <li>{@link #HYBRID_NON_SMT}: Heterogeneous P-Cores + E-Cores with NO SMT on any core (e.g. Intel Arrow Lake Core Ultra 200 series like 245K, 265K, 285K; Lunar Lake)</li>
 * </ul>
 * <p>
 * Also provides AMD 3D V-Cache (X3D) asymmetric topology awareness, SRAM cacheline alignment (64B/128B),
 * false sharing prevention buffers (128B), and SIMD AVX2/AVX-512 register boundary constraints.
 */
public final class CpuArchitecture {

    private static final Logger LOGGER = Logger.getLogger(CpuArchitecture.class.getName());

    public enum Type {
        HOMOGENEOUS_SMT("Homogeneous SMT (Identical Cores with Multi-Threading)"),
        HOMOGENEOUS_NON_SMT("Homogeneous Non-SMT (Identical Cores without Multi-Threading)"),
        HYBRID_SMT("Hybrid SMT (Heterogeneous P-Cores with HT + E-Cores)"),
        HYBRID_NON_SMT("Hybrid Non-SMT (Heterogeneous P-Cores + E-Cores without Multi-Threading)");

        private final String description;

        Type(String description) {
            this.description = description;
        }

        public String getDescription() {
            return description;
        }
    }

    // =========================================================================
    // SRAM, Register & Cache Hierarchy Optimization Boundaries
    // =========================================================================

    /** Standard x86_64 / ARM64 L1/L2 data cache line size (64 bytes) */
    public static final int CACHE_LINE_SIZE = 64;

    /** Adjacent cache line prefetch burst boundary (128 bytes) used by Intel/AMD hardware prefetchers */
    public static final int PREFETCH_CACHE_LINE_SIZE = 128;

    /** Contended padding width to eliminate false-sharing between concurrent CPU cachelines */
    public static final int FALSE_SHARING_PADDING = 128;

    /** AVX2 256-bit SIMD register alignment boundary (32 bytes) */
    public static final int SIMD_ALIGN_AVX2 = 32;

    /** AVX-512 512-bit SIMD register alignment boundary (64 bytes) */
    public static final int SIMD_ALIGN_AVX512 = 64;

    /** Standard virtual memory page size (4096 bytes) */
    public static final int PAGE_SIZE = 4096;

    // =========================================================================
    // Discovered Host CPU Architecture Metrics
    // =========================================================================

    private static final String CPU_NAME;
    private static final boolean IS_INTEL;
    private static final boolean IS_AMD;
    private static final boolean IS_ARM;

    private static final boolean IS_X3D;
    private static final boolean IS_DUAL_CCD_X3D;

    private static final int PHYSICAL_CORES;
    private static final int LOGICAL_CORES;
    private static final boolean HAS_HYBRID_CORE_TYPES;
    private static final boolean HAS_SMT;

    private static final Type ARCHITECTURE_TYPE;

    // oneTBB native topology handles
    private static final int NUMA_NODES_COUNT;
    private static final int CORE_TYPES_COUNT;
    private static final int P_CORE_TYPE_ID;
    private static final int E_CORE_TYPE_ID;

    static {
        TbbLoader.ensureLoaded();

        String rawCpu = HardwareMonitor.cpuName;
        if (rawCpu == null || rawCpu.isBlank()) {
            rawCpu = System.getenv("PROCESSOR_IDENTIFIER");
        }
        if (rawCpu == null || rawCpu.isBlank()) {
            rawCpu = "Unknown Host Processor";
        }
        CPU_NAME = rawCpu.trim();
        String upperName = CPU_NAME.toUpperCase(Locale.ROOT);

        IS_INTEL = upperName.contains("INTEL") || upperName.contains("CORE") || upperName.contains("XEON");
        IS_AMD = upperName.contains("AMD") || upperName.contains("RYZEN") || upperName.contains("EPYC") || upperName.contains("THREADRIPPER");
        IS_ARM = HardwareMonitor.IS_ARM || upperName.contains("ARM") || upperName.contains("SNAPDRAGON") || upperName.contains("APPLE");

        // AMD 3D V-Cache (X3D) Detection
        boolean x3d = upperName.contains("X3D") || upperName.contains("3D V-CACHE");
        boolean dualCcdX3d = false;
        if (x3d) {
            // Models like 7900X3D, 7950X3D, 9900X3D, 9950X3D have dual CCDs (1 cache CCD + 1 frequency CCD)
            dualCcdX3d = upperName.contains("7900") || upperName.contains("7950")
                    || upperName.contains("9900") || upperName.contains("9950");
        }
        IS_X3D = x3d;
        IS_DUAL_CCD_X3D = dualCcdX3d;

        int logical = Runtime.getRuntime().availableProcessors();
        LOGICAL_CORES = Math.max(1, logical);

        // Native oneTBB topology probe
        int numaCount = 1;
        int coreTypes = 1;
        int pCore = -1;
        int eCore = -1;

        if (TbbLoader.isLoaded()) {
            try {
                numaCount = Math.max(1, TBBNative.tbb_info_numa_nodes_count());
                coreTypes = Math.max(1, TBBNative.tbb_info_core_types_count());

                if (coreTypes > 1) {
                    // TBB indexes core types: type 0 is usually the highest performance (P-Core), type 1 is Efficient (E-Core)
                    pCore = TBBNative.tbb_info_core_type_id(0);
                    eCore = TBBNative.tbb_info_core_type_id(1);
                } else if (coreTypes == 1) {
                    pCore = TBBNative.tbb_info_core_type_id(0);
                    eCore = pCore;
                }
            } catch (Throwable t) {
                LOGGER.fine("[CpuArchitecture] TBB topology probe fallback: " + t.getMessage());
            }
        }

        NUMA_NODES_COUNT = numaCount;
        CORE_TYPES_COUNT = coreTypes;
        P_CORE_TYPE_ID = pCore;
        E_CORE_TYPE_ID = eCore;

        boolean hybrid = coreTypes > 1 || upperName.contains("ULTRA") || upperName.contains("LAKE");

        // Detect Arrow Lake / Core Ultra 200 (e.g. 245K, 265K, 285K)
        boolean isArrowLake = upperName.contains("245K") || upperName.contains("265K") || upperName.contains("285K")
                || (upperName.contains("ULTRA") && (upperName.contains("200") || upperName.contains("SERIES")));

        // SMT Detection
        boolean smt;
        if (isArrowLake) {
            // Arrow Lake P-cores (Lion Cove) and E-cores (Skymont) do not have HyperThreading!
            smt = false;
            hybrid = true;
        } else if (hybrid) {
            // For older Alder/Raptor Lake, P-cores have HT (logical cores > physical cores)
            // E.g. 13700K has 8P+8E = 16 physical cores, 24 logical threads.
            smt = true;
        } else {
            // Homogeneous CPUs
            if (upperName.contains("9700K") || upperName.contains("9600K") || upperName.contains("8600K") || upperName.contains("9400")) {
                smt = false;
            } else {
                smt = true; // Modern AMD Zen & Intel with HT enabled
            }
        }

        HAS_HYBRID_CORE_TYPES = hybrid;
        HAS_SMT = smt;

        // Compute estimated physical core count
        if (hybrid) {
            if (isArrowLake) {
                PHYSICAL_CORES = LOGICAL_CORES; // 1:1 mapping (14c/14t on 245K, 20c/20t on 265K, 24c/24t on 285K)
            } else {
                // Alder / Raptor Lake: each P-core has 2 threads, E-core has 1 thread
                // Approximate if not queried directly
                PHYSICAL_CORES = Math.max(1, (int) Math.round(LOGICAL_CORES * 0.7));
            }
        } else {
            PHYSICAL_CORES = smt ? Math.max(1, LOGICAL_CORES / 2) : LOGICAL_CORES;
        }

        // Determine Final Architecture Enum
        if (hybrid) {
            ARCHITECTURE_TYPE = smt ? Type.HYBRID_SMT : Type.HYBRID_NON_SMT;
        } else {
            ARCHITECTURE_TYPE = smt ? Type.HOMOGENEOUS_SMT : Type.HOMOGENEOUS_NON_SMT;
        }

        LOGGER.info(String.format(
                "[CpuArchitecture] Host Topology Online: '%s' | Class: %s | Physical=%d, Logical=%d | NUMA=%d, CoreTypes=%d (P=%d, E=%d) | X3D=%b (DualCCD=%b) | SMT=%b",
                CPU_NAME, ARCHITECTURE_TYPE.name(), PHYSICAL_CORES, LOGICAL_CORES, NUMA_NODES_COUNT, CORE_TYPES_COUNT,
                P_CORE_TYPE_ID, E_CORE_TYPE_ID, IS_X3D, IS_DUAL_CCD_X3D, HAS_SMT
        ));
    }

    private CpuArchitecture() {}

    public static Type getArchitectureType() {
        return ARCHITECTURE_TYPE;
    }

    public static String getCpuName() {
        return CPU_NAME;
    }

    public static boolean isIntel() {
        return IS_INTEL;
    }

    public static boolean isAmd() {
        return IS_AMD;
    }

    public static boolean isArm() {
        return IS_ARM;
    }

    public static boolean isX3d() {
        return IS_X3D;
    }

    public static boolean isDualCcdX3d() {
        return IS_DUAL_CCD_X3D;
    }

    public static int getPhysicalCores() {
        return PHYSICAL_CORES;
    }

    public static int getLogicalCores() {
        return LOGICAL_CORES;
    }

    public static boolean hasHybridCoreTypes() {
        return HAS_HYBRID_CORE_TYPES;
    }

    public static boolean hasSmt() {
        return HAS_SMT;
    }

    public static int getNumaNodesCount() {
        return NUMA_NODES_COUNT;
    }

    public static int getCoreTypesCount() {
        return CORE_TYPES_COUNT;
    }

    public static int getPCoreTypeId() {
        return P_CORE_TYPE_ID;
    }

    public static int getECoreTypeId() {
        return E_CORE_TYPE_ID;
    }

    /**
     * Queries TBB's default concurrency constraint for a specific NUMA node and core type.
     */
    public static int queryConcurrency(int numaId, int coreType, int maxThreadsPerCore) {
        if (!TbbLoader.isLoaded()) {
            return LOGICAL_CORES;
        }
        try {
            return TBBNative.tbb_info_default_concurrency_constraints(numaId, coreType, maxThreadsPerCore, -1);
        } catch (Throwable t) {
            return LOGICAL_CORES;
        }
    }
}
