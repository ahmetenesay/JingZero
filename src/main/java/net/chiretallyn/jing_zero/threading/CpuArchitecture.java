package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Universal CPU Architecture, 3-Tier Core Island &amp; bLLC / 3D V-Cache Topology Engine.
 * <p>
 * Implements bare-metal hardware CPU classification and cache-domain telemetry spanning from
 * Intel 7th Gen / AMD Zen 1 through Arrow Lake (Lion Cove + Skymont), AMD Ryzen 3D V-Cache (X3D),
 * ARM64/Apple Silicon, and next-generation <b>Intel Nova Lake (Family 18 / 0x12, Core Ultra Series 4, LGA 1954)</b>:
 * <ul>
 *   <li><b>3-Tier Hybrid Core Topology (Tri-Hybrid):</b>
 *     <ul>
 *       <li><b>P-Cores (Coyote Cove / Lion Cove):</b> Highest IPC, latency-critical render/HWRT/TLAS threads.</li>
 *       <li><b>E-Cores (Arctic Wolf / Skymont Compute-Tile cluster):</b> High-throughput parallel meshing, physics, SIMD (AVX10.2 on Nova Lake!).</li>
 *       <li><b>LP-E Cores (Arctic Wolf Low-Power SoC Island — 3rd Core Type):</b> Dedicated SoC/Hub die island (typically 4 cores)
 *           for background OS/telemetry/I/O tasks, isolated so they never wake or evict hot compute-tile cache lines.</li>
 *     </ul>
 *   </li>
 *   <li><b>Big Last Level Cache (Intel Nova Lake bLLC &amp; AMD 3D V-Cache X3D):</b>
 *     <ul>
 *       <li>Probed natively via Windows {@code kernel32!GetLogicalProcessorInformationEx}
 *           ({@code RelationProcessorCore}, {@code RelationCache}, {@code RelationProcessorDie}) and Linux {@code /sys/devices/system/cpu}.</li>
 *       <li>Detects single-tile <b>144 MB bLLC</b>, dual-compute-tile <b>288 MB bLLC</b> (2x 144 MB pools),
 *           asymmetric bLLC tiles (e.g. 144 MB bLLC tile + 36 MB standard LLC tile), and dual-compute-tile fabric boundaries.</li>
 *     </ul>
 *   </li>
 * </ul>
 */
public final class CpuArchitecture {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-CpuArch");

    public enum Type {
        HOMOGENEOUS_SMT("Homogeneous SMT (Identical Cores with Multi-Threading)"),
        HOMOGENEOUS_NON_SMT("Homogeneous Non-SMT (Identical Cores without Multi-Threading)"),
        HYBRID_SMT("Hybrid SMT (Heterogeneous P-Cores with HT + E-Cores)"),
        HYBRID_NON_SMT("Hybrid Non-SMT (Heterogeneous P-Cores + E-Cores without Multi-Threading)"),
        TRI_HYBRID_SMT("Tri-Hybrid SMT (P-Cores with HT + E-Cores + LP-E SoC Island Cores)"),
        TRI_HYBRID_NON_SMT("Tri-Hybrid Non-SMT (P-Cores + E-Cores + LP-E SoC Island Cores, e.g. Intel Nova Lake / Arrow Lake-H)");

        private final String description;

        Type(String description) {
            this.description = description;
        }

        public String getDescription() {
            return description;
        }

        public boolean isHybrid() {
            return this == HYBRID_SMT || this == HYBRID_NON_SMT
                    || this == TRI_HYBRID_SMT || this == TRI_HYBRID_NON_SMT;
        }

        public boolean isTriHybrid() {
            return this == TRI_HYBRID_SMT || this == TRI_HYBRID_NON_SMT;
        }

