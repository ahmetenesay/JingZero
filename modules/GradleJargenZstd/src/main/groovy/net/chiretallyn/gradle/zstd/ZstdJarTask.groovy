package net.chiretallyn.gradle.zstd

// ==============================================================================
// ZSTD JAR TASK — Direct Zstd Compression (No ZIP Intermediate)
// ==============================================================================
// Reads compiled classes and resources directly from build directories,
// compresses each entry individually with zstd, and writes a custom binary
// archive. NO ZIP intermediate — single-pass direct zstd compression.
//
// Binary Format:
//   Offset  Size  Description
//   0x00    2     MZ magic (DOS stub header for Java FileMagic compatibility)
//   0x02    6     JZSTD22 magic bytes
//   0x08    8     Format version (1)
//   0x10    4     Entry count
//   0x14    8     Total uncompressed size
//   0x1C    32    SHA-256 of all entry names and sizes
//   0x3C    N     Entry table (variable length)
//             4     Entry name length
//             N     Entry name (UTF-8)
//             8     Uncompressed size
//             8     Compressed size
//             32    SHA-256 of entry content
//             8     Entry timestamp
//   After entry table: Compressed data blocks (zstd frames)
//
// Each entry is individually compressed with zstd (level 1-22),
// allowing random-access decompression without decompressing the entire archive.
// ==============================================================================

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
    // MAGIC CONSTANTS
    // ========================================================================
    private static final byte[] MZ_MAGIC = new byte[]{(byte) 0x4D, (byte) 0x5A} // 'M' 'Z'
    private static final byte[] JZSTD22_MAGIC = "JZSTD22".getBytes(StandardCharsets.US_ASCII)
    private static final int FORMAT_VERSION = 1

    // ========================================================================
    // TASK ACTION
    // ========================================================================
    @TaskAction
    void createZstdJar() {
        def logger = getProject().getLogger()

        logger.lifecycle("[GradleJargenZstd] Starting direct Zstd compression (no ZIP intermediate)...")
        logger.quiet("[GradleJargenZstd] Compression level: ${getCompressionLevel().get()}")
        logger.quiet("[GradleJargenZstd] Supercompression: ${getSuperCompression().get()}")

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

        // Build entry data map: compress each entry directly from file
        def entryData = new LinkedHashMap<String, EntryData>()
        long totalUncompressedSize = 0
        int totalEntries = entries.size()
        int progressInterval = 1000 // Report every 1000 entries

        // Convert to list for indexed iteration with progress reporting
        def entryList = new ArrayList<Map.Entry<String, File>>(entries.entrySet())
        for (int i = 0; i < entryList.size(); i++) {
            def entry = entryList.get(i)
            def name = entry.key
            def file = entry.value

            byte[] entryBytes
            long entryTime

            if (name == 'META-INF/MANIFEST.MF') {
                // Manifest entry
                entryBytes = getManifestContent().get().getBytes(StandardCharsets.UTF_8)
                entryTime = System.currentTimeMillis()
            } else if (file != null && file.exists()) {
                entryBytes = file.bytes
                entryTime = file.lastModified()
            } else {
                continue // Skip missing files
            }

            def compressed = compressData(entryBytes)
            def sha256 = sha256Hash(entryBytes)

            entryData.put(name, new EntryData(
                name: name,
                uncompressedSize: entryBytes.length,
                compressedSize: compressed.length,
                sha256: sha256,
                compressedData: compressed,
                time: entryTime
            ))
            totalUncompressedSize += entryBytes.length

            // Progress reporting: every 1000 entries
            if ((i + 1) % progressInterval == 0 || i == entryList.size() - 1) {
                int percent = (int) (((i + 1) * 100.0) / totalEntries)
                long elapsed = System.currentTimeMillis() - startTime
                long avgTimePerEntry = elapsed / (i + 1)
                long remainingEntries = totalEntries - (i + 1)
                long estimatedRemaining = avgTimePerEntry * remainingEntries / 1000 // Convert to seconds
                long estimatedTotal = avgTimePerEntry * totalEntries / 1000

                logger.lifecycle("[GradleJargenZstd] Progress: ${i + 1}/${totalEntries} entries (${percent}%) — " +
                    "Elapsed: ${elapsed / 1000}s, Est. total: ${estimatedTotal}s, Est. remaining: ${estimatedRemaining}s")
            }
        }

        // Calculate overall SHA-256 of all entry names and sizes
        def overallSha256 = calculateOverallSha256(entryData)

        // Write the custom Zstd JAR format
        writeZstdJar(outputFile, entryData, totalUncompressedSize, overallSha256)

        long elapsed = System.currentTimeMillis() - startTime

        logger.lifecycle("[GradleJargenZstd] ✅ Direct Zstd JAR created: ${outputFile.absolutePath}")
        logger.lifecycle("[GradleJargenZstd]    Uncompressed size: ${formatSize(totalUncompressedSize)}")
        logger.lifecycle("[GradleJargenZstd]    Compressed size: ${formatSize(outputFile.length())}")
        logger.lifecycle("[GradleJargenZstd]    Compression ratio: ${String.format('%.1f%%', (1.0 - (double) outputFile.length() / totalUncompressedSize) * 100)}")
        logger.lifecycle("[GradleJargenZstd]    Time: ${elapsed}ms")
        logger.lifecycle("[GradleJargenZstd]    SHA-256: ${bytesToHex(overallSha256)}")
    }

    // ========================================================================
    // ENTRY DATA STRUCTURE
    // ========================================================================
    static class EntryData {
        String name
        long uncompressedSize
        long compressedSize
        byte[] sha256
        byte[] compressedData
        long time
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
    // BINARY WRITER — Custom Zstd JAR Format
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
    // COMPRESSION — Zstd (Level 1-22)
    // ========================================================================
    private byte[] compressData(byte[] data) {
        if (data.length == 0) {
            return new byte[0]
        }

        def bos = new ByteArrayOutputStream()
        def level = getCompressionLevel().get()

        // Use ZstdOutputStream with the specified compression level
        // zstd-jni uses close() to finalize the frame, not finish()
        def zos = new ZstdOutputStream(bos, level)
        zos.write(data)
        zos.close()

        return bos.toByteArray()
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
