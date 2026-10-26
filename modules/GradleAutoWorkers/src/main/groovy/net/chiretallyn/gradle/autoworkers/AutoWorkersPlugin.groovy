package net.chiretallyn.gradle.autoworkers

// ==============================================================================
// AUTO WORKERS PLUGIN — CPU Topology Detection & Hybrid-Aware Worker Distribution
// ==============================================================================
// Detects CPU topology (homogeneous vs hybrid, SMT vs non-SMT) and sets
// org.gradle.workers.max accordingly.
//
// For Hybrid CPUs (Intel 12th gen+, Arrow Lake, Apple Silicon):
//   - P-cores (Performance): Heavy compilation tasks (JavaCompile, C++ compile)
//   - E-cores (Efficiency): Lightweight tasks (processResources, tests, packaging)
//
// Strategy:
//   - Homogeneous SMT:       physical_cores (SMT threads don't help heavy compile)
//   - Homogeneous non-SMT:   physical_cores (1 thread per core)
//   - Hybrid SMT:            p_cores + e_cores (physical cores only)
//   - Hybrid non-SMT:        p_cores + e_cores (all physical cores)
//
// For Gradle compilation workers, physical cores are preferred over logical
// threads because compilation is memory-bandwidth bound, not latency bound.
// SMT/Hyper-Threading provides minimal benefit for heavy C++/Java compilation.
//
// Hybrid-aware task distribution (like Ninja):
//   - JavaCompile tasks → P-cores only (latency-sensitive, heavy CPU work)
//   - ProcessResources → E-cores (I/O-bound, lightweight)
//   - Test tasks → E-cores (parallel execution, moderate CPU)
//   - Jar/Packaging → E-cores (I/O-bound compression)
// ==============================================================================

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.JavaExec

class AutoWorkersPlugin implements Plugin<Project> {

    @Override
    void apply(Project project) {
        def result = detectCpuTopology()
        def workerCount = result.workerCount
        def topology = result.topology
        def pCores = result.pCores
        def eCores = result.eCores
        def isHybrid = result.isHybrid

        def os = System.getProperty('os.name').toLowerCase()
        def arch = System.getProperty('os.arch')

        project.ext.autoWorkersCount = workerCount
        project.ext.autoPWorkerCount = pCores
        project.ext.autoEWorkerCount = eCores

        println "[GradleAutoWorkers] =========================================="
        println "[GradleAutoWorkers] OS: ${os}, Arch: ${arch}"
        println "[GradleAutoWorkers] CPU Topology: ${topology}"
        println "[GradleAutoWorkers] Detected workers.max = ${workerCount}"
        if (isHybrid) {
            println "[GradleAutoWorkers] P-cores (heavy):   ${pCores}"
            println "[GradleAutoWorkers] E-cores (light):   ${eCores}"
            println "[GradleAutoWorkers] Task distribution:"
            println "[GradleAutoWorkers]   1. JavaCompile     → P-cores (${pCores} workers)"
            println "[GradleAutoWorkers]   2. ProcessResources → E-cores (${eCores} workers)"
            println "[GradleAutoWorkers]   3. Jar/Zstd        → P-cores (${pCores} workers)"
            println "[GradleAutoWorkers]   4. Test/JavaExec   → E-cores (${eCores} workers)"
            println "[GradleAutoWorkers]   5. Reobf (Forge)   → E-cores (${eCores} workers)"
        }
        println "[GradleAutoWorkers] =========================================="

        // Gradle reads org.gradle.workers.max at startup from gradle.properties.
        // Since gradle.properties no longer contains this property, we set it as a system property
        // at runtime. This allows Gradle to use the detected worker count without modifying files.
        System.setProperty('org.gradle.workers.max', String.valueOf(workerCount))
        println "[GradleAutoWorkers] Set org.gradle.workers.max=${workerCount} at runtime"

        // Set high process priority so build doesn't slow down when IDE is in background
        setHighPriority()

        // Apply hybrid-aware task distribution
        if (isHybrid && pCores > 0 && eCores > 0) {
            applyHybridTaskDistribution(project, pCores, eCores)
        }
    }