        public boolean hasSmt() {
            return this == HOMOGENEOUS_SMT || this == HYBRID_SMT || this == TRI_HYBRID_SMT;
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

    /** SSE / ARM64 NEON 128-bit SIMD register alignment boundary (16 bytes) */
    public static final int SIMD_ALIGN_SSE = 16;

    /** ARM64 NEON (ASIMD) 128-bit SIMD register alignment boundary (16 bytes) */
    public static final int SIMD_ALIGN_NEON = 16;

    /** AVX2 / AVX10.1-256 / AVX10.2-256 256-bit SIMD register alignment boundary (32 bytes) */
    public static final int SIMD_ALIGN_AVX2 = 32;

    /** AVX10.2 256-bit converged vector register alignment boundary (32 bytes) */
    public static final int SIMD_ALIGN_AVX10_256 = 32;

    /** AVX-512 / AVX10.1-512 / AVX10.2-512 512-bit SIMD register alignment boundary (64 bytes) */
    public static final int SIMD_ALIGN_AVX512 = 64;

    /** AVX10.2 512-bit converged vector register alignment boundary (64 bytes) */
    public static final int SIMD_ALIGN_AVX10_512 = 64;

    /** ARM64 SVE / SME scalable vector alignment boundary (64 bytes minimum) */
    public static final int SIMD_ALIGN_ARM_SVE = 64;

    /** Standard virtual memory page size (4096 bytes) */
    public static final int PAGE_SIZE = 4096;

    /** Threshold per L3 LLC cluster indicating Intel Nova Lake bLLC (144 MB) or AMD 3D V-Cache (96 MB+) */
    public static final long BIG_LLC_CLUSTER_THRESHOLD_BYTES = 96L * 1024L * 1024L;

    // Windows LOGICAL_PROCESSOR_RELATIONSHIP constants (verified against Windows SDK 10.0.26100.0 winnt.h)
    private static final int REL_PROCESSOR_CORE = 0;
    private static final int REL_CACHE          = 2;
    private static final int REL_PROCESSOR_DIE  = 5;
    private static final int LTP_PC_SMT         = 1;

    // =========================================================================
    // Discovered Host CPU Architecture & Cache-Domain Metrics
    // =========================================================================

    private static final String CPU_NAME;
    private static final boolean IS_INTEL;
    private static final boolean IS_AMD;
    private static final boolean IS_ARM;
    private static final boolean IS_NOVA_LAKE;
    private static final boolean IS_ARROW_LAKE;

    // Cache-domain (bLLC / AMD 3D V-Cache / Dual Compute Tile) telemetry
    private static final boolean IS_X3D;
    private static final boolean IS_DUAL_CCD_X3D;
    private static final boolean HAS_BLLC;
    private static final boolean IS_DUAL_TILE_BLLC;
    private static final boolean IS_ASYMMETRIC_BLLC;
    private static final boolean IS_DUAL_COMPUTE_TILE;
    private static final int COMPUTE_TILE_COUNT;
    private static final int L3_CLUSTER_COUNT;
    private static final long TOTAL_L1_DATA_BYTES;
    private static final long TOTAL_L1_INST_BYTES;
    private static final long TOTAL_L1_UNIFIED_BYTES;
    private static final long TOTAL_L2_CACHE_BYTES;
    private static final int L1D_WAYS;
    private static final int L1I_WAYS;
    private static final int L2_WAYS;
    private static final int L3_WAYS;
    private static final String SRAM_L1_DETAIL;
    private static final String SRAM_L2_DETAIL;
    private static final String SRAM_L3_DETAIL;
    private static final long TOTAL_L3_CACHE_BYTES;
    private static final long MAX_L3_CLUSTER_BYTES;
    private static final long MIN_L3_CLUSTER_BYTES;
    private static final int L3_CACHE_LINE_SIZE;

    // 3-tier Core Counts & Hardware Affinity Masks (SMT Primary vs Sibling aware)
    private static final int PHYSICAL_CORES;
    private static final int LOGICAL_CORES;
    private static final int P_CORE_COUNT;
    private static final int E_CORE_COUNT;
    private static final int LPE_CORE_COUNT;
    private static final boolean HAS_HYBRID_CORE_TYPES;
    private static final boolean HAS_LPE_ISLAND;
    private static final boolean HAS_SMT;
    private static final long ALL_CORES_AFFINITY_MASK;
    private static final long P_CORE_AFFINITY_MASK;
    private static final long P_CORE_PRIMARY_MASK;
    private static final long P_CORE_SIBLING_MASK;
    private static final long E_CORE_AFFINITY_MASK;
    private static final long LPE_CORE_AFFINITY_MASK;
    private static final long COMPUTE_TILE_AFFINITY_MASK;
    private static final long BLLC_AFFINITY_MASK;
    private static final long BLLC_PRIMARY_MASK;
    private static final long NON_BLLC_AFFINITY_MASK;

    // Windows Kernel CPU Set IDs (supports >64 logical cores & Windows 11 Thread Director soft pinning)
    private static final int[] P_CORE_CPU_SET_IDS;
    private static final int[] P_CORE_PRIMARY_CPU_SET_IDS;
    private static final int[] E_CORE_CPU_SET_IDS;
    private static final int[] LPE_CORE_CPU_SET_IDS;
    private static final int[] COMPUTE_TILE_CPU_SET_IDS;
    private static final int[] BLLC_PRIMARY_CPU_SET_IDS;
    private static final int[] NON_BLLC_CPU_SET_IDS;
    private static final int[] ALL_CPU_SET_IDS;

    private static final Type ARCHITECTURE_TYPE;
    private static final CpuIsaCapabilities ISA_CAPABILITIES;

    // oneTBB native topology handles (supports 3rd Core Type: LP-E Island & embedded tbbbind_2_5!)
    private static final int NUMA_NODES_COUNT;
    private static final int[] NUMA_NODE_IDS;
    private static final int CORE_TYPES_COUNT;
    private static final int P_CORE_TYPE_ID;
    private static final int E_CORE_TYPE_ID;
    private static final int LPE_CORE_TYPE_ID;
    private static final boolean TBB_BIND_ACTIVE;
    private static final String TBB_RUNTIME_VERSION;
    private static final int TBB_RUNTIME_INTERFACE_VERSION;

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

        // Probe ISA & CPUID Family/Model first (detects Intel Family 18 / 0x12 Nova Lake!)
        ISA_CAPABILITIES = CpuIsaCapabilities.probe(CPU_NAME);

        IS_INTEL = upperName.contains("INTEL") || upperName.contains("CORE") || upperName.contains("XEON")
                || ISA_CAPABILITIES.cpuFamily() == 18 || ISA_CAPABILITIES.cpuFamily() == 19;
        IS_AMD = upperName.contains("AMD") || upperName.contains("RYZEN") || upperName.contains("EPYC") || upperName.contains("THREADRIPPER");
        IS_ARM = HardwareMonitor.IS_ARM || upperName.contains("ARM") || upperName.contains("SNAPDRAGON") || upperName.contains("APPLE");

        IS_NOVA_LAKE = IS_INTEL && (
                ISA_CAPABILITIES.cpuFamily() == 18 /* Intel Family 18 (0x12): Nova Lake-S / H / HX / U / L */
                || upperName.contains("NOVA") || upperName.contains("NVL-")
                || upperName.contains("COYOTE COVE") || upperName.contains("ARCTIC WOLF")
                || (upperName.contains("ULTRA") && (upperName.contains(" 4") || upperName.contains("485")
                || upperName.contains("465") || upperName.contains("445") || upperName.contains("490")
                || upperName.contains("470") || upperName.contains("450")))
        );

        IS_ARROW_LAKE = IS_INTEL && !IS_NOVA_LAKE && (
                (ISA_CAPABILITIES.cpuFamily() == 6 && (ISA_CAPABILITIES.cpuModel() == 198 /* ARL-S 0xC6 */
                        || ISA_CAPABILITIES.cpuModel() == 197 /* ARL-H 0xC5 */
                        || ISA_CAPABILITIES.cpuModel() == 189 /* LNL 0xBD */))
                || upperName.contains("245K") || upperName.contains("265K") || upperName.contains("285K")
                || upperName.contains("245") || upperName.contains("265") || upperName.contains("285")
                || (upperName.contains("ULTRA") && (upperName.contains("200") || upperName.contains("SERIES 2")))
        );

        int logical = Runtime.getRuntime().availableProcessors();
        LOGICAL_CORES = Math.max(1, logical);

        // Bare-metal OS topology probe (Windows GetLogicalProcessorInformationEx / Linux sysfs)
        NativeTopologyProbe osProbe = HardwareMonitor.IS_WINDOWS
                ? probeWindowsTopology()
                : (HardwareMonitor.IS_LINUX ? probeLinuxTopology() : new NativeTopologyProbe());

        // Native oneTBB topology probe (supports 1, 2, or 3 core types: P, E, LP-E via tbbbind_2_5_embedded)
        int numaCount = 1;
        int[] numaIds = new int[]{0};
        int coreTypes = 1;
        int pCoreId = -1;
        int eCoreId = -1;
        int lpeCoreId = -1;
        String tbbVer = "unknown";
        int tbbIfaceVer = 0;

        if (TbbLoader.isLoaded()) {
            try {
                try {
                    MemorySegment verPtr = TBBNative.TBB_runtime_version();
                    if (verPtr != null && !verPtr.equals(MemorySegment.NULL)) {
                        tbbVer = verPtr.reinterpret(128L).getString(0L);
                    }
                    tbbIfaceVer = TBBNative.TBB_runtime_interface_version();
                } catch (Throwable ignored) {
                    try {
                        MemorySegment verPtr = TBBNative.tbb_get_runtime_version();
                        if (verPtr != null && !verPtr.equals(MemorySegment.NULL)) {
                            tbbVer = verPtr.reinterpret(128L).getString(0L);
                        }
                        tbbIfaceVer = TBBNative.tbb_get_runtime_interface_version();
                    } catch (Throwable ignored2) {
                    }
                }

                numaCount = Math.max(1, TBBNative.tbb_info_numa_nodes_count());
                numaIds = new int[numaCount];
                for (int i = 0; i < numaCount; i++) {
                    int nid = TBBNative.tbb_info_numa_node_id(i);
                    numaIds[i] = (nid >= 0) ? nid : i;
                }
                coreTypes = Math.max(1, TBBNative.tbb_info_core_types_count());

                // CRITICAL: Per Intel oneTBB spec, tbb::info::core_types() is sorted ASCENDING
                // from LEAST performant (index 0 = LP-E or E-Core) to MOST performant (index n-1 = P-Core)!
                if (coreTypes >= 3) {
                    lpeCoreId = TBBNative.tbb_info_core_type_id(0);
                    eCoreId   = TBBNative.tbb_info_core_type_id(1);
                    pCoreId = TBBNative.tbb_info_core_type_id(coreTypes - 1);
                } else if (coreTypes == 2) {
                    int id0 = TBBNative.tbb_info_core_type_id(0);
                    int id1 = TBBNative.tbb_info_core_type_id(1);
                    eCoreId = id0;
                    pCoreId = id1;
                    lpeCoreId = id0;
                    // Cross-check against OS core counts when P != E to guarantee zero inversion on any platform
                    if (osProbe.valid && osProbe.pCores > 0 && osProbe.eCores > 0 && osProbe.pCores != osProbe.eCores) {
                        int c0 = TBBNative.tbb_info_default_concurrency_constraints(-1, id0, 1, -1);
                        int c1 = TBBNative.tbb_info_default_concurrency_constraints(-1, id1, 1, -1);
                        if (c0 == osProbe.pCores && c1 == osProbe.eCores) {
                            pCoreId = id0;
                            eCoreId = id1;
                            lpeCoreId = id1;
                        }
                    }
                } else {
                    pCoreId   = TBBNative.tbb_info_core_type_id(0);
                    eCoreId   = pCoreId;
                    lpeCoreId = pCoreId;
                }
            } catch (Throwable t) {
                LOGGER.debug("[CpuArchitecture] TBB topology probe fallback: {}", t.getMessage());
            }
        }

        NUMA_NODES_COUNT = numaCount;
        NUMA_NODE_IDS = numaIds;
        CORE_TYPES_COUNT = Math.max(coreTypes, osProbe.valid ? osProbe.distinctEfficiencyClasses : 1);
        P_CORE_TYPE_ID = pCoreId;
        E_CORE_TYPE_ID = eCoreId;
        LPE_CORE_TYPE_ID = lpeCoreId;
        TBB_BIND_ACTIVE = TbbLoader.isLoaded() && (pCoreId >= 0) && (numaCount >= 1);
        TBB_RUNTIME_VERSION = tbbVer;
        TBB_RUNTIME_INTERFACE_VERSION = tbbIfaceVer;

        // Resolve L3 / bLLC / 3D V-Cache & Compute-Tile metrics
        int l3Clusters = Math.max(1, osProbe.l3ClusterCount);
        long totalL3 = osProbe.totalL3Bytes;
        long maxL3 = osProbe.maxL3Bytes;
        long minL3 = (osProbe.minL3Bytes == Long.MAX_VALUE) ? maxL3 : osProbe.minL3Bytes;
        int computeTiles = Math.max(1, Math.max(osProbe.dieCount, l3Clusters));

        // Intel Nova Lake bLLC (big Last Level Cache): 144 MB single-tile or 288 MB (2x 144 MB) dual-tile!
        boolean bllcByCache = IS_INTEL && maxL3 >= BIG_LLC_CLUSTER_THRESHOLD_BYTES;
        boolean bllcByName  = IS_INTEL && (upperName.contains("BLLC") || upperName.contains("BFC"));
        HAS_BLLC = bllcByCache || bllcByName;
        IS_DUAL_TILE_BLLC = HAS_BLLC && (l3Clusters >= 2 && totalL3 >= (192L * 1024L * 1024L));
        IS_ASYMMETRIC_BLLC = HAS_BLLC && l3Clusters >= 2 && minL3 > 0L && maxL3 >= (long) (minL3 * 1.5);
        IS_DUAL_COMPUTE_TILE = (computeTiles >= 2) || (IS_NOVA_LAKE && LOGICAL_CORES >= 32);
        COMPUTE_TILE_COUNT = computeTiles;
        L3_CLUSTER_COUNT = l3Clusters;
        TOTAL_L1_DATA_BYTES = osProbe.totalL1DataBytes;
        TOTAL_L1_INST_BYTES = osProbe.totalL1InstBytes;
        TOTAL_L1_UNIFIED_BYTES = osProbe.totalL1UnifiedBytes;
        TOTAL_L2_CACHE_BYTES = osProbe.totalL2Bytes;
        L1D_WAYS = osProbe.l1dWays;
        L1I_WAYS = osProbe.l1iWays;
        L2_WAYS = osProbe.l2Ways;
        L3_WAYS = osProbe.l3Ways;
        TOTAL_L3_CACHE_BYTES = totalL3;
        MAX_L3_CLUSTER_BYTES = maxL3;
        MIN_L3_CLUSTER_BYTES = minL3;
        L3_CACHE_LINE_SIZE = (osProbe.l3LineSize > 0) ? osProbe.l3LineSize : CACHE_LINE_SIZE;
        SRAM_L1_DETAIL = buildSramL1Detail(osProbe);
        SRAM_L2_DETAIL = buildSramL2Detail(osProbe);
        SRAM_L3_DETAIL = buildSramL3Detail(totalL3, l3Clusters, osProbe.l3Ways, L3_CACHE_LINE_SIZE);

        // AMD 3D V-Cache (X3D): hardware L3 probe (>= 96 MB per CCD) OR model name
        boolean x3d = (IS_AMD && maxL3 >= BIG_LLC_CLUSTER_THRESHOLD_BYTES)
                || upperName.contains("X3D") || upperName.contains("3D V-CACHE");
        boolean dualCcdX3d = false;
        if (x3d) {
            dualCcdX3d = (l3Clusters >= 2 && minL3 > 0L && maxL3 >= (long) (minL3 * 1.5))
                    || upperName.contains("7900") || upperName.contains("7950")
                    || upperName.contains("9900") || upperName.contains("9950");
        }
        IS_X3D = x3d;
        IS_DUAL_CCD_X3D = dualCcdX3d;

        // Resolve exact 3-tier P / E / LP-E core counts & SMT
        boolean hasLpe;
        boolean hybrid;
        boolean smt;
        int phys;
        int pCnt, eCnt, lpeCnt;

        if (osProbe.valid && osProbe.physicalCores > 0) {
            phys = osProbe.physicalCores;
            pCnt = osProbe.pCores;
            eCnt = osProbe.eCores;
            lpeCnt = osProbe.lpeCores;
            hasLpe = (lpeCnt > 0) || (osProbe.distinctEfficiencyClasses >= 3) || (coreTypes >= 3);
            hybrid = (osProbe.distinctEfficiencyClasses >= 2) || (coreTypes >= 2) || IS_NOVA_LAKE || IS_ARROW_LAKE;
            smt = osProbe.smtDetected;
        } else {
            hybrid = coreTypes > 1 || IS_NOVA_LAKE || IS_ARROW_LAKE || upperName.contains("ULTRA") || upperName.contains("LAKE");
            hasLpe = coreTypes >= 3 || IS_NOVA_LAKE || upperName.contains("METEOR") || upperName.contains("PANTHER")
                    || (upperName.contains("ULTRA") && (upperName.contains("H") || upperName.contains("U") || upperName.contains("V")));
            if (IS_NOVA_LAKE || IS_ARROW_LAKE) {
                smt = false;
                hybrid = true;
            } else if (hybrid) {
                smt = true;
            } else {
                smt = !(upperName.contains("9700K") || upperName.contains("9600K")
                        || upperName.contains("8600K") || upperName.contains("9400"));
            }

            if (hybrid) {
                phys = smt ? Math.max(1, (int) Math.round(LOGICAL_CORES * 0.7)) : LOGICAL_CORES;
                lpeCnt = hasLpe ? Math.min(4, Math.max(2, phys / 6)) : 0;
                int computePhys = Math.max(1, phys - lpeCnt);
                pCnt = Math.max(1, computePhys / 3);
                eCnt = Math.max(0, computePhys - pCnt);
            } else {
                phys = smt ? Math.max(1, LOGICAL_CORES / 2) : LOGICAL_CORES;
                pCnt = phys;
                eCnt = 0;
                lpeCnt = 0;
            }
        }

        PHYSICAL_CORES = phys;
        P_CORE_COUNT = pCnt;
        E_CORE_COUNT = eCnt;
        LPE_CORE_COUNT = lpeCnt;
        HAS_LPE_ISLAND = hasLpe;
        HAS_HYBRID_CORE_TYPES = hybrid;
        HAS_SMT = smt;
        long fallbackAll = (LOGICAL_CORES >= 64) ? -1L : ((1L << LOGICAL_CORES) - 1L);
        ALL_CORES_AFFINITY_MASK = (osProbe.allMask != 0L) ? osProbe.allMask : fallbackAll;
        P_CORE_AFFINITY_MASK = (osProbe.pMask != 0L) ? osProbe.pMask : ALL_CORES_AFFINITY_MASK;
        P_CORE_PRIMARY_MASK = (osProbe.pPrimaryMask != 0L) ? osProbe.pPrimaryMask : P_CORE_AFFINITY_MASK;
        P_CORE_SIBLING_MASK = osProbe.pSiblingMask;
        E_CORE_AFFINITY_MASK = osProbe.eMask;
        LPE_CORE_AFFINITY_MASK = osProbe.lpeMask;
        long computeMask = P_CORE_AFFINITY_MASK | E_CORE_AFFINITY_MASK;
        COMPUTE_TILE_AFFINITY_MASK = (computeMask != 0L) ? computeMask : ALL_CORES_AFFINITY_MASK;
        BLLC_AFFINITY_MASK = osProbe.bllcMask;
        BLLC_PRIMARY_MASK = (osProbe.bllcMask != 0L)
                ? ((osProbe.bllcMask & P_CORE_PRIMARY_MASK) != 0L ? (osProbe.bllcMask & P_CORE_PRIMARY_MASK) : osProbe.bllcMask)
                : P_CORE_PRIMARY_MASK;
        long nonBllc = ALL_CORES_AFFINITY_MASK & ~osProbe.bllcMask;
        NON_BLLC_AFFINITY_MASK = (osProbe.bllcMask != 0L && nonBllc != 0L) ? nonBllc : E_CORE_AFFINITY_MASK;

        P_CORE_CPU_SET_IDS = osProbe.pCpuSets;
        P_CORE_PRIMARY_CPU_SET_IDS = (osProbe.pPrimaryCpuSets.length > 0) ? osProbe.pPrimaryCpuSets : osProbe.pCpuSets;
        E_CORE_CPU_SET_IDS = osProbe.eCpuSets;
        LPE_CORE_CPU_SET_IDS = osProbe.lpeCpuSets;
        int[] computeSets = concatIntArrays(P_CORE_CPU_SET_IDS, E_CORE_CPU_SET_IDS);
        COMPUTE_TILE_CPU_SET_IDS = (computeSets.length > 0) ? computeSets : osProbe.allCpuSets;
        BLLC_PRIMARY_CPU_SET_IDS = (osProbe.bllcPrimaryCpuSets.length > 0)
                ? osProbe.bllcPrimaryCpuSets : P_CORE_PRIMARY_CPU_SET_IDS;
        NON_BLLC_CPU_SET_IDS = (osProbe.nonBllcCpuSets.length > 0) ? osProbe.nonBllcCpuSets : E_CORE_CPU_SET_IDS;
        ALL_CPU_SET_IDS = osProbe.allCpuSets;

        if (hasLpe && hybrid) {
            ARCHITECTURE_TYPE = smt ? Type.TRI_HYBRID_SMT : Type.TRI_HYBRID_NON_SMT;
        } else if (hybrid) {
            ARCHITECTURE_TYPE = smt ? Type.HYBRID_SMT : Type.HYBRID_NON_SMT;
        } else {
            ARCHITECTURE_TYPE = smt ? Type.HOMOGENEOUS_SMT : Type.HOMOGENEOUS_NON_SMT;
        }

        LOGGER.info(
                "[CpuArchitecture] Host Topology Online: '{}' | Class={} | Cores: Phys={} (P={}, E={}, LP-E={}), Logical={} | " +
                        "Masks: P=0x{} (Prim=0x{}, Sib=0x{}), E=0x{}, LPE=0x{} | CpuSets: P={} (Prim={}), E={}, LPE={} | " +
                "Tiles={} | L3={}MB (clusters={}, maxSlice={}MB, bLLC={}, dualTileBllc={}, asymBllc={}, X3D={}) | " +
                        "SIMD={} (align={}B, f32Lanes={}, APX={}) | NUMA={}, TbbCoreTypes={} (P={}, E={}, LPE={}), TbbBind={}, TbbVer={} (iface={}) | SMT={}",
                CPU_NAME, ARCHITECTURE_TYPE.name(),
                PHYSICAL_CORES, P_CORE_COUNT, E_CORE_COUNT, LPE_CORE_COUNT, LOGICAL_CORES,
                Long.toHexString(P_CORE_AFFINITY_MASK), Long.toHexString(P_CORE_PRIMARY_MASK),
                Long.toHexString(P_CORE_SIBLING_MASK), Long.toHexString(E_CORE_AFFINITY_MASK),
                Long.toHexString(LPE_CORE_AFFINITY_MASK),
                P_CORE_CPU_SET_IDS.length, P_CORE_PRIMARY_CPU_SET_IDS.length,
                E_CORE_CPU_SET_IDS.length, LPE_CORE_CPU_SET_IDS.length,
                COMPUTE_TILE_COUNT,
                TOTAL_L3_CACHE_BYTES / (1024L * 1024L), L3_CLUSTER_COUNT, MAX_L3_CLUSTER_BYTES / (1024L * 1024L),
                HAS_BLLC, IS_DUAL_TILE_BLLC, IS_ASYMMETRIC_BLLC, IS_X3D,
                ISA_CAPABILITIES.bestTier().displayName(),
                ISA_CAPABILITIES.bestTier().alignmentBytes(), ISA_CAPABILITIES.bestTier().floatLanes(),
                ISA_CAPABILITIES.supportsApx(),
                NUMA_NODES_COUNT, CORE_TYPES_COUNT, P_CORE_TYPE_ID, E_CORE_TYPE_ID, LPE_CORE_TYPE_ID,
                TBB_BIND_ACTIVE ? "ACTIVE" : "FALLBACK", TBB_RUNTIME_VERSION, TBB_RUNTIME_INTERFACE_VERSION, HAS_SMT
        );
    }

