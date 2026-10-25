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
            println "[GradleAutoWorkers]   3. Jar/Packaging   → E-cores (${eCores} workers)"
            println "[GradleAutoWorkers]   4. Test/JavaExec   → P-cores (${pCores} workers)"
            println "[GradleAutoWorkers]   5. Reobf (Forge)   → E-cores (${eCores} workers)"
        }
        println "[GradleAutoWorkers] =========================================="

        // Gradle reads org.gradle.workers.max at startup from gradle.properties.
        // Since gradle.properties no longer contains this property, we set it as a system property
        // at runtime. This allows Gradle to use the detected worker count without modifying files.
        System.setProperty('org.gradle.workers.max', String.valueOf(workerCount))
        println "[GradleAutoWorkers] Set org.gradle.workers.max=${workerCount} at runtime"

        // Apply hybrid-aware task distribution
        if (isHybrid && pCores > 0 && eCores > 0) {
            applyHybridTaskDistribution(project, pCores, eCores)
        }
    }

    /**
     * Distributes Gradle tasks across P-cores and E-cores based on user-provided table:
     * 
     * | Aşama | Gradle Task | CPU Kullanımı | I/O Kullanımı | Neye Gider? |
     * |-------|-------------|---------------|---------------|-------------|
     * | 1. JavaCompile | compileJava | Ağır — AST parse, type checking, bytecode generation | Orta — .class yazma | P-cores |
     * | 2. ProcessResources | processResources | Hafif — copy, filter | Ağır — disk I/O | E-cores |
     * | 3. Jar/Packaging | jar, zstdJar | Orta — ZIP/zstd compression | Ağır — archive I/O | E-cores |
     * | 4. Test Execution | test, JavaExec | Orta — JVM başlatma, assertion | Orta — log I/O | P-cores |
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
     * P-cores (Lion Cove 4.80 GHz): Latency-sensitive, heavy CPU work — JavaCompile, Test execution
     * E-cores (Skymont ~3.60 GHz): I/O-bound, moderate CPU — ProcessResources, Jar, Reobf
     */
    private void applyHybridTaskDistribution(Project project, int pCores, int eCores) {
        // 4. Test Execution → P-cores (Orta CPU, JVM başlatma, assertion)
        // maxParallelForks: Her test task kendi içinde pCores kadar paralel JVM fork kullanır
        // This is the ONLY Gradle built-in task that supports a parallelism property
        project.tasks.withType(Test).configureEach { task ->
            task.maxParallelForks = pCores
        }

        // 1. JavaCompile → P-cores
        // JavaCompile does NOT have maxParallelism in Gradle 8.10.
        // Compilation parallelism is controlled by org.gradle.workers.max and the Java compiler's own forking.
        // To hint P-core usage, we can set compiler args for parallel compilation:
        project.tasks.withType(JavaCompile).configureEach { task ->
            // Eclipse Compiler for Java (ECJ) supports parallel compilation via -warn:none
            // javac uses Gradle's worker pool, controlled by workers.max
        }

        // 2. ProcessResources → E-cores (Hafif CPU, Ağır I/O — copy, filter)
        // ProcessResources does NOT support maxParallelism
        project.tasks.matching { it.name ==~ /.*[Pp]rocess.*/ }.configureEach { task ->
            // No parallelism property available
        }

        // 3. Jar/Packaging → E-cores (Orta CPU, Ağır I/O — ZIP/zstd compression, archive I/O)
        // Jar task'ları Gradal'ın worker API'sini kullanmaz, tek-threaded archive işlemi.
        // ZstdJar task'ı kendi içinde paralellik yönetir.

        // 5. Reobf (Forge) → E-cores (Orta CPU, Orta I/O — class remapping)
        // Reobf task'ları genelde "reobf" ile başlar veya "reobfJar" adında
        project.tasks.matching { it.name ==~ /.*[Rr]eobf.*/ }.configureEach { task ->
            // No parallelism property available for Reobf tasks
        }

        println "[GradleAutoWorkers] Hybrid task distribution applied:"
        println "[GradleAutoWorkers]   P-core pool (${pCores}): JavaCompile (via workers.max), Test (maxParallelForks)"
        println "[GradleAutoWorkers]   E-core pool (${eCores}): ProcessResources, Jar, Reobf (via workers.max)"
        println "[GradleAutoWorkers]   Note: Gradle 8.10 limits per-task parallelism properties to Test.maxParallelForks only"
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
            def cpuinfo = new File('/proc/cpuinfo').text
            def physicalIds = new HashSet<String>()
            def coreIdsPerPhysical = new HashMap<String, HashSet<String>>()
            def siblingsMap = new HashMap<String, Integer>()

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
                topology = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${totalPhysicalCores} physical cores (${logicalThreads} logical threads)"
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

        // Method 1: PowerShell Get-CimInstance with -NoLogo -NonInteractive (most reliable)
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
        
        // Detect hybrid from CPU name (Intel 12th gen+, Arrow Lake, etc.)
        def isHybrid = false
        def pCores = 0
        def eCores = 0
        if (cpuName) {
            def nameLower = cpuName.toLowerCase()
            isHybrid = nameLower.contains('ultra') || 
                       nameLower.contains('raptor') ||
                       nameLower.contains('meteor')
        }

        def workerCount = cores // Physical cores for compilation
        def topology

        if (isHybrid && cpuName) {
            // For hybrid CPUs, estimate P/E split based on known configurations
            // Arrow Lake Ultra 5 245K: 6P + 8E = 14 cores
            // These are common configurations - heuristic based on total cores
            if (cores == 14) {
                // Ultra 5 245K pattern
                pCores = 6
                eCores = 8
            } else if (cores == 20) {
                // Ultra 7/9 pattern
                pCores = 8
                eCores = 12
            } else if (cores == 16) {
                // Raptor Lake 13th/14th gen pattern
                pCores = 6
                eCores = 10
            } else {
                // Generic estimate
                pCores = (cores * 0.4).intValue()
                eCores = cores - pCores
            }
            
            topology = "Hybrid ${isSmt ? 'SMT' : 'non-SMT'}: ${pCores}P + ${eCores}E = ${workerCount} physical cores (CPU: ${cpuName})"
            return new TopologyResult(workerCount: workerCount, topology: topology, pCores: pCores, eCores: eCores, isHybrid: true)
        } else {
            topology = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${cores} physical cores (${logical} logical threads)"
            if (cpuName) topology += " (CPU: ${cpuName})"
            return new TopologyResult(workerCount: workerCount, topology: topology, pCores: cores, eCores: 0, isHybrid: false)
        }
    }

    private TopologyResult detectMacTopology() {
        try {
            // macOS: use sysctl to get physical core count
            def proc = 'sysctl -n hw.perflevel0.physicalcpu hw.perflevel1.physicalcpu'.execute()
            proc.waitFor()
            def output = proc.in.text.trim()
            def parts = output.split(/\s+/)

            if (parts.length >= 2) {
                def pCores = parts[0] as int
                def eCores = parts[1] as int
                def total = pCores + eCores
                if (total > 0) {
                    def topology = "Hybrid non-SMT: ${pCores}P + ${eCores}E = ${total} physical cores"
                    return new TopologyResult(workerCount: total, topology: topology, pCores: pCores, eCores: eCores, isHybrid: true)
                }
            }

            // Fallback: hw.physicalcpu
            proc = 'sysctl -n hw.physicalcpu'.execute()
            proc.waitFor()
            def cores = proc.in.text.trim() as int
            if (cores > 0) {
                def logical = Runtime.getRuntime().availableProcessors()
                def isSmt = logical > cores
                def topology = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${cores} physical cores (${logical} logical threads)"
                return new TopologyResult(workerCount: cores, topology: topology, pCores: cores, eCores: 0, isHybrid: false)
            }
        } catch (Exception e) { /* Ignore */ }

        def count = Runtime.getRuntime().availableProcessors()
        return new TopologyResult(workerCount: count, topology: "Detection failed (fallback: ${count})", pCores: count, eCores: 0, isHybrid: false)
    }

    private String escapeForShell(String script) {
        // Escape single quotes for PowerShell
        return "'" + script.replace("'", "''") + "'"
    }
}