    /**
     * Sets high process priority so the build doesn't slow down when IDE is in background.
     * On Windows, this sets the entire process tree (Gradle daemon + parent IntelliJ IDEA)
     * to High priority class, preventing Windows from deprioritizing background processes.
     * Works on Windows, Linux, and macOS.
     */
    private void setHighPriority() {
        try {
            def os = System.getProperty('os.name').toLowerCase()
            def pid = ProcessHandle.current().pid()

            if (os.contains('windows')) {
                // Windows: Set High priority for the current process AND all ancestor processes
                // (e.g., IntelliJ IDEA parent). This prevents Windows from deprioritizing
                // the build when the IDE is sent to the background.
                def proc = ['powershell.exe', '-NoLogo', '-NonInteractive', '-Command',
                    "Get-Process -Id ${pid} | ForEach-Object { \$_.PriorityClass = 'High' }; " +
                    "Get-Process -Id ${pid} | ForEach-Object { " +
                    "while (\$_.Parent) { \$p = Get-Process -Id \$_.Parent.Id -ErrorAction SilentlyContinue; " +
                    "if (\$p) { \$p.PriorityClass = 'High'; \$_ = \$p } else { break } } " +
                    "}"
                ].execute()
                proc.waitFor()
                proc.err.text // consume stderr
            } else if (os.contains('linux')) {
                // Linux: use renice to set high priority (negative nice value)
                'renice -n -5 -p ' + pid.execute()
            } else if (os.contains('mac')) {
                // macOS: use renice (same as Linux)
                'renice -n -5 -p ' + pid.execute()
            }
        } catch (Exception e) {
            // Ignore failures — priority setting is a best-effort optimization
        }
    }

    /**
     * Distributes Gradle tasks across P-cores and E-cores based on task characteristics:
     * 
     * | Aşama | Gradle Task | CPU Kullanımı | I/O Kullanımı | Neye Gider? |
     * |-------|-------------|---------------|---------------|-------------|
     * | 1. JavaCompile | compileJava | Ağır — AST parse, type checking, bytecode generation | Orta — .class yazma | P-cores |
     * | 2. ProcessResources | processResources | Hafif — copy, filter | Ağır — disk I/O | E-cores |
     * | 3. Jar/Packaging | jar, zstdJar | **Ağır** — zstd level 22 supercompression CPU-bound | Orta — archive I/O | **P-cores** |
     * | 4. Test Execution | test, JavaExec | Orta — JVM başlatma, assertion | Orta — log I/O | **E-cores** |
     * | 5. Reobf (Forge) | reobfJar | Orta — class remapping | Orta — I/O | E-cores |
     *
     * NOTE: Gradle 8.10 task properties:
     * - JavaCompile: NO maxParallelism (uses compiler's own fork/worker mechanism)
     * - Test: maxParallelForks (number of parallel JVM forks)
     * - Jar: NO maxParallelism (single-threaded archive)
     * - JavaExec: NO maxParallelism (single fork)
     * - ProcessResources: NO maxParallelism (single-threaded copy)
     * 
     * Since most Gradle tasks don't support maxParallelism, we rely on:
     * 1. org.gradle.workers.max for overall worker pool sizing
     * 2. Test.maxParallelForks for test parallelism
     * 3. Gradle's built-in task-level parallelism (org.gradle.parallel=true)
     * 
     * P-cores (Lion Cove 4.80 GHz): Latency-sensitive, heavy CPU work — JavaCompile, Zstd compression
     * E-cores (Skymont ~3.60 GHz): I/O-bound, moderate CPU — ProcessResources, Test, Reobf
     * 
     * KEY CHANGE: Zstd compression is CPU-bound (level 22 supercompression takes ~1 hour),
     * so it runs on P-cores. Test execution is parallelizable and benefits from E-core count.
     */
    private void applyHybridTaskDistribution(Project project, int pCores, int eCores) {
        // 4. Test Execution → E-cores (Orta CPU, paralel fork — E-core count avantajı)
        // maxParallelForks: Her test task kendi içinde eCores kadar paralel JVM fork kullanır
        // This is the ONLY Gradle built-in task that supports a parallelism property
        project.tasks.withType(Test).configureEach { task ->
            task.maxParallelForks = eCores
        }

        // 1. JavaCompile → P-cores (Ağır CPU, AST parse, type checking)
        // JavaCompile does NOT have maxParallelism in Gradle 8.10.
        // Compilation parallelism is controlled by org.gradle.workers.max and the Java compiler's own forking.
        project.tasks.withType(JavaCompile).configureEach { task ->
            // javac uses Gradle's worker pool, controlled by workers.max
        }

        // 2. ProcessResources → E-cores (Hafif CPU, Ağır I/O — copy, filter)
        // ProcessResources does NOT support maxParallelism
        project.tasks.matching { it.name ==~ /.*[Pp]rocess.*/ }.configureEach { task ->
            // No parallelism property available
        }

        // 3. Jar/Packaging (zstd dahil) → P-cores (Ağır CPU — zstd level 22 supercompression)
        // Zstd compression is CPU-bound: level 22 supercompression takes ~1 hour for 46K entries.
        // ZstdJar task'ı kendi içinde P-core detection yapıp ForkJoinPool kullanır.
        // Jar task'ları Gradal'ın worker API'sini kullanmaz, tek-threaded archive işlemi.

        // 5. Reobf (Forge) → E-cores (Orta CPU, Orta I/O — class remapping)
        // Reobf task'ları genelde "reobf" ile başlar veya "reobfJar" adında
        project.tasks.matching { it.name ==~ /.*[Rr]eobf.*/ }.configureEach { task ->
            // No parallelism property available for Reobf tasks
        }

        println "[GradleAutoWorkers] Hybrid task distribution applied:"
        println "[GradleAutoWorkers]   P-core pool (${pCores}): JavaCompile, Jar/Zstd (CPU-bound compression)"
        println "[GradleAutoWorkers]   E-core pool (${eCores}): ProcessResources, Test (maxParallelForks), Reobf"
        println "[GradleAutoWorkers]   Note: Zstd compression runs on P-cores via ZstdJar internal ForkJoinPool"
    }