    /**
     * Native Windows Panama FFM probe calling {@code kernel32!GetLogicalProcessorInformationEx}
     * for {@code RelationProcessorCore}, {@code RelationCache}, and {@code RelationProcessorDie}.
     * Accurately identifies 3-tier Nova Lake P/E/LP-E EfficiencyClasses, 144MB/288MB bLLC clusters,
     * AMD 3D V-Cache CCDs, and dual compute tiles directly from the Windows kernel.
     */
    private static NativeTopologyProbe probeWindowsTopology() {
        NativeTopologyProbe res = new NativeTopologyProbe();
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            SymbolLookup k32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
            MethodHandle getLpiEx = linker.downcallHandle(
                    k32.find("GetLogicalProcessorInformationEx").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
            );

            // 1. RelationProcessorCore (0): exact P / E / LP-E EfficiencyClass & SMT flags
            MemorySegment coreBuf = queryWinLpiBuffer(getLpiEx, REL_PROCESSOR_CORE, arena);
            if (coreBuf != null) {
                record CoreInfo(int effClass, boolean smt, long mask) {}
                List<CoreInfo> cores = new ArrayList<>();
                TreeSet<Integer> effClasses = new TreeSet<>();

                long off = 0L;
                long len = coreBuf.byteSize();
                while (off + 40L <= len) {
                    int rel = coreBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off);
                    int size = coreBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
                    if (size <= 0 || off + size > len) break;
                    if (rel == REL_PROCESSOR_CORE) {
                        int flags = coreBuf.get(ValueLayout.JAVA_BYTE, off + 8L) & 0xFF;
                        int eff   = coreBuf.get(ValueLayout.JAVA_BYTE, off + 9L) & 0xFF;
                        long mask = coreBuf.get(ValueLayout.JAVA_LONG_UNALIGNED, off + 32L);
                        boolean coreSmt = (flags & LTP_PC_SMT) != 0 || Long.bitCount(mask) > 1;
                        cores.add(new CoreInfo(eff, coreSmt, mask));
                        effClasses.add(eff);
                        if (coreSmt) res.smtDetected = true;
                    }
                    off += size;
                }

                if (!cores.isEmpty()) {
                    res.valid = true;
                    res.physicalCores = cores.size();
                    res.distinctEfficiencyClasses = effClasses.size();
                    List<Integer> sortedEff = new ArrayList<>(effClasses); // ascending: lowest -> highest performance
                    int highEff = sortedEff.get(sortedEff.size() - 1);
                    int lowEff  = sortedEff.get(0);

                    for (CoreInfo c : cores) {
                        res.allMask |= c.mask;
                        long primaryBit = Long.lowestOneBit(c.mask);
                        long siblingBits = c.mask & ~primaryBit;
                        if (sortedEff.size() >= 3) {
                            // 3-tier Tri-Hybrid: highest = P-Core (Coyote Cove), middle = E-Core (Arctic Wolf), lowest = LP-E Island!
                            if (c.effClass == highEff) {
                                res.pCores++;
                                res.pMask |= c.mask;
                                res.pPrimaryMask |= primaryBit;
                                res.pSiblingMask |= siblingBits;
                            } else if (c.effClass == lowEff) {
                                res.lpeCores++;
                                res.lpeMask |= c.mask;
                            } else {
                                res.eCores++;
                                res.eMask |= c.mask;
                            }
                        } else if (sortedEff.size() == 2) {
                            // 2-tier Hybrid: highest = P-Core, lowest = E-Core
                            if (c.effClass == highEff) {
                                res.pCores++;
                                res.pMask |= c.mask;
                                res.pPrimaryMask |= primaryBit;
                                res.pSiblingMask |= siblingBits;
                            } else {
                                res.eCores++;
                                res.eMask |= c.mask;
                            }
                        } else {
                            // Homogeneous (SMT or Non-SMT): all physical cores are P-class; separate primary vs SMT sibling threads!
                            res.pCores++;
                            res.pMask |= c.mask;
                            res.pPrimaryMask |= primaryBit;
                            res.pSiblingMask |= siblingBits;
                        }
                    }
                }
            }

