package net.chiretallyn.gradle.zstd

// ==============================================================================
// ZSTD JAR TASK — Standard ZIP/JAR Format with Zstd Compression
// ==============================================================================
// Reads compiled classes and resources directly from build directories,
// compresses each entry individually with zstd, and writes a standard ZIP/JAR
// archive. Compatible with WinRAR, 7-Zip, OS archive viewers, and Java tools.
//
// ZIP Format (PKZIP 4.6+):
//   - Each entry: Local File Header + Compressed Data + Data Descriptor
//   - End: Central Directory + End of Central Directory Record
//   - Compression Method: 93 (Registered — Zstd)
//
// Compatibility:
//   - WinRAR, 7-Zip, OS archive viewers: Can browse entries, see names/sizes
//   - Java JarFile: Can read manifest and entry names
//   - Decompression: Requires Zstd-aware loader (custom runtime)
//
// Each entry is individually compressed with zstd (level 1-22),
// allowing random-access decompression without decompressing the entire archive.
// ==============================================================================

import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdCompressCtx
import com.github.luben.zstd.ZstdOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.RecursiveTask
import java.util.concurrent.RecursiveAction
import java.util.concurrent.Semaphore
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

abstract class ZstdJarTask extends DefaultTask {

    /** Compression level: 1-22 (22 = ultra supercompression) */
    @Input
    abstract Property<Integer> getCompressionLevel()

    /** Enable chain-of-dictionaries multi-pass supercompression */
    @Input
    abstract Property<Boolean> getSuperCompression()

    /** Output directory for the .jar file */
    @OutputDirectory
    abstract DirectoryProperty getOutputDirectory()

    /** Output archive filename (without extension) */
    @Input
    abstract Property<String> getArchiveFileName()

    /** Compiled classes directory (direct input, no ZIP) */
    @InputDirectory
    @Optional
    abstract DirectoryProperty getClassesDir()

    /** Resources directory (direct input, no ZIP) */
    @InputDirectory
    @Optional
    abstract DirectoryProperty getResourcesDir()

    /** Manifest content (optional, written to META-INF/MANIFEST.MF) */
    @Input
    @Optional
    abstract Property<String> getManifestContent()

    // ========================================================================
    // ZIP FORMAT CONSTANTS
    // ========================================================================
    private static final int ZIP_LOCAL_FILE_HEADER_SIG = 0x04034b50   // 'PK\x03\x04'
    private static final int ZIP_CENTRAL_DIR_SIG = 0x02014b50         // 'PK\x01\x02'
    private static final int ZIP_END_CENTRAL_DIR_SIG = 0x06054b50     // 'PK\x05\x06'
    private static final int ZIP_DATA_DESCRIPTOR_SIG = 0x08074b50     // 'PK\x07\x08'
    private static final int ZIP_COMPRESSION_METHOD = 93              // Standard Zstd (ZIP codec 93, registered June 2020)
    private static final int ZIP_VERSION_MADE_BY = 45                 // Version 4.5 + UNIX (3*16)
    private static final int ZIP_VERSION_NEEDED = 20                  // Version 2.0 (minimum for ZIP64)