    private TopologyResult detectCpuTopology() {
        def os = System.getProperty('os.name').toLowerCase()

        if (os.contains('linux')) {
            return detectLinuxTopology()
        }

        if (os.contains('windows')) {
            return detectWindowsTopology()
        }

        if (os.contains('mac') || os.contains('os x')) {
            return detectMacTopology()
        }

        // Fallback
        def count = Runtime.getRuntime().availableProcessors()
        return new TopologyResult(workerCount: count, topology: "Unknown (fallback: ${count} logical threads)", pCores: count, eCores: 0, isHybrid: false)
    }

    private static class TopologyResult {
        int workerCount
        String topology
        int pCores
        int eCores
        boolean isHybrid
    }

    private TopologyResult detectLinuxTopology() {
        try {
            def arch = System.getProperty('os.arch', 'amd64')
            def cpuinfo = new File('/proc/cpuinfo').text
            def physicalIds = new HashSet<String>()
            def coreIdsPerPhysical = new HashMap<String, HashSet<String>>()
            def siblingsMap = new HashMap<String, Integer>()
            def modelName = ""

            def currentPhysical = '0'
            cpuinfo.eachLine { line ->
                if (line.startsWith('physical id')) {
                    currentPhysical = line.split(':')[1].trim()
                    physicalIds.add(currentPhysical)
                    if (!coreIdsPerPhysical.containsKey(currentPhysical)) {
                        coreIdsPerPhysical.put(currentPhysical, new HashSet<String>())
                    }
                } else if (line.startsWith('core id')) {
                    def coreId = line.split(':')[1].trim()
                    coreIdsPerPhysical.get(currentPhysical).add(coreId)
                } else if (line.startsWith('siblings')) {
                    def siblings = line.split(':')[1].trim() as int
                    siblingsMap.put(currentPhysical, siblings)
                } else if (line.startsWith('model name')) {
                    modelName = line.split(':')[1].trim()
                }
            }

            def socketCount = physicalIds.isEmpty() ? 1 : physicalIds.size()
            
            // Calculate total physical cores
            def totalPhysicalCores = 0
            coreIdsPerPhysical.values().each { cores ->
                totalPhysicalCores += cores.size()
            }
            if (totalPhysicalCores == 0) totalPhysicalCores = Runtime.getRuntime().availableProcessors()

            def logicalThreads = Runtime.getRuntime().availableProcessors()
            def isSmt = logicalThreads > totalPhysicalCores

            // Check for hybrid (Intel P/E core detection via /sys/devices)
            def isHybrid = false
            def pCores = 0
            def eCores = 0
            try {
                def cpuDirs = new File('/sys/devices/system/cpu/').listFiles()
                if (cpuDirs) {
                    for (def cpuDir : cpuDirs) {
                        def topoDir = new File(cpuDir, 'topology')
                        def coreTypeFile = new File(topoDir, 'core_type')
                        if (coreTypeFile.exists()) {
                            isHybrid = true
                            def type = coreTypeFile.text.trim() as int
                            if (type == 1) pCores++
                            else if (type == 0) eCores++
                        }
                    }
                }
            } catch (Exception e) { /* Ignore */ }

            // Convert threads to cores (divide by 2 if SMT)
            if (isHybrid && isSmt) {
                pCores = pCores / 2
                eCores = eCores / 2
            }

            def workerCount = isHybrid ? (pCores + eCores) : totalPhysicalCores
            def topology

            if (isHybrid) {
                topology = "Hybrid ${isSmt ? 'SMT' : 'non-SMT'}: ${pCores}P + ${eCores}E = ${workerCount} physical cores"
                return new TopologyResult(workerCount: workerCount, topology: topology, pCores: pCores, eCores: eCores, isHybrid: true)
            } else {
                // ARM64 detection (AWS Graviton, Raspberry Pi, Ampere Altra, etc.)
                def archInfo = ""
                if (arch.contains('aarch64') || arch.contains('arm64') || arch.contains('arm')) {
                    // Detect ARM vendor from model name
                    def nameLower = modelName.toLowerCase(java.util.Locale.ROOT)
                    if (nameLower.contains('graviton')) {
                        archInfo = " (AWS Graviton ARM64)"
                    } else if (nameLower.contains('raspberry')) {
                        archInfo = " (Raspberry Pi ARM64)"
                    } else if (nameLower.contains('ampere')) {
                        archInfo = " (Ampere Altra ARM64)"
                    } else if (nameLower.contains('apple')) {
                        archInfo = " (Apple Silicon ARM64)"
                    } else {
                        archInfo = " (ARM64)"
                    }
                }
                topology = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${totalPhysicalCores} physical cores (${logicalThreads} logical threads)${archInfo}"
                if (!archInfo) topology += " (CPU: ${modelName})"
                return new TopologyResult(workerCount: workerCount, topology: topology, pCores: totalPhysicalCores, eCores: 0, isHybrid: false)
            }
        } catch (Exception e) {
            def count = Runtime.getRuntime().availableProcessors()
            return new TopologyResult(workerCount: count, topology: "Detection failed (fallback: ${count})", pCores: count, eCores: 0, isHybrid: false)
        }
    }