            // 2. RelationCache (2): exact L1d/L1i/L2/L3/bLLC/3D V-Cache sizes, associativity & cluster affinity masks
            MemorySegment cacheBuf = queryWinLpiBuffer(getLpiEx, REL_CACHE, arena);
            if (cacheBuf != null) {
                long off = 0L;
                long len = cacheBuf.byteSize();
                while (off + 48L <= len) {
                    int rel = cacheBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off);
                    int size = cacheBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
                    if (size <= 0 || off + size > len) break;
                    if (rel == REL_CACHE) {
                        int level = cacheBuf.get(ValueLayout.JAVA_BYTE, off + 8L) & 0xFF;
                        int assoc = cacheBuf.get(ValueLayout.JAVA_BYTE, off + 9L) & 0xFF;
                        int lineSize = cacheBuf.get(ValueLayout.JAVA_SHORT_UNALIGNED, off + 10L) & 0xFFFF;
                        long cacheBytes = Integer.toUnsignedLong(cacheBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 12L));
                        int cacheType = cacheBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 16L); // 0=Unified, 1=Inst, 2=Data
                        long mask = cacheBuf.get(ValueLayout.JAVA_LONG_UNALIGNED, off + 40L);
                        if (cacheBytes > 0L) {
                            if (level == 1) {
                                if (cacheType == 2) {
                                    res.totalL1DataBytes += cacheBytes;
                                    res.l1dWays = Math.max(res.l1dWays, assoc);
                                    res.l1dSliceBytes.merge(cacheBytes, 1, Integer::sum);
                                } else if (cacheType == 1) {
                                    res.totalL1InstBytes += cacheBytes;
                                    res.l1iWays = Math.max(res.l1iWays, assoc);
                                    res.l1iSliceBytes.merge(cacheBytes, 1, Integer::sum);
                                } else {
                                    res.totalL1UnifiedBytes += cacheBytes;
                                }
                            } else if (level == 2) {
                                res.totalL2Bytes += cacheBytes;
                                res.l2Ways = Math.max(res.l2Ways, assoc);
                                res.l2SliceBytes.merge(cacheBytes, 1, Integer::sum);
                            } else if (level == 3) {
                                res.l3ClusterCount++;
                                res.totalL3Bytes += cacheBytes;
                                res.l3Ways = Math.max(res.l3Ways, assoc);
                                if (cacheBytes > res.maxL3Bytes) {
                                    res.maxL3Bytes = cacheBytes;
                                    res.bllcMask = mask;
                                } else if (cacheBytes == res.maxL3Bytes) {
                                    res.bllcMask |= mask;
                                }
                                if (cacheBytes < res.minL3Bytes) {
                                    res.minL3Bytes = cacheBytes;
                                }
                                if (lineSize > 0) {
                                    res.l3LineSize = lineSize;
                                }
                            }
                        }
                    }
                    off += size;
                }
            }

            // 3. RelationProcessorDie (5): compute die / tile count (e.g. Nova Lake dual compute tiles)
            MemorySegment dieBuf = queryWinLpiBuffer(getLpiEx, REL_PROCESSOR_DIE, arena);
            if (dieBuf != null) {
                long off = 0L;
                long len = dieBuf.byteSize();
                while (off + 8L <= len) {
                    int rel = dieBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off);
                    int size = dieBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
                    if (size <= 0 || off + size > len) break;
                    if (rel == REL_PROCESSOR_DIE) {
                        res.dieCount++;
                    }
                    off += size;
                }
            }

            // 4. GetSystemCpuSetInformation: exact Windows 10/11 CPU Set IDs per tier & primary physical core
            probeWindowsCpuSets(k32, linker, arena, res);
        } catch (Throwable t) {
            LOGGER.debug("[CpuArchitecture] Windows GetLogicalProcessorInformationEx fallback: {}", t.getMessage());
        }
        return res;
    }

    private static void probeWindowsCpuSets(SymbolLookup k32, Linker linker, Arena arena, NativeTopologyProbe res) {
        try {
            var sym = k32.find("GetSystemCpuSetInformation");
            if (sym.isEmpty()) return;
            MethodHandle getCpuSets = linker.downcallHandle(
                    sym.get(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
            );
            MemorySegment pRetLen = arena.allocate(ValueLayout.JAVA_INT);
            pRetLen.set(ValueLayout.JAVA_INT, 0L, 0);
            int probe = (int) getCpuSets.invokeExact(MemorySegment.NULL, 0, pRetLen, MemorySegment.NULL, 0);
            int needed = pRetLen.get(ValueLayout.JAVA_INT, 0L);
            if ((probe == 0 && needed <= 0) || needed <= 0 || needed > 4 * 1024 * 1024) return;

            MemorySegment buf = arena.allocate(needed, 8L);
            int ok = (int) getCpuSets.invokeExact(buf, needed, pRetLen, MemorySegment.NULL, 0);
            if (ok == 0) return;

            int totalLen = pRetLen.get(ValueLayout.JAVA_INT, 0L);
            record CpuSetRec(int id, int group, int logicalIdx, int coreIdx, int effClass) {
            }
            List<CpuSetRec> recs = new ArrayList<>();
            TreeSet<Integer> effSet = new TreeSet<>();

            long off = 0L;
            while (off + 24L <= totalLen) {
                int size = buf.get(ValueLayout.JAVA_INT_UNALIGNED, off);
                int type = buf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4L);
                if (size <= 0 || off + size > totalLen) break;
                if (type == 0 /* CpuSetInformation */) {
                    int id = buf.get(ValueLayout.JAVA_INT_UNALIGNED, off + 8L);
                    int group = buf.get(ValueLayout.JAVA_SHORT_UNALIGNED, off + 12L) & 0xFFFF;
                    int logicalIdx = buf.get(ValueLayout.JAVA_BYTE, off + 14L) & 0xFF;
                    int coreIdx = buf.get(ValueLayout.JAVA_BYTE, off + 15L) & 0xFF;
                    int effClass = buf.get(ValueLayout.JAVA_BYTE, off + 18L) & 0xFF;
                    recs.add(new CpuSetRec(id, group, logicalIdx, coreIdx, effClass));
                    effSet.add(effClass);
                }
                off += size;
            }
            if (recs.isEmpty()) return;

            List<Integer> sortedEff = new ArrayList<>(effSet);
            int highEff = sortedEff.get(sortedEff.size() - 1);
            int lowEff = sortedEff.get(0);

            List<Integer> pAll = new ArrayList<>();
            List<Integer> pPrim = new ArrayList<>();
            List<Integer> eAll = new ArrayList<>();
            List<Integer> lpeAll = new ArrayList<>();
            List<Integer> bllcPrim = new ArrayList<>();
            List<Integer> nonBllc = new ArrayList<>();
            List<Integer> allIds = new ArrayList<>();
            Set<Integer> seenPhysicalCores = new HashSet<>();

            for (CpuSetRec r : recs) {
                allIds.add(r.id);
                boolean isPrimary = seenPhysicalCores.add((r.group << 16) | r.coreIdx);
                boolean inBllc = (r.group == 0 && r.logicalIdx < 64)
                        && ((res.bllcMask & (1L << r.logicalIdx)) != 0L);

                if (sortedEff.size() >= 3) {
                    if (r.effClass == highEff) {
                        pAll.add(r.id);
                        if (isPrimary) {
                            pPrim.add(r.id);
                            if (inBllc) bllcPrim.add(r.id);
                        }
                    } else if (r.effClass == lowEff) {
                        lpeAll.add(r.id);
                    } else {
                        eAll.add(r.id);
                    }
                } else if (sortedEff.size() == 2) {
                    if (r.effClass == highEff) {
                        pAll.add(r.id);
                        if (isPrimary) {
                            pPrim.add(r.id);
                            if (inBllc) bllcPrim.add(r.id);
                        }
                    } else {
                        eAll.add(r.id);
                    }
                } else {
                    pAll.add(r.id);
                    if (isPrimary) {
                        pPrim.add(r.id);
                        if (inBllc) bllcPrim.add(r.id);
                    }
                }
                if (res.bllcMask != 0L && !inBllc) {
                    nonBllc.add(r.id);
                }
            }

            res.pCpuSets = toIntArray(pAll);
            res.pPrimaryCpuSets = toIntArray(pPrim);
            res.eCpuSets = toIntArray(eAll);
            res.lpeCpuSets = toIntArray(lpeAll);
            res.bllcPrimaryCpuSets = toIntArray(bllcPrim);
            res.nonBllcCpuSets = toIntArray(nonBllc);
            res.allCpuSets = toIntArray(allIds);
        } catch (Throwable t) {
            LOGGER.debug("[CpuArchitecture] GetSystemCpuSetInformation fallback: {}", t.getMessage());
        }
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) out[i] = list.get(i);
        return out;
    }

    private static int[] concatIntArrays(int[] a, int[] b) {
        if (a == null || a.length == 0) return (b != null) ? b : new int[0];
        if (b == null || b.length == 0) return a;
        int[] out = new int[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /**
     * Native Linux sysfs probe reading 3-tier hybrid PMU masks ({@code cpu_core}, {@code cpu_atom}, {@code cpu_lowpower})
     * and per-cluster L3 / bLLC cache sizes ({@code /sys/devices/system/cpu/cpu* /cache/index3}).
     */
    private static NativeTopologyProbe probeLinuxTopology() {
        NativeTopologyProbe res = new NativeTopologyProbe();
        try {
            Path cpuRoot = Path.of("/sys/devices/system/cpu");
            if (!Files.isDirectory(cpuRoot)) return res;

            Set<String> seenCoreKeys = new HashSet<>();
            Set<String> seenL3Shared = new HashSet<>();
            Set<String> seenDieIds = new HashSet<>();

            long coreMask = parseLinuxCpuListMask(Path.of("/sys/devices/cpu_core/cpus"));
            long atomMask = parseLinuxCpuListMask(Path.of("/sys/devices/cpu_atom/cpus"));
            long lpeMask = parseLinuxCpuListMask(Path.of("/sys/devices/cpu_lowpower/cpus"));
            int coreCount = parseLinuxCpuListCount(Path.of("/sys/devices/cpu_core/cpus"));
            int atomCount = parseLinuxCpuListCount(Path.of("/sys/devices/cpu_atom/cpus"));
            int lpeCount  = parseLinuxCpuListCount(Path.of("/sys/devices/cpu_lowpower/cpus"));

            for (int cpu = 0; cpu < 512; cpu++) {
                Path cDir = cpuRoot.resolve("cpu" + cpu);
                if (!Files.isDirectory(cDir)) break;

                Path topo = cDir.resolve("topology");
                String pkg = readTrimmed(topo.resolve("physical_package_id"), "0");
                String cid = readTrimmed(topo.resolve("core_id"), String.valueOf(cpu));
                String die = readTrimmed(topo.resolve("die_id"), "0");
                seenDieIds.add(pkg + ":" + die);
                boolean isPrimary = seenCoreKeys.add(pkg + ":" + die + ":" + cid);
                if (!isPrimary) {
                    res.smtDetected = true;
                }
                if (cpu < 64) {
                    long bit = 1L << cpu;
                    res.allMask |= bit;
                    boolean isE = (atomMask != 0L && (atomMask & bit) != 0L);
                    boolean isLpe = (lpeMask != 0L && (lpeMask & bit) != 0L);
                    if (isLpe) {
                        res.lpeMask |= bit;
                    } else if (isE) {
                        res.eMask |= bit;
                    } else if (coreMask == 0L || (coreMask & bit) != 0L) {
                        res.pMask |= bit;
                        if (isPrimary) res.pPrimaryMask |= bit;
                        else res.pSiblingMask |= bit;
                    }
                }

                Path l3Dir = cDir.resolve("cache/index3");
                if (Files.isDirectory(l3Dir)) {
                    String shared = readTrimmed(l3Dir.resolve("shared_cpu_list"), String.valueOf(cpu));
                    if (seenL3Shared.add(shared)) {
                        long sz = parseLinuxCacheSizeBytes(readTrimmed(l3Dir.resolve("size"), "0"));
                        if (sz > 0L) {
                            res.l3ClusterCount++;
                            res.totalL3Bytes += sz;
                            res.maxL3Bytes = Math.max(res.maxL3Bytes, sz);
                            res.minL3Bytes = Math.min(res.minL3Bytes, sz);
                        }
                    }
                }
            }

            if (!seenCoreKeys.isEmpty()) {
                res.valid = true;
                res.physicalCores = seenCoreKeys.size();
                res.dieCount = seenDieIds.size();
                if (coreCount > 0 || atomCount > 0 || lpeCount > 0) {
                    res.pCores = res.smtDetected ? Math.max(1, coreCount / 2) : coreCount;
                    res.eCores = atomCount;
                    res.lpeCores = lpeCount;
                    res.distinctEfficiencyClasses = (res.pCores > 0 ? 1 : 0) + (res.eCores > 0 ? 1 : 0) + (res.lpeCores > 0 ? 1 : 0);
                } else {
                    res.pCores = res.physicalCores;
                    res.distinctEfficiencyClasses = 1;
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[CpuArchitecture] Linux sysfs topology probe fallback: {}", t.getMessage());
        }
        return res;
    }

    private static MemorySegment queryWinLpiBuffer(MethodHandle getLpiEx, int relationship, Arena arena) throws Throwable {
        MemorySegment pLen = arena.allocate(ValueLayout.JAVA_INT);
        pLen.set(ValueLayout.JAVA_INT, 0, 0);
        int probeOk = (int) getLpiEx.invokeExact(relationship, MemorySegment.NULL, pLen);
        int needed = pLen.get(ValueLayout.JAVA_INT, 0);
        if ((probeOk == 0 && needed <= 0) || needed <= 0 || needed > 4 * 1024 * 1024) {
            return null;
        }
        MemorySegment buf = arena.allocate(needed, 8L);
        int ok = (int) getLpiEx.invokeExact(relationship, buf, pLen);
        return (ok != 0) ? buf.asSlice(0L, pLen.get(ValueLayout.JAVA_INT, 0)) : null;
    }

    private static long parseLinuxCpuListMask(Path p) {
        String s = readTrimmed(p, "");
        if (s.isEmpty()) return 0L;
        long mask = 0L;
        for (String part : s.split(",")) {
            part = part.trim();
            if (part.isEmpty()) continue;
            int dash = part.indexOf('-');
            if (dash > 0) {
                int a = Integer.parseInt(part.substring(0, dash).trim());
                int b = Integer.parseInt(part.substring(dash + 1).trim());
                for (int c = Math.max(0, a); c <= Math.min(63, b); c++) {
                    mask |= (1L << c);
                }
            } else {
                int c = Integer.parseInt(part);
                if (c >= 0 && c < 64) mask |= (1L << c);
            }
        }
        return mask;
    }

    private static String readTrimmed(Path p, String fallback) {
        try {
            if (Files.isReadable(p)) return Files.readString(p).trim();
        } catch (Throwable ignored) {}
        return fallback;
    }

    public static long getAllCoresAffinityMask() {
        return ALL_CORES_AFFINITY_MASK;
    }

    private static int parseLinuxCpuListCount(Path p) {
        String s = readTrimmed(p, "");
        if (s.isEmpty()) return 0;
        int total = 0;
        for (String part : s.split(",")) {
            part = part.trim();
            if (part.isEmpty()) continue;
            int dash = part.indexOf('-');
            if (dash > 0) {
                int a = Integer.parseInt(part.substring(0, dash).trim());
                int b = Integer.parseInt(part.substring(dash + 1).trim());
                total += Math.max(0, b - a + 1);
            } else {
                total++;
            }
        }
        return total;
    }

    private static long parseLinuxCacheSizeBytes(String s) {
        if (s == null || s.isEmpty()) return 0L;
        String u = s.trim().toUpperCase(Locale.ROOT);
        if (u.endsWith("K")) return Long.parseLong(u.substring(0, u.length() - 1)) * 1024L;
        if (u.endsWith("M")) return Long.parseLong(u.substring(0, u.length() - 1)) * 1024L * 1024L;
        if (u.endsWith("G")) return Long.parseLong(u.substring(0, u.length() - 1)) * 1024L * 1024L * 1024L;
        return Long.parseLong(u);
    }

    private CpuArchitecture() {}

    public static Type getArchitectureType() { return ARCHITECTURE_TYPE; }
    public static String getCpuName() { return CPU_NAME; }
    public static boolean isIntel() { return IS_INTEL; }
    public static boolean isAmd() { return IS_AMD; }
    public static boolean isArm() { return IS_ARM; }
    public static boolean isNovaLake() { return IS_NOVA_LAKE; }
    public static boolean isArrowLake() { return IS_ARROW_LAKE; }

    // Cache & Tile Topology (Intel Nova Lake bLLC + AMD 3D V-Cache)
    public static boolean isX3d() { return IS_X3D; }
    public static boolean isDualCcdX3d() { return IS_DUAL_CCD_X3D; }
    public static boolean hasBllc() { return HAS_BLLC; }
    public static boolean isDualTileBllc() { return IS_DUAL_TILE_BLLC; }
    public static boolean isAsymmetricBllc() { return IS_ASYMMETRIC_BLLC; }
    public static boolean hasBigLastLevelCache() { return HAS_BLLC || IS_X3D; }
    public static boolean isDualComputeTile() { return IS_DUAL_COMPUTE_TILE; }
    public static int getComputeTileCount() { return COMPUTE_TILE_COUNT; }
    public static int getL3ClusterCount() { return L3_CLUSTER_COUNT; }
    public static long getTotalL3CacheBytes() { return TOTAL_L3_CACHE_BYTES; }
    public static long getMaxL3ClusterBytes() { return MAX_L3_CLUSTER_BYTES; }
    public static long getMinL3ClusterBytes() { return MIN_L3_CLUSTER_BYTES; }
    public static int getL3CacheLineSize() { return L3_CACHE_LINE_SIZE; }

    // 3-Tier Core Topology (P-Core Coyote Cove, E-Core Arctic Wolf, LP-E SoC Island)
    public static int getPhysicalCores() { return PHYSICAL_CORES; }
    public static int getLogicalCores() { return LOGICAL_CORES; }
    public static int getPCoreCount() { return P_CORE_COUNT; }
    public static int getECoreCount() { return E_CORE_COUNT; }
    public static int getLpeCoreCount() { return LPE_CORE_COUNT; }
    public static int getComputeTileCoreCount() { return Math.max(1, P_CORE_COUNT + E_CORE_COUNT); }
    public static boolean hasHybridCoreTypes() { return HAS_HYBRID_CORE_TYPES; }
    public static boolean hasLpeIsland() { return HAS_LPE_ISLAND; }
    public static boolean hasSmt() { return HAS_SMT; }

    public static long getPCorePrimaryMask() {
        return P_CORE_PRIMARY_MASK;
    }
    public static long getPCoreAffinityMask() { return P_CORE_AFFINITY_MASK; }

    public static long getPCoreSiblingMask() {
        return P_CORE_SIBLING_MASK;
    }

    public static long getComputeTileAffinityMask() {
        return COMPUTE_TILE_AFFINITY_MASK;
    }
    public static long getECoreAffinityMask() { return E_CORE_AFFINITY_MASK; }
    public static long getLpeCoreAffinityMask() { return LPE_CORE_AFFINITY_MASK; }

    public static long getBllcPrimaryMask() {
        return BLLC_PRIMARY_MASK;
    }
    public static long getBllcAffinityMask() { return BLLC_AFFINITY_MASK; }

    public static long getNonBllcAffinityMask() {
        return NON_BLLC_AFFINITY_MASK;
    }

    public static int[] getPCoreCpuSetIds() {
        return P_CORE_CPU_SET_IDS.clone();
    }

    public static int[] getPCorePrimaryCpuSetIds() {
        return P_CORE_PRIMARY_CPU_SET_IDS.clone();
    }

    public static int[] getECoreCpuSetIds() {
        return E_CORE_CPU_SET_IDS.clone();
    }

    public static int[] getLpeCoreCpuSetIds() {
        return LPE_CORE_CPU_SET_IDS.clone();
    }

    public static int[] getComputeTileCpuSetIds() {
        return COMPUTE_TILE_CPU_SET_IDS.clone();
    }

    public static int[] getBllcPrimaryCpuSetIds() {
        return BLLC_PRIMARY_CPU_SET_IDS.clone();
    }

    public static int[] getNonBllcCpuSetIds() {
        return NON_BLLC_CPU_SET_IDS.clone();
    }

    public static int[] getAllCpuSetIds() {
        return ALL_CPU_SET_IDS.clone();
    }

    /**
     * Returns whether logical processor {@code cpuId} (0..63) belongs to a Performance (P) core.
     */
    public static boolean isPCoreLogicalId(int cpuId) {
        if (cpuId < 0 || cpuId >= 64) return false;
        return (P_CORE_AFFINITY_MASK & (1L << cpuId)) != 0L;
    }

    /**
     * Returns whether logical processor {@code cpuId} (0..63) belongs to an Efficiency (E) or LP-E core.
     */
    public static boolean isECoreLogicalId(int cpuId) {
        if (cpuId < 0 || cpuId >= 64) return false;
        return ((E_CORE_AFFINITY_MASK | LPE_CORE_AFFINITY_MASK) & (1L << cpuId)) != 0L;
    }

    public static long getTotalL1DataBytes() {
        return TOTAL_L1_DATA_BYTES;
    }

    public static int getNumaNodesCount() { return NUMA_NODES_COUNT; }

    public static int[] getNumaNodeIds() {
        return NUMA_NODE_IDS.clone();
    }
    public static int getCoreTypesCount() { return CORE_TYPES_COUNT; }
    public static int getPCoreTypeId() { return P_CORE_TYPE_ID; }
    public static int getECoreTypeId() { return E_CORE_TYPE_ID; }
    public static int getLpeCoreTypeId() { return LPE_CORE_TYPE_ID; }

    public static boolean isTbbBindActive() {
        return TBB_BIND_ACTIVE;
    }

    public static String getTbbRuntimeVersion() {
        return TBB_RUNTIME_VERSION;
    }

    public static int getTbbRuntimeInterfaceVersion() {
        return TBB_RUNTIME_INTERFACE_VERSION;
    }

    /**
     * Computes optimal latency-critical Render Arena concurrency constrained to a single
     * bLLC / 3D V-Cache compute tile's P-cores (prevents cross-tile fabric latency on dual-tile Nova Lake &amp; dual-CCD X3D).
     */
    public static int getOptimalRenderTileConcurrency() {
        int pCoresPerTile = (IS_DUAL_COMPUTE_TILE || IS_DUAL_CCD_X3D)
                ? Math.max(2, P_CORE_COUNT / Math.max(1, COMPUTE_TILE_COUNT))
                : Math.max(2, P_CORE_COUNT);
        return Math.max(2, Math.min(pCoresPerTile, 8));
    }

    /**
     * Computes optimal heavy Compute Arena concurrency (P-cores + E-cores on compute tiles,
     * intentionally excluding Nova Lake's low-power SoC LP-E island so parallel_for barriers never stall on stragglers).
     */
    public static int getOptimalComputeTileConcurrency() {
        if (HAS_LPE_ISLAND && LPE_CORE_COUNT > 0) {
            return Math.max(2, LOGICAL_CORES - LPE_CORE_COUNT);
        }
        return LOGICAL_CORES;
    }

    // SIMD & ISA Capabilities
    public static CpuIsaCapabilities getIsaCapabilities() { return ISA_CAPABILITIES; }
    public static CpuIsaCapabilities.SimdTier getSimdTier() { return ISA_CAPABILITIES.bestTier(); }
    public static int getPreferredSimdAlignment() { return ISA_CAPABILITIES.bestTier().alignmentBytes(); }
    public static int getPreferredVectorLanesFloat() { return ISA_CAPABILITIES.bestTier().floatLanes(); }
    public static boolean hasIsa(CpuIsaCapabilities.IsaFeature feature) { return ISA_CAPABILITIES.has(feature); }
    public static boolean supportsAvx10() { return ISA_CAPABILITIES.supportsAvx10(); }
    public static boolean supportsAvx10_2() { return ISA_CAPABILITIES.supportsAvx10_2(); }
    public static boolean supportsApx() { return ISA_CAPABILITIES.supportsApx(); }
    public static boolean supportsUnifiedHybridAvx10() { return ISA_CAPABILITIES.supportsUnifiedHybridAvx10(); }

    public static long getTotalL1InstBytes() {
        return TOTAL_L1_INST_BYTES;
    }

    public static long getTotalL1CacheBytes() {
        return TOTAL_L1_DATA_BYTES + TOTAL_L1_INST_BYTES + TOTAL_L1_UNIFIED_BYTES;
    }

    public static long getTotalL2CacheBytes() {
        return TOTAL_L2_CACHE_BYTES;
    }

    public static int getL1dWays() {
        return L1D_WAYS;
    }

    public static int getL1iWays() {
        return L1I_WAYS;
    }

    public static int getL2Ways() {
        return L2_WAYS;
    }

    public static int getL3Ways() {
        return L3_WAYS;
    }

    public static String getSramL1Detail() {
        return SRAM_L1_DETAIL;
    }

    public static String getSramL2Detail() {
        return SRAM_L2_DETAIL;
    }

    public static String getSramL3Detail() {
        return SRAM_L3_DETAIL;
    }

    public static String getCoreTopologySummary() {
        if (HAS_LPE_ISLAND && LPE_CORE_COUNT > 0) {
            return String.format("%dP + %dE + %dLP-E", P_CORE_COUNT, E_CORE_COUNT, LPE_CORE_COUNT);
        }
        if (HAS_HYBRID_CORE_TYPES && E_CORE_COUNT > 0) {
            return String.format("%dP + %dE Hibrit", P_CORE_COUNT, E_CORE_COUNT);
        }
        return HAS_SMT
                ? String.format("%d Çekirdek / %d İzlek (SMT)", PHYSICAL_CORES, LOGICAL_CORES)
                : String.format("%d Fiziksel Çekirdek", PHYSICAL_CORES);
    }

    public static String getIsaListFormatted() {
        String raw = ISA_CAPABILITIES.formatSummary();
        if (raw == null || raw.isBlank()) return ISA_CAPABILITIES.bestTier().displayName();
        return raw.replace("_", "-");
    }

    private static String buildSramL1Detail(NativeTopologyProbe p) {
        long tot = p.totalL1DataBytes + p.totalL1InstBytes + p.totalL1UnifiedBytes;
        if (tot <= 0L) return "--";
        if (p.totalL1DataBytes > 0L && p.totalL1InstBytes > 0L) {
            return String.format("%s (%s D + %s I)",
                    formatBytesCompact(tot),
                    formatBytesCompact(p.totalL1DataBytes),
                    formatBytesCompact(p.totalL1InstBytes));
        }
        return formatBytesCompact(tot);
    }

    private static String buildSramL2Detail(NativeTopologyProbe p) {
        if (p.totalL2Bytes <= 0L) return "--";
        if (!p.l2SliceBytes.isEmpty()) {
            StringBuilder parts = new StringBuilder();
            for (var e : p.l2SliceBytes.entrySet()) {
                if (!parts.isEmpty()) parts.append(" + ");
                parts.append(e.getValue()).append("×").append(formatBytesCompact(e.getKey()));
            }
            return formatBytesCompact(p.totalL2Bytes) + " (" + parts + ")";
        }
        return formatBytesCompact(p.totalL2Bytes);
    }

    private static String buildSramL3Detail(long totalL3, int clusters, int ways, int lineSize) {
        if (totalL3 <= 0L) return "--";
        String base = formatBytesCompact(totalL3);
        if (clusters > 1) {
            base += " (" + clusters + " Küme)";
        } else if (ways > 0 && ways < 255) {
            base += " (" + ways + "-yol, " + lineSize + "B)";
        } else {
            base += " (" + lineSize + "B hat)";
        }
        return base;
    }

    private static String formatBytesCompact(long bytes) {
        if (bytes >= 1024L * 1024L) {
            double mb = bytes / (1024.0 * 1024.0);
            if (Math.abs(mb - Math.rint(mb)) < 0.05) {
                return String.format(Locale.US, "%.1f MB", mb);
            }
            return String.format(Locale.US, "%.1f MB", mb);
        }
        return (bytes / 1024L) + " KB";
    }

    private static final class NativeTopologyProbe {
        boolean valid = false;
        int physicalCores = 0;
        int pCores = 0;
        int eCores = 0;
        int lpeCores = 0;
        int distinctEfficiencyClasses = 0;
        boolean smtDetected = false;
        int dieCount = 0;
        final Map<Long, Integer> l1dSliceBytes = new LinkedHashMap<>();
        final Map<Long, Integer> l1iSliceBytes = new LinkedHashMap<>();
        final Map<Long, Integer> l2SliceBytes = new LinkedHashMap<>();
        long totalL1DataBytes = 0L;
        long totalL1InstBytes = 0L;
        long totalL1UnifiedBytes = 0L;
        long totalL2Bytes = 0L;
        int l1dWays = 0;
        int l1iWays = 0;
        int l2Ways = 0;
        int l3Ways = 0;
        int l3ClusterCount = 0;
        long totalL3Bytes = 0L;
        long maxL3Bytes = 0L;
        long minL3Bytes = Long.MAX_VALUE;
        int l3LineSize = CACHE_LINE_SIZE;
        long allMask = 0L;
        long pMask = 0L;
        long pPrimaryMask = 0L;
        long pSiblingMask = 0L;
        long eMask = 0L;
        long lpeMask = 0L;
        long bllcMask = 0L;
        int[] pCpuSets = new int[0];
        int[] pPrimaryCpuSets = new int[0];
        int[] eCpuSets = new int[0];
        int[] lpeCpuSets = new int[0];
        int[] bllcPrimaryCpuSets = new int[0];
        int[] nonBllcCpuSets = new int[0];
        int[] allCpuSets = new int[0];
    }
    public static boolean supportsSha() { return ISA_CAPABILITIES.supportsSha(); }
    public static boolean supportsAes() { return ISA_CAPABILITIES.supportsAes(); }
    public static boolean supportsArmSimd() {
        return IS_ARM && (ISA_CAPABILITIES.has(CpuIsaCapabilities.IsaFeature.ARM_NEON)
                || ISA_CAPABILITIES.has(CpuIsaCapabilities.IsaFeature.ARM_SVE)
                || ISA_CAPABILITIES.has(CpuIsaCapabilities.IsaFeature.ARM_SME));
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
