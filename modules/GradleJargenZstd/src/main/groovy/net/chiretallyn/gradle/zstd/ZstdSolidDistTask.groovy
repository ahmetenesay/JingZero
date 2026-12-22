package net.chiretallyn.gradle.zstd

import com.github.luben.zstd.ZstdOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Compresses an uncompressed (STORED) SRG-remapped JAR directly into a solid
 * {@code *.jar.zst} distribution archive using {@code zstd -22 --ultra --long=31}
 * with full multi-threaded block parallelism across all physical/logical cores.
 */
abstract class ZstdSolidDistTask extends DefaultTask {

    @InputFile
    abstract RegularFileProperty getInputArchive()

    @OutputFile
    abstract RegularFileProperty getOutputArchive()

    @Input
    abstract Property<Integer> getCompressionLevel()

    @Input
    abstract Property<Integer> getLongWindowLog()

    @Input
    abstract Property<Integer> getWorkers()

    @TaskAction
    void compressSolidDist() {
        File src = getInputArchive().get().asFile
        File dst = getOutputArchive().get().asFile
        dst.parentFile.mkdirs()

        int level = getCompressionLevel().getOrElse(22)
        int longLog = getLongWindowLog().getOrElse(31)
        int workers = getWorkers().getOrElse(Runtime.getRuntime().availableProcessors())

        long startMs = System.currentTimeMillis()
        long rawBytes = src.length()
        logger.lifecycle("[GradleJargenZstd] Solid dist: ${src.name} (${formatMb(rawBytes)}) -> ${dst.name} (zstd -${level} --ultra --long=${longLog} -T${workers})")

        byte[] buf = new byte[1024 * 1024]
        try (FileInputStream fis = new FileInputStream(src)
             BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(dst), 1024 * 1024)
             ZstdOutputStream zos = new ZstdOutputStream(bos, level)) {
            zos.setLong(longLog)
            zos.setWorkers(workers)
            zos.setChecksum(true)
            int n
            while ((n = fis.read(buf)) >= 0) {
                if (n > 0) {
                    zos.write(buf, 0, n)
                }
            }
        }

        long outBytes = dst.length()
        double elapsedSec = (System.currentTimeMillis() - startMs) / 1000.0
        double ratio = rawBytes > 0 ? (100.0 * outBytes / rawBytes) : 100.0
        logger.lifecycle(String.format(Locale.ROOT,
                "[GradleJargenZstd] Solid dist complete in %.2fs: %s -> %s (%.1f%%)",
                elapsedSec, formatMb(rawBytes), formatMb(outBytes), ratio))
    }

    private static String formatMb(long bytes) {
        return String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