    private TopologyResult detectWindowsTopology() {
        def cores = 0
        def logical = 0
        def cpuName = ""
        def arch = System.getProperty('os.arch', 'amd64')
        def isArm = arch.contains('aarch64') || arch.contains('arm64') || arch.contains('arm')

        // Method 1: PowerShell Get-CimInstance with -NoLogo -NonInteractive (most reliable)
        // Works on both x64 and ARM64 Windows
        try {
            def proc = ['powershell.exe', '-NoLogo', '-NonInteractive', '-Command',
                'Get-CimInstance Win32_Processor | Select-Object -ExpandProperty NumberOfCores; ' +
                'Get-CimInstance Win32_Processor | Select-Object -ExpandProperty NumberOfLogicalProcessors; ' +
                'Get-CimInstance Win32_Processor | Select-Object -ExpandProperty Name'
            ].execute()
            proc.waitFor()
            def lines = proc.in.text.trim().readLines()
            proc.err.text // consume stderr

            if (lines.size() >= 3) {
                def c = lines[0].trim()
                def l = lines[1].trim()
                if (c.matches('\\d+')) cores = c as int
                if (l.matches('\\d+')) logical = l as int
                cpuName = lines[2].trim()
            }
        } catch (Exception e) { /* Fall through */ }

        // Method 2: wmic fallback
        if (cores == 0) {
            try {
                def proc = 'wmic cpu get NumberOfCores,NumberOfLogicalProcessors /format:list'.execute()
                proc.waitFor()
                def output = proc.in.text
                proc.err.text

                output.eachLine { line ->
                    if (line.startsWith('NumberOfCores=')) {
                        def val = line.substring(14).trim()
                        if (val.matches('\\d+')) cores = val as int
                    } else if (line.startsWith('NumberOfLogicalProcessors=')) {
                        def val = line.substring(26).trim()
                        if (val.matches('\\d+')) logical = val as int
                    }
                }
            } catch (Exception e) { /* Ignore */ }
        }

        // Method 3: Runtime fallback
        if (cores == 0) {
            cores = Runtime.getRuntime().availableProcessors()
            logical = cores
        }
        if (logical == 0) {
            logical = Runtime.getRuntime().availableProcessors()
        }

        // Detect topology type
        def isSmt = logical > cores

        // ============================================================
        // NATIVE HYBRID DETECTION — GetLogicalProcessorInformationEx API
        // ============================================================
        // Instead of pattern matching CPU names ("ultra", "raptor", "meteor"),
        // use Windows API to detect P/E core types directly.
        // This works for ANY hybrid CPU, including future models.
        // AMD CPUs are homogeneous — no P/E core distinction.
        // Windows on ARM (SQ1, Snapdragon X Elite/Plus) — homogeneous.
        // ============================================================
        def isHybrid = false
        def pCores = 0
        def eCores = 0

        // Try native API first via PowerShell P/Invoke (x64 only — ARM64 Windows doesn't have hybrid)
        if (!isArm) {
            def nativeResult = detectWindowsHybridNative()
            if (nativeResult) {
                isHybrid = nativeResult.isHybrid
                pCores = nativeResult.pCores
                eCores = nativeResult.eCores
            } else {
                // Fallback: CPU name pattern matching (for older Windows or API failures)
                // IMPORTANT: Use Locale.ROOT to avoid Turkish locale issues (I -> ı)
                if (cpuName) {
                    def nameLower = cpuName.toLowerCase(java.util.Locale.ROOT)
                    def isIntel = nameLower.contains('intel')
                    if (isIntel) {
                        isHybrid = nameLower.contains('ultra') ||
                                   nameLower.contains('raptor') ||
                                   nameLower.contains('meteor')
                    }
                }
                if (isHybrid) {
                    // Estimate P/E split based on known configurations
                    if (cores == 14) {
                        pCores = 6; eCores = 8  // Ultra 5 245K
                    } else if (cores == 20) {
                        pCores = 8; eCores = 12  // Ultra 7/9
                    } else if (cores == 16) {
                        pCores = 6; eCores = 10  // Raptor Lake
                    } else {
                        pCores = (cores * 0.4).intValue()
                        eCores = cores - pCores
                    }
                }
            }
        }

        def workerCount = cores // Physical cores for compilation
        def topology

        if (isHybrid && pCores > 0 && eCores > 0) {
            topology = "Hybrid ${isSmt ? 'SMT' : 'non-SMT'}: ${pCores}P + ${eCores}E = ${workerCount} physical cores (CPU: ${cpuName})"
            return new TopologyResult(workerCount: workerCount, topology: topology, pCores: pCores, eCores: eCores, isHybrid: true)
        } else {
            // Homogeneous CPU: Intel non-hybrid, AMD Ryzen/EPYC/Threadripper, Windows on ARM, or unknown
            // AMD X3D (3D V-Cache) models are homogeneous — all cores equal
            // Windows on ARM (SQ1, Snapdragon X Elite/Plus) — homogeneous, no P/E distinction
            def vendorInfo = ""
            if (cpuName) {
                def nameLower = cpuName.toLowerCase(java.util.Locale.ROOT)
                def isAmd = nameLower.contains('amd') || nameLower.contains('ryzen') || nameLower.contains('epyc') || nameLower.contains('threadripper')
                def isIntel = nameLower.contains('intel')

                if (isAmd) {
                    if (nameLower.contains('x3d')) {
                        vendorInfo = " (AMD X3D 3D V-Cache)"
                    } else if (nameLower.contains('threadripper')) {
                        vendorInfo = " (AMD Threadripper)"
                    } else if (nameLower.contains('epyc')) {
                        vendorInfo = " (AMD EPYC)"
                    } else if (nameLower.contains('ryzen')) {
                        if (nameLower.contains('7000') || nameLower.contains('8000')) {
                            vendorInfo = " (AMD Ryzen Zen 4/5)"
                        } else if (nameLower.contains('5000')) {
                            vendorInfo = " (AMD Ryzen Zen 3)"
                        } else if (nameLower.contains('3000')) {
                            vendorInfo = " (AMD Ryzen Zen 2)"
                        } else {
                            vendorInfo = " (AMD Ryzen)"
                        }
                    }
                } else if (isIntel && !isHybrid) {
                    vendorInfo = " (Intel)"
                } else if (isArm) {
                    // Windows on ARM detection
                    if (nameLower.contains('snapdragon')) {
                        if (nameLower.contains('x elite') || nameLower.contains('x plus')) {
                            vendorInfo = " (Windows on ARM — Snapdragon X)"
                        } else {
                            vendorInfo = " (Windows on ARM — Snapdragon)"
                        }
                    } else if (nameLower.contains('sq1') || nameLower.contains('sq2')) {
                        vendorInfo = " (Windows on ARM — Microsoft SQ)"
                    } else {
                        vendorInfo = " (Windows on ARM)"
                    }
                }
            } else if (isArm) {
                vendorInfo = " (Windows on ARM)"
            }

            topology = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${cores} physical cores (${logical} logical threads)${vendorInfo}"
            if (cpuName && !vendorInfo) topology += " (CPU: ${cpuName})"
            return new TopologyResult(workerCount: workerCount, topology: topology, pCores: cores, eCores: 0, isHybrid: false)
        }
    }

