package net.chiretallyn.jing_zero.core.jvm;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * <h1>JvmTopologyArgAdvisor</h1>
 * CPU-Topology-Aware JVM Argument Synthesizer, Cache Manager, and Mandatory Launch Auditor.
 * <p>
 * Probes live hardware topology ({@link CpuArchitecture} P/E/LP-E core counts, SMT, L1/L2/L3 cache
 * sizes, cache-line width, SIMD tier, and total physical RAM) and merges JingZero's fixed core JVM
 * flags (Generational Shenandoah GC, Panama FFM native access, Java Vector API incubator, Compact
 * Object Headers, CodeCache &amp; C2 inlining bounds) with topology-sensitive parameters
 * ({@code -Xms/-Xmx}, {@code CICompilerCount}, {@code ParallelGCThreads}, {@code ConcGCThreads},
 * {@code TLABSize}, {@code AllocatePrefetch*}, {@code ContendedPaddingWidth}).
 * <p>
 * Persists the optimal argument set to {@code config/jing_zero_jvm_args.cache} keyed by hardware
 * fingerprint, and audits {@code RuntimeMXBean.getInputArguments()} at startup so clients launched
 * without mandatory flags are held on {@link net.chiretallyn.jing_zero.ui.JvmArgsRequirementScreen}.
 */
public final class JvmTopologyArgAdvisor {

    public static final String CACHE_FILE_NAME = "jing_zero_jvm_args.cache";
    private static final Logger LOGGER = LogManager.getLogger("JingZero-JvmAdvisor");
    private static final JvmTopologyArgAdvisor INSTANCE = new JvmTopologyArgAdvisor();

    private volatile AuditResult cachedRuntimeAudit = null;

    private JvmTopologyArgAdvisor() {
    }

    public static JvmTopologyArgAdvisor getInstance() {
        return INSTANCE;
    }

    /**
     * Probes the current machine's live CPU topology and physical memory.
     */
    public static TopologySnapshot probeLiveHardware() {
        int physCores = Math.max(2, CpuArchitecture.getPhysicalCores());
        int logCores = Math.max(physCores, CpuArchitecture.getLogicalCores());
        int pCores = Math.max(0, CpuArchitecture.getPCoreCount());
        int eCores = Math.max(0, CpuArchitecture.getECoreCount());
        int lpeCores = Math.max(0, CpuArchitecture.getLpeCoreCount());
        int computeCores = Math.max(2, (pCores + eCores > 0) ? (pCores + eCores) : physCores);
        long l1Bytes = Math.max(0L, CpuArchitecture.getTotalL1CacheBytes());
        long l2Bytes = Math.max(0L, CpuArchitecture.getTotalL2CacheBytes());
        long l3Bytes = Math.max(0L, CpuArchitecture.getTotalL3CacheBytes());
        int cacheLine = CpuArchitecture.getL3CacheLineSize();
        if (cacheLine != 64 && cacheLine != 128) {
            cacheLine = CpuArchitecture.isArm() ? 128 : 64;
        }
        int totalRamGb = detectPhysicalRamGb();
        return new TopologySnapshot(
                CpuArchitecture.getCpuName(),
                CpuArchitecture.getArchitectureType().name(),
                CpuArchitecture.getCoreTopologySummary(),
                CpuArchitecture.getSimdTier().displayName(),
                physCores,
                logCores,
                pCores,
                eCores,
                lpeCores,
                computeCores,
                l1Bytes,
                l2Bytes,
                l3Bytes,
                cacheLine,
                totalRamGb
        );
    }