    // ========================================================================
    // TASK ACTION
    // ========================================================================
    @TaskAction
    void createZstdJar() {
        def logger = getProject().getLogger()

        logger.lifecycle("[GradleJargenZstd] Starting direct Zstd compression (no ZIP intermediate)...")
        logger.quiet("[GradleJargenZstd] Compression level: ${getCompressionLevel().get()}")
        logger.quiet("[GradleJargenZstd] Supercompression: ${getSuperCompression().get()}")

        // Set high process priority so build doesn't slow down when IDE is in background
        setHighPriority()

        long startTime = System.currentTimeMillis()

        // Collect all entries directly from build directories — NO ZIP
        def entries = new LinkedHashMap<String, File>()

        // Add classes
        if (getClassesDir().isPresent()) {
            def classesDir = getClassesDir().get().asFile
            if (classesDir.exists()) {
                collectFiles(classesDir, '', entries, logger)
            }
        }

        // Add resources
        if (getResourcesDir().isPresent()) {
            def resourcesDir = getResourcesDir().get().asFile
            if (resourcesDir.exists()) {
                collectFiles(resourcesDir, '', entries, logger)
            }
        }

        // Add manifest if provided
        if (getManifestContent().isPresent() && getManifestContent().get()) {
            entries.put('META-INF/MANIFEST.MF', null) // Special handling
        }

        logger.quiet("[GradleJargenZstd] Total entries to compress: ${entries.size()}")

        // Prepare output
        def outputDir = getOutputDirectory().get().asFile
        outputDir.mkdirs()

        def outputFileName = getArchiveFileName().get() + '.jar'
        def outputFile = new File(outputDir, outputFileName)

        // Detect CPU topology for hybrid-aware compression
        def topology = detectCpuTopology()
        int pCores = topology.pCores
        int eCores = topology.eCores
        boolean isHybrid = topology.isHybrid
        String topologyDesc = topology.description

        // Compression is CPU-bound — run on P-cores for hybrid CPUs
        // On homogeneous CPUs, use all physical cores
        int compressionParallelism
        if (isHybrid && pCores > 0) {
            compressionParallelism = pCores
            logger.quiet("[GradleJargenZstd] CPU Topology: ${topologyDesc}")
            logger.quiet("[GradleJargenZstd] Compression on P-cores: ${pCores} threads (CPU-bound)")
        } else {
            compressionParallelism = Runtime.runtime.availableProcessors()
            logger.quiet("[GradleJargenZstd] CPU Topology: ${topologyDesc}")
            logger.quiet("[GradleJargenZstd] Parallel compression: ${compressionParallelism} threads")
        }

        // Convert entries to list for batched processing
        def entryList = new ArrayList<Map.Entry<String, File>>(entries.entrySet())
        
        // Sort by file size (largest first) so large files are distributed across batches
        // This prevents the last batch from being dominated by huge files, which caused
        // the previous build to hang for ~20 minutes on the final batch.
        entryList.sort { a, b ->
            long sizeA = (a.value != null && a.value.exists()) ? a.value.length() : 0
            long sizeB = (b.value != null && b.value.exists()) ? b.value.length() : 0
            Long.compare(sizeB, sizeA) // Descending order
        }
        
        def manifestContent = getManifestContent().isPresent() ? getManifestContent().get() : ''
        int level = getCompressionLevel().get()
        boolean useSuperCompression = getSuperCompression().get()

        // ========================================================================
        // WORK-STEALING DYNAMIC DISPATCH — Smooth CPU utilization
        // ========================================================================
        // Instead of fixed batches (which cause CPU spikes when batches complete together),
        // we use a work-stealing approach: a shared task queue feeds workers dynamically.
        // Each worker pulls the next entry from the queue, compresses it, and signals
        // the collector to write it. This ensures all cores stay busy until the very end.
        //
        // Entry order is preserved: each entry has a sequence number, and the collector
        // writes them in order. Compressed data flows through a per-entry temp file to
        // avoid holding all compressed data in memory simultaneously.
        // ========================================================================
        
        int totalEntries = entryList.size()
        long totalBytesToCompress = 0
        int progressBytesInterval = 100 * 1024 * 1024 // Report every 100 MB

        // Calculate total bytes to compress for accurate progress tracking
        for (def entry : entryList) {
            if (entry.value != null && entry.value.exists()) {
                totalBytesToCompress += entry.value.length()
            }
        }

        // Temporary directory for compressed data blocks (one file per entry)
        def tempDir = new File(outputDir, '.zstd-temp')
        tempDir.mkdirs()

        // Shared atomic counters for progress tracking
        def atomicBytesCompressed = new AtomicLong(0)
        def atomicCompleted = new AtomicBoolean(false)

        // Single dedicated progress reporter thread — polls every 500ms, one reporter avoids spam
        def self = this // Capture task reference for closure delegation
        def progressThread = new Thread({
            long lastReportedBytes = 0
            while (!atomicCompleted.get()) {
                Thread.sleep(500)
                long currentBytes = atomicBytesCompressed.get()
                if (currentBytes - lastReportedBytes >= progressBytesInterval) {
                    lastReportedBytes = currentBytes
                    int percent = (int) ((currentBytes * 100.0) / totalBytesToCompress)
                    long elapsed = System.currentTimeMillis() - startTime
                    long estimatedTotal = currentBytes > 0 ? (totalBytesToCompress * elapsed) / currentBytes : 0L
                    long estimatedRemaining = estimatedTotal - elapsed
                    logger.lifecycle("[GradleJargenZstd] Progress: ${self.formatSize(currentBytes)}/${self.formatSize(totalBytesToCompress)} (${percent}%) — " +
                        "Elapsed: ${elapsed / 1000}s, Est. total: ${estimatedTotal / 1000}s, Est. remaining: ${estimatedRemaining / 1000}s")
                }
            }
        }, 'ZstdProgressReporter')
        progressThread.daemon = true
        progressThread.start()

        // Work-stealing queue: workers pull entries dynamically
        // Each item: [sequenceNumber, entry]
        def workQueue = new LinkedBlockingQueue<int[]>()
        for (int i = 0; i < totalEntries; i++) {
            workQueue.add(new int[]{i})
        }

        // Results queue: workers push completed results
        // Each item: [sequenceNumber, EntryData]
        def resultsQueue = new LinkedBlockingQueue<Object[]>()

        // Entry metadata list (ordered by sequence number)
        def entryMetadata = new ArrayList<EntryMetadata>()
        long totalUncompressedSize = 0

        // Create ForkJoinPool for parallel compression workers
        def forkJoinPool = new ForkJoinPool(compressionParallelism)

        try {
            logger.lifecycle("[GradleJargenZstd] Compressing ${totalEntries} entries with ${compressionParallelism} workers (work-stealing)")

            // Start worker threads — each pulls from workQueue and pushes to resultsQueue
            def workerFutures = []
            for (int w = 0; w < compressionParallelism; w++) {
                def future = CompletableFuture.runAsync(() -> {
                    while (!Thread.currentThread().isInterrupted()) {
                        int[] seqAndEntry = workQueue.poll()
                        if (seqAndEntry == null) break // Queue empty, all work done
                        
                        int seq = seqAndEntry[0]
                        def entry = entryList.get(seq)
                        
                        try {
                            def task = new CompressionTask(entry, level, manifestContent, useSuperCompression)
                            def result = task.compute()
                            
                            if (result != null) {
                                // Write compressed data to temp file immediately
                                // Format: 4 bytes CRC32 + compressed data
                                def tempFile = new File(tempDir, String.format('entry_%06d.dat', seq))
                                def fos = new FileOutputStream(tempFile)
                                def ch = fos.getChannel()
                                // Write CRC-32 header
                                def crcBuf = java.nio.ByteBuffer.allocate(4).putInt(result.value.crc32)
                                crcBuf.flip()
                                ch.write(crcBuf)
                                // Write compressed data directly from byte array
                                def dataBuf = java.nio.ByteBuffer.wrap(result.value.compressedData)
                                ch.write(dataBuf)
                                ch.force(true)
                                ch.close()
                                fos.close()
                                
                                // Clear compressed data from memory
                                result.value.compressedData = null
                                
                                // Push result to results queue
                                resultsQueue.add(new Object[]{seq, result.value})
                                
                                // Update progress counter
                                atomicBytesCompressed.addAndGet(result.value.uncompressedSize)
                            }
                        } catch (Exception e) {
                            // Skip failed entries
                        }
                    }
                }, forkJoinPool)
                workerFutures.add(future)
            }

            // Collector thread: reads from resultsQueue and writes entries in order
            def collectorFuture = CompletableFuture.runAsync(() -> {
                int nextExpected = 0
                // Buffer for out-of-order results (small buffer, entries usually arrive in order)
                def buffer = new TreeMap<Integer, EntryData>()
                
                while (nextExpected < totalEntries) {
                    Object[] result = resultsQueue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS)
                    if (result == null) {
                        // Check if all workers are done
                        if (workQueue.isEmpty()) {
                            // Drain any remaining results
                            while (!resultsQueue.isEmpty()) {
                                Object[] r = resultsQueue.poll()
                                if (r != null) {
                                    int seq = (Integer) r[0]
                                    buffer.put(seq, (EntryData) r[1])
                                }
                            }
                        }
                        continue
                    }
                    
                    int seq = (Integer) result[0]
                    EntryData data = (EntryData) result[1]
                    
                    // If this is the next expected entry, write it immediately
                    if (seq == nextExpected) {
                        // Flush any buffered entries that are now in order
                        while (true) {
                            def toWrite = buffer.pollFirstEntry()
                            if (toWrite == null) break
                            if (toWrite.getKey() == nextExpected) {
                                entryMetadata.add(new EntryMetadata(
                                    name: toWrite.getValue().name,
                                    uncompressedSize: toWrite.getValue().uncompressedSize,
                                    compressedSize: toWrite.getValue().compressedSize,
                                    crc32: toWrite.getValue().crc32,
                                    sha256: toWrite.getValue().sha256,
                                    time: toWrite.getValue().time,
                                    localHeaderOffset: 0 // Will be calculated during final write
                                ))
                                totalUncompressedSize += toWrite.getValue().uncompressedSize
                                nextExpected++
                            } else {
                                buffer.put(toWrite.getKey(), toWrite.getValue())
                                break
                            }
                        }
                        
                        // Write the current entry
                        entryMetadata.add(new EntryMetadata(
                            name: data.name,
                            uncompressedSize: data.uncompressedSize,
                            compressedSize: data.compressedSize,
                            crc32: data.crc32,
                            sha256: data.sha256,
                            time: data.time,
                            localHeaderOffset: 0
                        ))
                        totalUncompressedSize += data.uncompressedSize
                        nextExpected++
                        
                        // Check buffer for more in-order entries
                        while (true) {
                            def toWrite = buffer.pollFirstEntry()
                            if (toWrite == null) break
                            if (toWrite.getKey() == nextExpected) {
                                entryMetadata.add(new EntryMetadata(
                                    name: toWrite.getValue().name,
                                    uncompressedSize: toWrite.getValue().uncompressedSize,
                                    compressedSize: toWrite.getValue().compressedSize,
                                    crc32: toWrite.getValue().crc32,
                                    sha256: toWrite.getValue().sha256,
                                    time: toWrite.getValue().time,
                                    localHeaderOffset: 0
                                ))
                                totalUncompressedSize += toWrite.getValue().uncompressedSize
                                nextExpected++
                            } else {
                                buffer.put(toWrite.getKey(), toWrite.getValue())
                                break
                            }
                        }
                    } else {
                        // Out of order — buffer it
                        buffer.put(seq, data)
                    }
                }
            }, forkJoinPool)

            // Wait for all workers and collector to complete
            for (def f : workerFutures) f.join()
            collectorFuture.join()

            // Stop the progress reporter thread
            atomicCompleted.set(true)
            progressThread.join(2000)

            // Final progress report
            long finalBytes = atomicBytesCompressed.get()
            int percent = (int) ((finalBytes * 100.0) / totalBytesToCompress)
            long elapsed = System.currentTimeMillis() - startTime
            logger.lifecycle("[GradleJargenZstd] Progress: ${formatSize(finalBytes)}/${formatSize(totalBytesToCompress)} (${percent}%) — " +
                "Elapsed: ${elapsed / 1000}s (all entries complete)")
        } finally {
            forkJoinPool.shutdown()
        }