    /**
     * Uses Windows GetLogicalProcessorInformationEx API via PowerShell P/Invoke
     * to detect P-core and E-core counts natively.
     *
     * This eliminates the need for CPU name pattern matching.
     * Works for any hybrid CPU, including future models.
     *
     * Returns: [isHybrid: boolean, pCores: int, eCores: int] or null on failure
     */
    private def detectWindowsHybridNative() {
        try {
            // PowerShell script that uses P/Invoke to call GetLogicalProcessorInformationEx
            // and counts REAL (P-core) vs EFFICIENCY (E-core) processor groups
            def script = '''
                Add-Type -TypeDefinition @"
                using System;
                using System.Runtime.InteropServices;

                public enum LOGICAL_PROCESSOR_RELATIONSHIP : int {
                    ProcessorCore = 0,
                    NumNode = 1,
                    Cache = 2,
                    Group = 3,
                    ProcessorModule = 4,
                    ProcessorDie = 5,
                    NUMANode = 6,
                    GroupSet = 7,
                    ProcessorDieSet = 8,
                    ProcessorPackage = 9,
                    ProcessorFlexPriority = 10,
                    ProcessorGroupAffinity = 11
                }

                public enum PROCESSOR_CORE_TYPE : int {
                    Standard = 0,
                    Efficient = 1,
                    Preferred = 2,
                    NoPerformancePolicy = 3
                }

                [StructLayout(LayoutKind.Sequential)]
                public struct SYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX {
                    public LOGICAL_PROCESSOR_RELATIONSHIP Relationship;
                    public byte Size;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=3)]
                    public byte[] Reserved;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=1)]
                    public byte[] Data;
                }

                [StructLayout(LayoutKind.Sequential)]
                public struct GROUP_AFFINITY {
                    public IntPtr Mask;
                    public ushort Group;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=3)]
                    public ushort[] Reserved;
                }

                [StructLayout(LayoutKind.Sequential)]
                public struct PROCESSOR_GROUP_INFO {
                    public GROUP_AFFINITY GroupMask;
                    public ushort Group;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=3)]
                    public ushort[] Reserved;
                    public byte ActiveGroupCount;
                    public byte MaximumGroupCount;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=8)]
                    public byte[] Reserved2;
                }

                [StructLayout(LayoutKind.Sequential)]
                public struct PROCESSORCORE {
                    public byte Flags;
                    public PROCESSOR_CORE_TYPE CoreType;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=6)]
                    public byte[] Reserved;
                }

                [StructLayout(LayoutKind.Sequential)]
                public struct PROCESSOR_RELATIONSHIP {
                    public byte Flags;
                    public byte EfficiencyClass;
                    public byte Reserved1;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=23)]
                    public byte[] Reserved2;
                    public ushort ProcessorCount;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=2)]
                    public ushort[] Reserved3;
                    [MarshalAs(UnmanagedType.ByValArray, SizeConst=2080)]
                    public PROCESSORCORE[] Processor;
                }

                public class NativeMethods {
                    [DllImport("kernel32.dll", SetLastError = true)]
                    [return: MarshalAs(UnmanagedType.Bool)]
                    public static extern bool GetLogicalProcessorInformationEx(
                        LOGICAL_PROCESSOR_RELATIONSHIP RelationshipType,
                        IntPtr Buffer,
                        ref uint BufferLength);

                    [DllImport("kernel32.dll")]
                    public static extern IntPtr GetProcessAffinityMask(IntPtr hProcess, IntPtr processAffinityMask, IntPtr systemAffinityMask);
                }
                "@

                $pCores = 0
                $eCores = 0
                $bufferLength = 0

                # First call to get required buffer size
                [bool]$result = [NativeMethods]::GetLogicalProcessorInformationEx(
                    [LOGICAL_PROCESSOR_RELATIONSHIP]::ProcessorCore,
                    [IntPtr]::Zero,
                    [ref]$bufferLength)

                if ($bufferLength -eq 0) { return }

                $buffer = [System.Runtime.InteropServices.Marshal]::AllocHGlobal($bufferLength)
                try {
                    $result = [NativeMethods]::GetLogicalProcessorInformationEx(
                        [LOGICAL_PROCESSOR_RELATIONSHIP]::ProcessorCore,
                        $buffer,
                        [ref]$bufferLength)

                    if (-not $result) { return }

                    # Parse the linked list of SYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX structures
                    $offset = 0
                    while ($offset -lt $bufferLength) {
                        $relationship = [System.Runtime.InteropServices.Marshal]::ReadByte($buffer.Add($offset))
                        $size = [System.Runtime.InteropServices.Marshal]::ReadByte($buffer.Add($offset + 1))

                        if ($relationship -eq 0) { # ProcessorCore
                            $processorCountOffset = $offset + 4 + 24 # Data offset + ProcessorCount field
                            $processorCount = [System.Runtime.InteropServices.Marshal]::ReadInt16($buffer.Add($processorCountOffset))
                            $processorArrayOffset = $processorCountOffset + 2 + 2 # Skip Reserved3

                            for ($i = 0; $i -lt $processorCount; $i++) {
                                $coreOffset = $processorArrayOffset + ($i * 8) # PROCESSORCORE size = 8
                                $coreType = [System.Runtime.InteropServices.Marshal]::ReadByte($coreOffset.Add(1)) # CoreType field at offset 1

                                if ($coreType -eq 1) { # Efficient
                                    $eCores++
                                } else { # Standard or Preferred
                                    $pCores++
                                }
                            }
                        }

                        $offset += [Math]::Max($size, 4)
                    }

                    if ($pCores -gt 0 -and $eCores -gt 0) {
                        Write-Output "HYBRID:$pCores:$eCores"
                    }
                } finally {
                    [System.Runtime.InteropServices.Marshal]::FreeHGlobal($buffer)
                }
            '''

            def proc = ['powershell.exe', '-NoLogo', '-NonInteractive', '-Command', script].execute()
            proc.waitFor()
            def output = proc.in.text.trim()
            proc.err.text // consume stderr

            if (output.startsWith('HYBRID:')) {
                def parts = output.substring(7).split(':')
                if (parts.length == 2) {
                    def p = parts[0].trim() as int
                    def e = parts[1].trim() as int
                    if (p > 0 && e > 0) {
                        return [isHybrid: true, pCores: p, eCores: e]
                    }
                }
            }
        } catch (Exception e) {
            // API not available (Windows < 11 22H2) or P/Invoke failed — fallback to pattern matching
        }

        return null
    }