    private static int detectPhysicalRamGb() {
        try {
            OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sunOs) {
                long bytes = sunOs.getTotalMemorySize();
                if (bytes > 0L) {
                    return Math.max(4, (int) Math.round(bytes / (1024.0 * 1024.0 * 1024.0)));
                }
            }
        } catch (Throwable ignored) {
        }
        float hmRam = HardwareMonitor.ramTotalGb;
        return (hmRam >= 4.0f) ? Math.round(hmRam) : 16;
    }

    /**
     * Synthesizes the complete, topology-optimal JingZero JVM argument list for {@code topo}.
     * On an Intel Core Ultra 5 245K (6P + 8E = 14 cores, L2=26MB, L3=24MB, 64B line, 32GB RAM),
     * this reproduces the exact tuned profile in {@code build.gradle}.
     */
    public static ComputedProfile synthesizeProfile(TopologySnapshot topo) {
        int computeCores = Math.max(2, topo.computeCores());
        int ramGb = Math.max(4, topo.totalRamGb());
        int cacheLine = (topo.cacheLineBytes() == 128) ? 128 : 64;

        // 1. Dynamic Dual-Heap Ceiling (-Xms / -Xmx on-heap + MaxDirectMemorySize / TBB / VMA off-heap)
        //    Non-SC dynamic growth is preserved; ShenandoahRegionSize prevents large DOD/SoA arrays
        //    from falling into humongous allocations.
        int xmsGb;
        int xmxGb;
        int offHeapDirectGb;
        int shenandoahRegionMb;
        int tbbSoftLimitMb;
        int vmaBudgetMb;
        if (ramGb >= 60) {
            xmsGb = 4;
            xmxGb = 10;
            offHeapDirectGb = 8;
            shenandoahRegionMb = 16;
            tbbSoftLimitMb = 6144;
            vmaBudgetMb = 10240;
        } else if (ramGb >= 28) {
            xmsGb = 2;
            xmxGb = 6;
            offHeapDirectGb = 4;
            shenandoahRegionMb = 16;
            tbbSoftLimitMb = 4096;
            vmaBudgetMb = 8192;
        } else if (ramGb >= 15) {
            xmsGb = 2;
            xmxGb = 4;
            offHeapDirectGb = 3;
            shenandoahRegionMb = 8;
            tbbSoftLimitMb = 2560;
            vmaBudgetMb = 5120;
        } else {
            xmsGb = 2;
            xmxGb = 3;
            offHeapDirectGb = 2;
            shenandoahRegionMb = 8;
            tbbSoftLimitMb = 1536;
            vmaBudgetMb = 3072;
        }

        // Scale VMA budget hint conservatively if live GPU VRAM was already reported by HardwareMonitor
        long detectedVramMb = Math.round(HardwareMonitor.gpuVramTotalGb * 1024.0f);
        if (detectedVramMb >= 2048L) {
            vmaBudgetMb = (int) Math.max(1536L, Math.round(detectedVramMb * 0.85));
        }

        // 2. Topology-scaled compiler & Generational Shenandoah GC threads
        int ciCompilerCount = Math.max(3, Math.min(16, (int) Math.round(computeCores * 0.57)));
        int parallelGcThreads = Math.max(2, Math.min(24, (int) Math.round(computeCores * 0.72)));
        int concGcThreads = Math.max(2, Math.min(8, Math.max(2, (parallelGcThreads / 2) - 1)));

        // 3. Cache-hierarchy-scaled Prefetch & TLAB sizing
        long l2PerCoreKb = (topo.l2Bytes() > 0L) ? (topo.l2Bytes() / Math.max(1L, topo.physicalCores()) / 1024L) : 1024L;
        int prefetchLines = (topo.l2Bytes() >= 16L * 1024L * 1024L || topo.l3Bytes() >= 20L * 1024L * 1024L) ? 4 : 3;
        int prefetchDistance = cacheLine * prefetchLines;
        int tlabKb = (l2PerCoreKb >= 1024L) ? 256 : 128;

        // 4. Assemble fixed JingZero core flags + topology-dynamic flags
        List<String> args = new ArrayList<>(56);
        // Core platform & module unlocks
        args.add("-XX:+IgnoreUnrecognizedVMOptions");
        args.add("-Djdk.module.illegalAccess.silent=true");
        args.add("--add-modules");
        args.add("ALL-MODULE-PATH,jdk.incubator.vector");
        args.add("-XX:+UnlockExperimentalVMOptions");
        args.add("-XX:+UnlockDiagnosticVMOptions");

        // Topology-scaled Dual-Heap Memory (no -XX:+AlwaysPreTouch: avoids eager uncommitted region pretouch SIGSEGV under Windows commit pressure)
        args.add("-Xms" + xmsGb + "G");
        args.add("-Xmx" + xmxGb + "G");
        args.add("-XX:MaxDirectMemorySize=" + offHeapDirectGb + "G");

        // Generational Shenandoah GC (RegionSize prevents large DOD/SoA primitive arrays from becoming humongous)
        args.add("-XX:+UseShenandoahGC");
        args.add("-XX:ShenandoahGCMode=generational");
        args.add("-XX:ShenandoahGCHeuristics=adaptive");
        args.add("-XX:ShenandoahRegionSize=" + shenandoahRegionMb + "m");
        args.add("-XX:+ExplicitGCInvokesConcurrent");

        // User-tunable native off-heap & VMA budgets (-Djz.mem.*)
        args.add("-Djz.mem.tbbSoftLimitMb=" + tbbSoftLimitMb);
        args.add("-Djz.mem.tbbHugeThresholdKb=64");
        args.add("-Djz.mem.vmaBudgetMb=" + vmaBudgetMb);
        args.add("-Djz.mem.vramPreTouch=false");

        // Metaspace & CodeCache (right-sized for Panama FFM + oneAPI + Vulkan + Skia without virtual commit bloat)
        args.add("-XX:CompressedClassSpaceSize=512M");
        args.add("-XX:MetaspaceSize=384M");
        args.add("-XX:MaxMetaspaceSize=1G");
        args.add("-XX:InitialCodeCacheSize=128M");
        args.add("-XX:ReservedCodeCacheSize=512M");
        args.add("-XX:+SegmentedCodeCache");

        // Cache-hierarchy Prefetch & TLAB
        args.add("-XX:AllocatePrefetchStyle=1");
        args.add("-XX:AllocatePrefetchLines=" + prefetchLines);
        args.add("-XX:AllocatePrefetchStepSize=" + cacheLine);
        args.add("-XX:AllocatePrefetchDistance=" + prefetchDistance);
        args.add("-XX:TLABSize=" + tlabKb + "k");
        args.add("-XX:MinTLABSize=8k");
        args.add("-XX:TLABWasteIncrement=1");
        args.add("-XX:ContendedPaddingWidth=" + cacheLine);

        // Topology-scaled JIT & GC threads + Priority Policy
        args.add("-XX:CICompilerCount=" + ciCompilerCount);
        args.add("-XX:ParallelGCThreads=" + parallelGcThreads);
        args.add("-XX:ConcGCThreads=" + concGcThreads);
        args.add("-XX:+UseThreadPriorities");
        args.add("-XX:ThreadPriorityPolicy=1");
        args.add("-XX:CompilerThreadPriority=3");
        args.add("-XX:+UseCriticalJavaThreadPriority");
        args.add("-XX:VMThreadPriority=7");
        args.add("-XX:+UseCompactObjectHeaders");
        args.add("-XX:+UseStringDeduplication");
        boolean profilingEnabled = Boolean.getBoolean("jz.profile")
                || Boolean.getBoolean("jingzero.profiling")
                || Boolean.getBoolean("jz.profile.vtune")
                || Boolean.getBoolean("jz.profile.advisor")
                || Boolean.getBoolean("jz.profile.nvtx");
        if (profilingEnabled) {
            args.add("-Djz.profile=true");
            args.add("-XX:+PreserveFramePointer");
            args.add("-XX:+DebugNonSafepoints");
            args.add("-XX:-PerfDisableSharedMem");
        } else {
            args.add("-XX:+PerfDisableSharedMem");
        }

        // Stutter elimination & Panama FFM C2 inlining
        args.add("-XX:GuaranteedSafepointInterval=0");
        args.add("-XX:MaxInlineLevel=18");
        args.add("-XX:MaxInlineSize=270");
        args.add("-Xss2M");

        // Deep reflection & Panama native access
        args.add("--add-opens");
        args.add("java.base/java.lang=ALL-UNNAMED");
        args.add("--add-opens");
        args.add("java.base/java.lang.reflect=ALL-UNNAMED");
        args.add("--add-opens");
        args.add("java.base/java.nio=ALL-UNNAMED");
        args.add("--add-opens");
        args.add("java.base/java.util=ALL-UNNAMED");
        args.add("--add-opens");
        args.add("java.base/sun.misc=ALL-UNNAMED");
        args.add("--add-opens");
        args.add("java.base/jdk.internal.misc=ALL-UNNAMED");
        args.add("--add-opens");
        args.add("java.base/jdk.internal.foreign=ALL-UNNAMED");
        args.add("-Djdk.attach.allowAttachSelf=true");
        args.add("-XX:+EnableDynamicAgentLoading");
        args.add("--enable-native-access=ALL-UNNAMED");
        args.add("--enable-preview");

        Map<String, String> dynamicSummary = new LinkedHashMap<>();
        dynamicSummary.put("-Xms / -Xmx", xmsGb + "G / " + xmxGb + "G (" + ramGb + " GB RAM)");
        dynamicSummary.put("MaxDirectMemorySize", offHeapDirectGb + "G");
        dynamicSummary.put("ShenandoahRegionSize", shenandoahRegionMb + "m");
        dynamicSummary.put("jz.mem.tbbSoftLimitMb", Integer.toString(tbbSoftLimitMb));
        dynamicSummary.put("jz.mem.vmaBudgetMb", Integer.toString(vmaBudgetMb));
        dynamicSummary.put("CICompilerCount", Integer.toString(ciCompilerCount));
        dynamicSummary.put("ParallelGCThreads", Integer.toString(parallelGcThreads));
        dynamicSummary.put("ConcGCThreads", Integer.toString(concGcThreads));
        dynamicSummary.put("TLABSize", tlabKb + "k");
        dynamicSummary.put("PrefetchLines / Dist", prefetchLines + " / " + prefetchDistance + "B");
        dynamicSummary.put("ContendedPadding", cacheLine + "B");

        String singleLine = String.join(" ", args);
        return new ComputedProfile(topo, topo.fingerprint(), List.copyOf(args), singleLine, dynamicSummary);
    }

    /**
     * Loads the cached profile if the hardware fingerprint matches; otherwise writes a fresh
     * {@code config/jing_zero_jvm_args.cache} file and returns the computed profile.
     */
    public static Path persistCache(Path configDir, ComputedProfile profile) {
        Path dir = (configDir != null) ? configDir : Path.of("config");
        Path cachePath = dir.resolve(CACHE_FILE_NAME);
        try {
            Files.createDirectories(dir);
            if (Files.isRegularFile(cachePath)) {
                String existing = Files.readString(cachePath, StandardCharsets.UTF_8);
                if (existing.contains("topologyFingerprint=" + profile.fingerprint())
                        && !existing.contains("-XX:+AlwaysPreTouch")) {
                    return cachePath;
                }
            }
            StringBuilder sb = new StringBuilder(1536);
            sb.append("# JingZero Topology-Tuned JVM Argument Cache (Auto-generated)\n");
            sb.append("# Paste 'recommendedArgs' into your standard launcher (Prism / Modrinth / CurseForge / Vanilla) JVM Arguments.\n");
            sb.append("topologyFingerprint=").append(profile.fingerprint()).append('\n');
            sb.append("cpuName=").append(profile.topology().cpuName()).append('\n');
            sb.append("architecture=").append(profile.topology().architectureName()).append('\n');
            sb.append("coreTopology=").append(profile.topology().coreTopologySummary()).append('\n');
            sb.append("simdTier=").append(profile.topology().simdTier()).append('\n');
            sb.append("cacheLineBytes=").append(profile.topology().cacheLineBytes()).append('\n');
            sb.append("totalRamGb=").append(profile.topology().totalRamGb()).append('\n');
            for (var entry : profile.dynamicParameters().entrySet()) {
                sb.append("tuned.").append(entry.getKey().replace(" ", "")).append('=').append(entry.getValue()).append('\n');
            }
            sb.append("recommendedArgs=").append(profile.singleLineArgs()).append('\n');
            Files.writeString(cachePath, sb.toString(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            LOGGER.warn("[JvmTopologyArgAdvisor] Could not persist JVM arg cache to {}: {}", cachePath, t.getMessage());
        }
        return cachePath;
    }

    /**
     * Audits an arbitrary list of JVM input arguments against {@code profile}'s mandatory JingZero requirements.
     */
    public static AuditResult auditArguments(List<String> actualArgs, ComputedProfile profile, Path cachePath) {
        List<String> safeActual = (actualArgs != null) ? actualArgs : List.of();
        String joined = " " + String.join(" ", safeActual) + " ";
        String joinedLower = joined.toLowerCase(Locale.ROOT);

        List<String> missing = new ArrayList<>();

        // 1. Mandatory Core JingZero Engine Flags
        if (!joinedLower.contains("jdk.incubator.vector")) {
            missing.add("--add-modules ALL-MODULE-PATH,jdk.incubator.vector");
        }
        if (!joined.contains("--enable-native-access")) {
            missing.add("--enable-native-access=ALL-UNNAMED");
        }
        if (!joined.contains("--enable-preview")) {
            missing.add("--enable-preview");
        }
        if (!joined.contains("-XX:+UseShenandoahGC")) {
            missing.add("-XX:+UseShenandoahGC");
        }
        if (!joined.contains("-XX:ShenandoahGCMode=generational")) {
            missing.add("-XX:ShenandoahGCMode=generational");
        }
        if (!joined.contains("-XX:+UseCompactObjectHeaders")) {
            missing.add("-XX:+UseCompactObjectHeaders");
        }
        if (!joined.contains("-XX:ReservedCodeCacheSize=")) {
            missing.add("-XX:ReservedCodeCacheSize=512M");
        }
        if (!joined.contains("-XX:+UnlockExperimentalVMOptions")) {
            missing.add("-XX:+UnlockExperimentalVMOptions");
        }
        if (!joinedLower.contains("java.base/java.lang=all-unnamed")) {
            missing.add("--add-opens java.base/java.lang=ALL-UNNAMED");
        }

        // 2. Mandatory Topology-Sensitive Tuning Flags (must be explicitly configured for this CPU!)
        if (!joined.contains("-XX:CICompilerCount=")) {
            missing.add("-XX:CICompilerCount=" + profile.dynamicParameters().get("CICompilerCount"));
        }
        if (!joined.contains("-XX:ParallelGCThreads=")) {
            missing.add("-XX:ParallelGCThreads=" + profile.dynamicParameters().get("ParallelGCThreads"));
        }
        if (!joined.contains("-XX:ConcGCThreads=")) {
            missing.add("-XX:ConcGCThreads=" + profile.dynamicParameters().get("ConcGCThreads"));
        }
        if (!joined.contains("-XX:TLABSize=")) {
            missing.add("-XX:TLABSize=" + profile.dynamicParameters().get("TLABSize"));
        }
        if (!joined.contains("-XX:ContendedPaddingWidth=")) {
            missing.add("-XX:ContendedPaddingWidth=" + profile.topology().cacheLineBytes());
        }

        boolean compliant = missing.isEmpty();
        return new AuditResult(compliant, List.copyOf(missing), profile, cachePath);
    }

    /**
     * Audits the currently running JVM once, caches the optimal topology profile to
     * {@code config/jing_zero_jvm_args.cache}, and returns the compliance result.
     */
    public AuditResult auditCurrentRuntime() {
        AuditResult cached = cachedRuntimeAudit;
        if (cached != null) {
            return cached;
        }
        TopologySnapshot topo = probeLiveHardware();
        ComputedProfile profile = synthesizeProfile(topo);
        Path cachePath = persistCache(Path.of("config"), profile);
        List<String> runtimeArgs = ManagementFactory.getRuntimeMXBean().getInputArguments();
        AuditResult result = auditArguments(runtimeArgs, profile, cachePath);
        cachedRuntimeAudit = result;

        if (result.compliant()) {
            LOGGER.info("[JvmTopologyArgAdvisor] JVM launch arguments VERIFIED compliant for {} ({}, RAM={}GB). Cache: {}",
                    topo.cpuName(), topo.coreTopologySummary(), topo.totalRamGb(), cachePath.toAbsolutePath());
        } else {
            LOGGER.warn("[JvmTopologyArgAdvisor] Missing {} mandatory JingZero JVM argument(s): {}. Cache written to: {}",
                    result.missingMandatoryArgs().size(), result.missingMandatoryArgs(), cachePath.toAbsolutePath());
        }
        return result;
    }

    public record TopologySnapshot(
            String cpuName,
            String architectureName,
            String coreTopologySummary,
            String simdTier,
            int physicalCores,
            int logicalCores,
            int pCores,
            int eCores,
            int lpeCores,
            int computeCores,
            long l1Bytes,
            long l2Bytes,
            long l3Bytes,
            int cacheLineBytes,
            int totalRamGb
    ) {
        public String fingerprint() {
            return architectureName + "|" + physicalCores + "c|" + pCores + "P-" + eCores + "E-" + lpeCores + "LPE|"
                    + (l2Bytes / 1024L) + "K-L2|" + (l3Bytes / 1024L) + "K-L3|" + cacheLineBytes + "B|" + totalRamGb + "G";
        }
    }

    public record ComputedProfile(
            TopologySnapshot topology,
            String fingerprint,
            List<String> argumentTokens,
            String singleLineArgs,
            Map<String, String> dynamicParameters
    ) {
    }

    public record AuditResult(
            boolean compliant,
            List<String> missingMandatoryArgs,
            ComputedProfile profile,
            Path cacheFile
    ) {
    }
}