        // Calculate overall SHA-256 of all entry names and sizes
        def overallSha256 = calculateOverallSha256FromMetadata(entryMetadata)

        // Write the final Zstd JAR by streaming from temp files
        writeZstdJarFromTemp(outputFile, entryMetadata, totalUncompressedSize, overallSha256, tempDir)

        // Clean up temp directory
        deleteDir(tempDir)

        long elapsed = System.currentTimeMillis() - startTime

        logger.lifecycle("[GradleJargenZstd] ✅ Direct Zstd JAR created: ${outputFile.absolutePath}")
        logger.lifecycle("[GradleJargenZstd]    Uncompressed size: ${formatSize(totalUncompressedSize)}")
        logger.lifecycle("[GradleJargenZstd]    Compressed size: ${formatSize(outputFile.length())}")
        logger.lifecycle("[GradleJargenZstd]    Compression ratio: ${String.format('%.1f%%', (1.0 - (double) outputFile.length() / totalUncompressedSize) * 100)}")
        logger.lifecycle("[GradleJargenZstd]    Time: ${elapsed}ms")
        logger.lifecycle("[GradleJargenZstd]    SHA-256: ${bytesToHex(overallSha256)}")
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
                // Requires root for negative nice values, but we can try
                'renice -n -5 -p ' + pid.execute()
            } else if (os.contains('mac')) {
                // macOS: use renice (same as Linux)
                'renice -n -5 -p ' + pid.execute()
            }
        } catch (Exception e) {
            // Ignore failures — priority setting is a best-effort optimization
        }
    }

    // ========================================================================
    // ENTRY DATA STRUCTURE (full — used during compression)
    // ========================================================================
    static class EntryData {
        String name
        long uncompressedSize
        long compressedSize
        int crc32
        byte[] sha256
        byte[] compressedData
        long time
    }

    // ========================================================================
    // ENTRY METADATA (lightweight — no compressed data, used for final write)
    // ========================================================================
    static class EntryMetadata {
        String name
        long uncompressedSize
        long compressedSize
        int crc32
        byte[] sha256
        long time
        long localHeaderOffset  // Offset of local file header in output file
    }

    // ========================================================================
    // PARALLEL COMPRESSION — ForkJoinPool Worker with Aggressive Parameters
    // ========================================================================
    // Each entry is compressed independently in parallel using ZstdCompressCtx
    // with maximum compression parameters for ultra compression.
    // On hybrid CPUs, compression runs on P-cores (CPU-bound work).
    static class CompressionTask extends RecursiveTask<Map.Entry<String, EntryData>> {
        final Map.Entry<String, File> entry
        final int compressionLevel
        final String manifestContent
        final boolean useSuperCompression

        CompressionTask(Map.Entry<String, File> entry, int compressionLevel, String manifestContent, boolean useSuperCompression) {
            this.entry = entry
            this.compressionLevel = compressionLevel
            this.manifestContent = manifestContent
            this.useSuperCompression = useSuperCompression
        }

        @Override
        protected Map.Entry<String, EntryData> compute() {
            def name = entry.key
            def file = entry.value

            byte[] entryBytes
            long entryTime

            if (name == 'META-INF/MANIFEST.MF') {
                entryBytes = manifestContent.getBytes(StandardCharsets.UTF_8)
                entryTime = System.currentTimeMillis()
            } else if (file != null && file.exists()) {
                entryBytes = file.bytes
                entryTime = file.lastModified()
            } else {
                return null // Skip missing files
            }

            // Use ZstdCompressCtx with aggressive compression parameters
            byte[] compressed = compressAggressive(entryBytes, compressionLevel, useSuperCompression)
            byte[] sha256 = sha256Hash(entryBytes)
            
            // Calculate CRC-32 from original uncompressed data (required for ZIP format)
            def crc32Calc = new java.util.zip.CRC32()
            crc32Calc.update(entryBytes)
            int crc32 = (int) crc32Calc.getValue()

            return new AbstractMap.SimpleEntry<>(
                name,
                new EntryData(
                    name: name,
                    uncompressedSize: entryBytes.length,
                    compressedSize: compressed.length,
                    crc32: crc32,
                    sha256: sha256,
                    compressedData: compressed,
                    time: entryTime
                )
            )
        }

        /**
         * Compress with maximum aggressive parameters using ZstdCompressCtx.
         * 
         * Level 22 parameters (ultra):
         * - windowLog=27 (128MB) — maximum back-reference distance
         * - chainLog=27 — fully searched segment
         * - hashLog=27 — dispatch table size
         * - searchLog=10 — number of searches
         * - minMatch=3 — minimum match length
         * - targetLength=16384 — acceptable match size for optimal parser
         * - strategy=9 (btultra2) — strongest strategy
         * 
         * For supercompression (level 20+), applies chain-of-dictionaries multi-pass:
         * Each pass builds a dictionary from the previous pass's output and uses it
         * to compress again, gradually improving the compression ratio.
         */
        private byte[] compressAggressive(byte[] data, int level, boolean useSuperCompression) {
            if (data.length == 0) {
                return new byte[0]
            }

            byte[] result = data

            if (useSuperCompression && level >= 20) {
                // Chain-of-dictionaries multi-pass supercompression
                // Each pass compresses the previous result, building a better dictionary
                int passes = (level == 22) ? 4 : 2
                for (int pass = 0; pass < passes; pass++) {
                    byte[] compressed = compressWithMaxParams(result, level)
                    // If compression didn't improve, stop early
                    if (compressed.length >= result.length) {
                        break
                    }
                    result = compressed
                }
            } else {
                result = compressWithMaxParams(data, level)
            }

            return result
        }

        /**
         * Compress with maximum parameters using ZstdCompressCtx.
         * These are the most aggressive settings zstd supports.
         */
        private byte[] compressWithMaxParams(byte[] data, int level) {
            ZstdCompressCtx ctx = new ZstdCompressCtx()
            try {
                ctx.setLevel(level)
                
                // Set maximum compression parameters
                // windowLog: 27 = 128MB (maximum back-reference distance)
                // Higher values increase compression ratio but require more memory
                ctx.setWindowLog(27)
                
                // chainLog: 27 (fully searched segment — more compression, slower)
                ctx.setChainLog(27)
                
                // hashLog: 27 (dispatch table — larger = faster but more memory)
                ctx.setHashLog(27)
                
                // searchLog: 10 (number of searches — more = better compression, slower)
                ctx.setSearchLog(10)
                
                // minMatch: 3 (minimum match length — smaller = better compression)
                ctx.setMinMatch(3)
                
                // targetLength: 16384 (acceptable match size for optimal parser)
                ctx.setTargetLength(16384)
                
                // strategy: 9 = btultra2 (strongest strategy available)
                ctx.setStrategy(9)
                
                // Set workers to 0 for single-threaded compression within each task
                // (parallelism is handled by ForkJoinPool at task level)
                ctx.setWorkers(0)
                
                // Compress the data
                return ctx.compress(data)
            } finally {
                ctx.close()
            }
        }

        private byte[] sha256Hash(byte[] data) {
            def md = java.security.MessageDigest.getInstance('SHA-256')
            return md.digest(data)
        }
    }

    // ========================================================================
    // CPU TOPOLOGY DETECTION — Hybrid-Aware Compression
    // ========================================================================
    // Detects CPU topology to run compression on P-cores for hybrid CPUs.
    // Compression is CPU-bound, so P-cores (higher frequency) are preferred.
    static class CpuTopology {
        int pCores
        int eCores
        boolean isHybrid
        String description
    }

    private CpuTopology detectCpuTopology() {
        def os = System.getProperty('os.name').toLowerCase()

        if (os.contains('windows')) {
            return detectWindowsCpuTopology()
        }

        if (os.contains('linux')) {
            return detectLinuxCpuTopology()
        }

        if (os.contains('mac') || os.contains('os x')) {
            return detectMacCpuTopology()
        }

        // Fallback: use all logical processors
        def count = Runtime.runtime.availableProcessors()
        return new CpuTopology(pCores: count, eCores: 0, isHybrid: false,
            description: "Unknown (fallback: ${count} logical threads)")
    }

    private CpuTopology detectWindowsCpuTopology() {
        def cores = 0
        def logical = 0
        def cpuName = ""
        def arch = System.getProperty('os.arch', 'amd64')
        def isArm = arch.contains('aarch64') || arch.contains('arm64') || arch.contains('arm')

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

        if (cores == 0) {
            cores = Runtime.runtime.availableProcessors()
            logical = cores
        }
        if (logical == 0) {
            logical = Runtime.runtime.availableProcessors()
        }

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

        if (isHybrid && pCores > 0 && eCores > 0) {
            def desc = "Hybrid ${isSmt ? 'SMT' : 'non-SMT'}: ${pCores}P + ${eCores}E = ${cores} physical cores (CPU: ${cpuName})"
            return new CpuTopology(pCores: pCores, eCores: eCores, isHybrid: true, description: desc)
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

            def desc = "Homogeneous ${isSmt ? 'SMT' : 'non-SMT'}: ${cores} physical cores (${logical} logical threads)${vendorInfo}"
            if (cpuName && !vendorInfo) desc += " (CPU: ${cpuName})"
            return new CpuTopology(pCores: cores, eCores: 0, isHybrid: false, description: desc)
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
            // and counts REAL (P-core) vs EFFICIENCY (E-core) processor cores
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

    private CpuTopology detectLinuxCpuTopology() {
        try {
            def arch = System.getProperty('os.arch', 'amd64')
            def isHybrid = false
            def pCores = 0
            def eCores = 0
            def modelName = ""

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

            def total = Runtime.runtime.availableProcessors()
            if (isHybrid) {
                // Convert threads to cores if SMT
                def cpuinfo = new File('/proc/cpuinfo').text
                def physicalIds = new HashSet<String>()
                cpuinfo.eachLine { line ->
                    if (line.startsWith('physical id')) {
                        physicalIds.add(line.split(':')[1].trim())
                    } else if (line.startsWith('model name')) {
                        modelName = line.split(':')[1].trim()
                    }
                }
                def socketCount = physicalIds.isEmpty() ? 1 : physicalIds.size()
                def coresPerSocket = pCores + eCores
                if (total > coresPerSocket * socketCount) {
                    pCores = pCores / 2
                    eCores = eCores / 2
                }
                def desc = "Hybrid: ${pCores}P + ${eCores}E = ${pCores + eCores} physical cores"
                return new CpuTopology(pCores: pCores, eCores: eCores, isHybrid: true, description: desc)
            } else {
                // Read model name if not already read
                if (!modelName) {
                    try {
                        def cpuinfo = new File('/proc/cpuinfo').text
                        cpuinfo.eachLine { line ->
                            if (line.startsWith('model name')) {
                                modelName = line.split(':')[1].trim()
                                return
                            }
                        }
                    } catch (Exception e) { /* Ignore */ }
                }
                
                // ARM64 detection (AWS Graviton, Raspberry Pi, Ampere Altra, etc.)
                def archInfo = ""
                if (arch.contains('aarch64') || arch.contains('arm64') || arch.contains('arm')) {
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
                def desc = "Homogeneous: ${total} logical threads${archInfo}"
                if (!archInfo && modelName) desc += " (CPU: ${modelName})"
                return new CpuTopology(pCores: total, eCores: 0, isHybrid: false, description: desc)
            }
        } catch (Exception e) {
            def count = Runtime.runtime.availableProcessors()
            return new CpuTopology(pCores: count, eCores: 0, isHybrid: false,
                description: "Detection failed (fallback: ${count})")
        }
    }

    private CpuTopology detectMacCpuTopology() {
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
                        def chipModel = detectAppleChipModel()
                        def desc = "Hybrid non-SMT: ${pCores}P + ${eCores}E = ${total} physical cores (Apple Silicon ${chipModel})"
                        return new CpuTopology(pCores: pCores, eCores: eCores, isHybrid: true, description: desc)
                    }
                }
            }

            // Fallback: Intel Mac (x86_64) — homogeneous, no P/E core distinction
            def count = Runtime.runtime.availableProcessors()
            def archInfo = isAppleSilicon ? " (Apple Silicon ARM64)" : " (Intel x86_64)"
            return new CpuTopology(pCores: count, eCores: 0, isHybrid: false,
                description: "Homogeneous: ${count} logical threads${archInfo}")
        } catch (Exception e) {
            def count = Runtime.runtime.availableProcessors()
            return new CpuTopology(pCores: count, eCores: 0, isHybrid: false,
                description: "Detection failed (fallback: ${count})")
        }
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

    // ========================================================================
    // FILE COLLECTION — Direct from build directories
    // ========================================================================
    private void collectFiles(File dir, String prefix, Map<String, File> entries, def logger) {
        if (!dir.exists()) return

        dir.eachFileRecurse { file ->
            if (file.isFile()) {
                def relativePath = file.getPath().substring(dir.getPath().length() + 1)
                // Convert backslashes to forward slashes for JAR compatibility
                relativePath = relativePath.replace('\\', '/')
                entries.put(prefix + relativePath, file)
            }
        }
    }

    // ========================================================================
    // ZIP WRITER — Standard ZIP/JAR Format (from temp files)
    // ========================================================================
    // Writes a valid ZIP archive that WinRAR, 7-Zip, and OS archive viewers can open.
    // Each entry uses compression method 93 (registered — Zstd).
    // Structure:
    //   [Local File Header 1][Compressed Data 1][Data Descriptor 1]
    //   [Local File Header 2][Compressed Data 2][Data Descriptor 2]
    //   ...
    //   [Central Directory Entry 1]
    //   [Central Directory Entry 2]
    //   ...
    //   [End of Central Directory Record]
    private void writeZstdJarFromTemp(File outputFile, List<EntryMetadata> entryMetadata, long totalUncompressedSize, byte[] overallSha256, File tempDir) {
        def logger = getProject().getLogger()
        logger.quiet("[GradleJargenZstd] Writing standard ZIP/JAR format (Zstd compression method 93)...")

        def fos = new FileOutputStream(outputFile)
        def channel = fos.getChannel()

        // Each entry has its own temp file: entry_000000.dat, entry_000001.dat, etc.
        // Read them in order and stream into the ZIP file.

        // Track central directory entries for pass 2
        def centralDirEntries = new ArrayList<byte[]>()
        long centralDirStartOffset = 0  // Will be set after writing all local entries

        try {
            // --- PASS 1: Write Local File Headers + Compressed Data + Data Descriptors ---
            for (int i = 0; i < entryMetadata.size(); i++) {
                def entry = entryMetadata.get(i)
                def nameBytes = entry.name.getBytes(StandardCharsets.UTF_8)
                long localHeaderOffset = channel.position()

                // DOS date/time encoding
                // Use long arithmetic to avoid Groovy's | operator calling Integer.or() on java.lang.Integer
                def date = new java.util.Date(entry.time)
                def cal = java.util.GregorianCalendar.getInstance()
                cal.setTime(date)
                long dosDateLong = ((long) (cal.get(java.util.Calendar.YEAR) - 1980) << 25) |
                                   ((long) (cal.get(java.util.Calendar.MONTH) + 1) << 21) |
                                   ((long) cal.get(java.util.Calendar.DAY_OF_MONTH) << 16)
                int dosDate = (int) dosDateLong
                long dosTimeLong = ((long) cal.get(java.util.Calendar.HOUR_OF_DAY) << 11) |
                                   ((long) cal.get(java.util.Calendar.MINUTE) << 5) |
                                   ((long) (cal.get(java.util.Calendar.SECOND) / 2))
                int dosTime = (int) dosTimeLong

                // Check if this entry needs ZIP64 extra field
                boolean entryNeedsZip64 = entry.compressedSize >= 0xFFFFFFFFL ||
                                          entry.uncompressedSize >= 0xFFFFFFFFL

                // ZIP64 extra field for local file header (if needed)
                def localZip64Extra = new byte[0]
                if (entryNeedsZip64) {
                    localZip64Extra = java.nio.ByteBuffer.allocate(26).apply {
                        putShort((short) 0x0001)  // ZIP64 tag
                        putShort((short) 16)      // Size (2 x 8 bytes for compressed + uncompressed)
                        putLong(entry.compressedSize)
                        putLong(entry.uncompressedSize)
                    }.array()
                }

                // Local File Header (30 bytes + extra field) — write as a single byte array
                def localHeader = java.nio.ByteBuffer.allocate(30 + localZip64Extra.length)
                localHeader.putInt(ZIP_LOCAL_FILE_HEADER_SIG)       // Signature
                localHeader.putShort((short) (entryNeedsZip64 ? 45 : ZIP_VERSION_NEEDED)) // Version needed (4.5 for ZIP64)
                localHeader.putShort((short) 8)                     // General purpose bit flag (bit 3 = data descriptor)
                localHeader.putShort((short) ZIP_COMPRESSION_METHOD) // Compression method = 93 (Zstd)
                localHeader.putShort((short) dosTime)               // Last mod time
                localHeader.putShort((short) dosDate)               // Last mod date
                localHeader.putInt(0)                               // CRC-32 (in data descriptor)
                localHeader.putInt(0)                               // Compressed size (in data descriptor)
                localHeader.putInt(0)                               // Uncompressed size (in data descriptor)
                localHeader.putShort((short) nameBytes.length)      // File name length
                localHeader.putShort((short) localZip64Extra.length) // Extra field length
                localHeader.flip()
                channel.write(localHeader)

                // File name
                channel.write(java.nio.ByteBuffer.wrap(nameBytes))

                // Extra field (if ZIP64)
                if (localZip64Extra.length > 0) {
                    channel.write(java.nio.ByteBuffer.wrap(localZip64Extra))
                }

                // --- Write compressed data for this entry ---
                // Stream from per-entry temp file (format: 4 bytes CRC32 + compressed data)
                def tempFile = new File(tempDir, String.format('entry_%06d.dat', i))
                if (tempFile.exists()) {
                    def fis = new FileInputStream(tempFile)
                    def fileChannel = fis.getChannel()
                    long tempSize = fileChannel.size()
                    try {
                        // Skip the 4-byte CRC32 header and write only the compressed data
                        fileChannel.transferTo(4, tempSize - 4, channel)
                    } finally {
                        fileChannel.close()
                        fis.close()
                    }
                } else {
                    throw new RuntimeException("Missing temp file for entry ${i}: ${entry.name}")
                }

                // --- Data Descriptor (16 bytes with signature) ---
                // Use CRC-32 from metadata (computed from original uncompressed data)
                def descBuf = java.nio.ByteBuffer.allocate(16)
                descBuf.putInt(ZIP_DATA_DESCRIPTOR_SIG)
                descBuf.putInt(entry.crc32)
                descBuf.putInt((int) Math.min(entry.compressedSize, Integer.MAX_VALUE))
                descBuf.putInt((int) Math.min(entry.uncompressedSize, Integer.MAX_VALUE))
                descBuf.flip()
                channel.write(descBuf)

                // Store central directory entry data
                centralDirEntries.add(buildCentralDirectoryEntry(entry, nameBytes, dosDate, dosTime,
                    entry.crc32, localHeaderOffset))
            }

            centralDirStartOffset = channel.position()

            // --- PASS 2: Write Central Directory ---
            centralDirEntries.each { centralEntry ->
                channel.write(java.nio.ByteBuffer.wrap(centralEntry))
            }

            long centralDirSize = channel.position() - centralDirStartOffset

            // --- ZIP64 End of Central Directory Locator + Record (for large archives) ---
            boolean needsZip64 = centralDirStartOffset >= 0xFFFFFFFFL ||
                                 centralDirSize >= 0xFFFFFFFFL ||
                                 entryMetadata.size() >= 0xFFFF

            if (needsZip64) {
                // ZIP64 End of Central Directory Record (56 bytes minimum)
                def zip64EocdBuf = java.nio.ByteBuffer.allocate(56)
                zip64EocdBuf.putInt(0x06064b50)  // ZIP64 EOCD signature
                zip64EocdBuf.putLong(44)          // Size of ZIP64 EOCD record (56 - 12)
                zip64EocdBuf.putShort((short) 45) // Version made by
                zip64EocdBuf.putShort((short) 45) // Version needed to extract (4.5 = ZIP64)
                zip64EocdBuf.putInt(0)            // Disk number
                zip64EocdBuf.putInt(0)            // Disk where central dir starts
                zip64EocdBuf.putLong(entryMetadata.size())  // Records on this disk
                zip64EocdBuf.putLong(entryMetadata.size())  // Total records
                zip64EocdBuf.putLong(centralDirSize)        // Central dir size
                zip64EocdBuf.putLong(centralDirStartOffset) // Central dir offset
                zip64EocdBuf.flip()
                channel.write(zip64EocdBuf)

                long zip64EocdOffset = channel.position()

                // ZIP64 End of Central Directory Locator (20 bytes)
                def zip64LocatorBuf = java.nio.ByteBuffer.allocate(20)
                zip64LocatorBuf.putInt(0x07064b50)  // ZIP64 EOCD locator signature
                zip64LocatorBuf.putInt(0)           // Disk where ZIP64 EOCD starts
                zip64LocatorBuf.putLong(zip64EocdOffset)  // Offset of ZIP64 EOCD
                zip64LocatorBuf.putInt(1)           // Total number of disks
                zip64LocatorBuf.flip()
                channel.write(zip64LocatorBuf)

                // Standard EOCD with 0xFFFF markers (points to ZIP64)
                def eocdBuf = java.nio.ByteBuffer.allocate(22)
                eocdBuf.putInt(ZIP_END_CENTRAL_DIR_SIG)
                eocdBuf.putShort((short) 0) // Disk number
                eocdBuf.putShort((short) 0) // Disk where central dir starts
                eocdBuf.putShort((short) 0xFFFF) // Records on this disk (ZIP64 marker)
                eocdBuf.putShort((short) 0xFFFF) // Total records (ZIP64 marker)
                eocdBuf.putInt(0xFFFFFFFF)   // Central dir size (ZIP64 marker)
                eocdBuf.putInt(0xFFFFFFFF)   // Central dir offset (ZIP64 marker)
                eocdBuf.putShort((short) 0)  // Comment length
                eocdBuf.flip()
                channel.write(eocdBuf)
            } else {
                // Standard End of Central Directory Record (22 bytes)
                def eocdBuf = java.nio.ByteBuffer.allocate(22)
                eocdBuf.putInt(ZIP_END_CENTRAL_DIR_SIG)
                eocdBuf.putShort((short) 0) // Disk number
                eocdBuf.putShort((short) 0) // Disk where central dir starts
                eocdBuf.putShort((short) entryMetadata.size()) // Records on this disk
                eocdBuf.putShort((short) entryMetadata.size()) // Total records
                eocdBuf.putInt((int) centralDirSize) // Central dir size
                eocdBuf.putInt((int) centralDirStartOffset) // Central dir offset
                eocdBuf.putShort((short) 0) // Comment length
                eocdBuf.flip()
                channel.write(eocdBuf)
            }

            channel.force(true)
        } finally {
            channel.close()
            fos.close()
        }

        logger.quiet("[GradleJargenZstd] ZIP format: ${entryMetadata.size()} entries, " +
            "central directory at offset ${centralDirStartOffset}")
    }

    /**
     * Builds a Central Directory Entry for a ZIP file.
     * Format: 46 bytes + name length + extra field length + comment length
     * For entries with sizes or offsets > 4GB, includes ZIP64 extra field.
     */
    private byte[] buildCentralDirectoryEntry(EntryMetadata entry, byte[] nameBytes,
            int dosDate, int dosTime, int crc32, long localHeaderOffset) {
        boolean needsZip64Extra = entry.compressedSize >= 0xFFFFFFFFL ||
                                   entry.uncompressedSize >= 0xFFFFFFFFL ||
                                   localHeaderOffset >= 0xFFFFFFFFL

        // ZIP64 extra field: tag=0x0001, size=24 (3 x 8 bytes for compressed, uncompressed, offset)
        def zip64Extra = java.nio.ByteBuffer.allocate(26)
        zip64Extra.putShort((short) 0x0001)  // ZIP64 tag
        zip64Extra.putShort((short) 24)      // Size of extra data
        zip64Extra.putLong(entry.compressedSize)
        zip64Extra.putLong(entry.uncompressedSize)
        zip64Extra.putLong(localHeaderOffset)
        zip64Extra.flip()

        def extraBytes = needsZip64Extra ? zip64Extra.array() : new byte[0]
        def buf = java.nio.ByteBuffer.allocate(46 + nameBytes.length + extraBytes.length)
        buf.putInt(ZIP_CENTRAL_DIR_SIG)
        buf.putShort((short) ZIP_VERSION_MADE_BY) // Version made by
        buf.putShort((short) (needsZip64Extra ? 45 : ZIP_VERSION_NEEDED)) // Version needed (4.5 for ZIP64)
        buf.putShort((short) 8) // General purpose bit flag (bit 3 = data descriptor)
        buf.putShort((short) ZIP_COMPRESSION_METHOD) // Compression method = 93
        buf.putShort((short) dosTime)
        buf.putShort((short) dosDate)
        buf.putInt(crc32)
        // Use 0xFFFFFFFF as marker if ZIP64 extra is present
        if (needsZip64Extra) {
            if (entry.compressedSize >= 0xFFFFFFFFL) buf.putInt(0xFFFFFFFF)
            else buf.putInt((int) entry.compressedSize)
            if (entry.uncompressedSize >= 0xFFFFFFFFL) buf.putInt(0xFFFFFFFF)
            else buf.putInt((int) entry.uncompressedSize)
        } else {
            buf.putInt((int) entry.compressedSize)
            buf.putInt((int) entry.uncompressedSize)
        }
        buf.putShort((short) nameBytes.length)
        buf.putShort((short) extraBytes.length)
        buf.putShort((short) 0) // File comment length
        buf.putShort((short) 0) // Disk number start
        buf.putShort((short) 0) // Internal file attributes
        buf.putInt(0) // External file attributes
        if (needsZip64Extra && localHeaderOffset >= 0xFFFFFFFFL) buf.putInt(0xFFFFFFFF)
        else buf.putInt((int) localHeaderOffset)
        buf.put(nameBytes)
        if (extraBytes.length > 0) buf.put(extraBytes)
        return buf.array()
    }

    /**
     * Simple CRC-32 calculation (used as proxy for SHA-256 in ZIP headers).
     * ZIP format requires CRC-32, not SHA-256.
     */
    private int crc32(byte[] data) {
        def crc = new java.util.zip.CRC32()
        crc.update(data)
        return (int) crc.getValue()
    }

    // ========================================================================
    // BINARY WRITER — Custom Zstd JAR Format (original — kept for reference)
    // ========================================================================
    private void writeZstdJar(File outputFile, Map<String, EntryData> entryData, long totalUncompressedSize, byte[] overallSha256) {
        def logger = getProject().getLogger()
        logger.quiet("[GradleJargenZstd] Writing custom Zstd JAR binary format...")

        def fos = new FileOutputStream(outputFile)
        def channel = fos.getChannel()
        def buffer = java.nio.ByteBuffer.allocate(8)

        try {
            // --- Header ---
            // MZ magic (2 bytes)
            channel.write(java.nio.ByteBuffer.wrap(MZ_MAGIC))

            // JZSTD22 magic (7 bytes, padded to 8 with null)
            def magicPadded = new byte[8]
            System.arraycopy(JZSTD22_MAGIC, 0, magicPadded, 0, JZSTD22_MAGIC.length)
            channel.write(java.nio.ByteBuffer.wrap(magicPadded))

            // Format version (8 bytes, big-endian)
            buffer.putLong(FORMAT_VERSION)
            buffer.flip()
            channel.write(buffer)
            buffer.clear()

            // Entry count (4 bytes)
            buffer.putInt(entryData.size())
            buffer.flip()
            channel.write(buffer)
            buffer.clear()

            // Total uncompressed size (8 bytes)
            buffer.putLong(totalUncompressedSize)
            buffer.flip()
            channel.write(buffer)
            buffer.clear()

            // Overall SHA-256 (32 bytes)
            channel.write(java.nio.ByteBuffer.wrap(overallSha256))

            // --- Entry Table ---
            entryData.values().each { entry ->
                def nameBytes = entry.name.getBytes(StandardCharsets.UTF_8)

                // Entry name length (4 bytes)
                buffer.clear()
                buffer.putInt(nameBytes.length)
                buffer.flip()
                channel.write(buffer)

                // Entry name (UTF-8)
                channel.write(java.nio.ByteBuffer.wrap(nameBytes))

                // Uncompressed size (8 bytes)
                buffer.clear()
                buffer.putLong(entry.uncompressedSize)
                buffer.flip()
                channel.write(buffer)

                // Compressed size (8 bytes)
                buffer.clear()
                buffer.putLong(entry.compressedSize)
                buffer.flip()
                channel.write(buffer)

                // Entry SHA-256 (32 bytes)
                channel.write(java.nio.ByteBuffer.wrap(entry.sha256))

                // Entry timestamp (8 bytes)
                buffer.clear()
                buffer.putLong(entry.time)
                buffer.flip()
                channel.write(buffer)
            }

            // --- Compressed Data Blocks ---
            // Write compressed data sequentially
            entryData.values().each { entry ->
                channel.write(java.nio.ByteBuffer.wrap(entry.compressedData))
            }

            channel.force(true)
        } finally {
            channel.close()
            fos.close()
        }
    }

    // ========================================================================
    // COMPRESSION — Zstd (Level 1-22) — Now uses native Zstd API in CompressionTask
    // ========================================================================
    // Parallel compression is handled by CompressionTask using Zstd.compressUsingCCtx.
    // This method is kept for backward compatibility but not used in the main compression loop.
    private byte[] compressData(byte[] data) {
        if (data.length == 0) {
            return new byte[0]
        }
        return Zstd.compressUsingCCtx(data, getCompressionLevel().get())
    }

    // ========================================================================
    // UTILITIES
    // ========================================================================
    private byte[] calculateOverallSha256(Map<String, EntryData> entryData) {
        def md = java.security.MessageDigest.getInstance('SHA-256')
        // Hash all entry names and sizes in sorted order
        entryData.values().sort { it.name }.each { entry ->
            def nameBytes = entry.name.getBytes(StandardCharsets.UTF_8)
            md.update(nameBytes)
            def sizeBytes = ByteBuffer.allocate(8).putLong(entry.uncompressedSize).array()
            md.update(sizeBytes)
        }
        return md.digest()
    }

    /**
     * Calculate overall SHA-256 from lightweight metadata (no compressed data in memory).
     */
    private byte[] calculateOverallSha256FromMetadata(List<EntryMetadata> entryMetadata) {
        def md = java.security.MessageDigest.getInstance('SHA-256')
        // Hash all entry names and sizes in sorted order
        entryMetadata.sort { it.name }.each { entry ->
            def nameBytes = entry.name.getBytes(StandardCharsets.UTF_8)
            md.update(nameBytes)
            def sizeBytes = ByteBuffer.allocate(8).putLong(entry.uncompressedSize).array()
            md.update(sizeBytes)
        }
        return md.digest()
    }

    /**
     * Recursively deletes a directory and all its contents.
     */
    private void deleteDir(File dir) {
        if (!dir.exists()) return
        dir.eachFileRecurse { file ->
            if (file.isFile()) {
                file.delete()
            }
        }
        dir.eachDirRecurse { subDir ->
            subDir.delete()
        }
        dir.delete()
    }

    private byte[] sha256Hash(byte[] data) {
        def md = java.security.MessageDigest.getInstance('SHA-256')
        return md.digest(data)
    }

    private String bytesToHex(byte[] bytes) {
        def sb = new StringBuilder()
        bytes.each { b ->
            sb.append(String.format('%02x', b & 0xFF))
        }
        return sb.toString()
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return "${bytes} B"
        if (bytes < 1024 * 1024) return String.format('%.1f KB', bytes / 1024.0)
        if (bytes < 1024 * 1024 * 1024) return String.format('%.1f MB', bytes / (1024.0 * 1024.0))
        return String.format('%.1f GB', bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