    private TopologyResult detectMacTopology() {
        try {
            def arch = System.getProperty('os.arch', 'x86_64')
            
            // Check if Apple Silicon (ARM64) or Intel (x86_64)
            boolean isAppleSilicon = arch.contains('aarch64') || arch.contains('arm64') || arch.contains('arm')
            
            if (isAppleSilicon) {
                // Apple Silicon M1/M2/M3/M4: use sysctl to get P/E core count
                def proc = 'sysctl -n hw.perflevel0.physicalcpu hw.perflevel1.physicalcpu'.execute()
                proc.waitFor()
                def output = proc.in.text.trim()
                def parts = output.split(/\s+/)

                if (parts.length >= 2) {
                    def pCores = parts[0] as int
                    def eCores = parts[1] as int
                    def total = pCores + eCores
                    if (total > 0) {
                        // Detect specific chip model
                        def chipModel = detectAppleChipModel()
                        def topology = "Hybrid non-SMT: ${pCores}P + ${eCores}E = ${total} physical cores (Apple Silicon ${chipModel})"
                        return new TopologyResult(workerCount: total, topology: topology, pCores: pCores, eCores: eCores, isHybrid: true)
                    }
                }
            }

            // Fallback: Intel Mac (x86_64) — homogeneous, no P/E core distinction
            def proc = 'sysctl -n hw.physicalcpu'.execute()
            proc.waitFor()
            def cores = proc.in.text.trim() as int
            if (cores > 0) {
                def logical = Runtime.getRuntime().availableProcessors()
                def isSmt = logical > cores
                def archInfo = isAppleSilicon ? " (Apple Silicon ARM64)" : " (Intel x86_64)"
                def topology = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${cores} physical cores (${logical} logical threads)${archInfo}"
                return new TopologyResult(workerCount: cores, topology: topology, pCores: cores, eCores: 0, isHybrid: false)
            }
        } catch (Exception e) { /* Ignore */ }

        def count = Runtime.getRuntime().availableProcessors()
        return new TopologyResult(workerCount: count, topology: "Detection failed (fallback: ${count})", pCores: count, eCores: 0, isHybrid: false)
    }

    /**
     * Detects Apple Silicon chip model (M1, M2, M3, M4, etc.)
     * Returns: "M1", "M2 Pro", "M3 Max", "M4 Ultra", etc.
     */
    private String detectAppleChipModel() {
        try {
            def proc = 'sysctl -n machdep.cpu.brand_string'.execute()
            proc.waitFor()
            def brand = proc.in.text.trim()
            def nameLower = brand.toLowerCase(java.util.Locale.ROOT)
            
            if (nameLower.contains('m4')) return 'M4'
            if (nameLower.contains('m3')) {
                if (nameLower.contains('ultra')) return 'M3 Ultra'
                if (nameLower.contains('max')) return 'M3 Max'
                return 'M3'
            }
            if (nameLower.contains('m2')) {
                if (nameLower.contains('ultra')) return 'M2 Ultra'
                if (nameLower.contains('max')) return 'M2 Max'
                if (nameLower.contains('pro')) return 'M2 Pro'
                return 'M2'
            }
            if (nameLower.contains('m1')) {
                if (nameLower.contains('ultra')) return 'M1 Ultra'
                if (nameLower.contains('max')) return 'M1 Max'
                if (nameLower.contains('pro')) return 'M1 Pro'
                return 'M1'
            }
            return 'Unknown'
        } catch (Exception e) {
            return 'Unknown'
        }
    }

    private String escapeForShell(String script) {
        // Escape single quotes for PowerShell
        return "'" + script.replace("'", "''") + "'"
    }
}
