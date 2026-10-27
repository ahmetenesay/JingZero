package net.chiretallyn.gradle.televiewer

import org.gradle.api.Plugin
import org.gradle.api.Project

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Gradle System Televiewer Plugin
 *
 * Monitors system resources (CPU, RAM, Disk) with 10ms internal sampling.
 *
 * Dual-mode output:
 * - CLI terminal: Uses System.err with \r carriage-return for single-line overwrite
 * - IntelliJ Gradle console: Uses logger.lifecycle() with 1-second intervals to reduce clutter
 *
 * Format: ⚡ CPU ████████░░░░░░░░░░ 45% | 💾 MEM ▓▓▓▓▓▓▓▓▒▒▒▒░░░░░░░░ 2.1/6.0G | 💿 DISK ●●●●○○○○○○○○○○○○○○○○ 1.2M/s | ⏱ 12m 34s
 *
 * Colors: 255 bright cyan (busy/used) / 255 bright red (idle/empty)
 * Sampling: 10ms internal, display updates every 10ms
 */
class SystemTeleviewerPlugin implements Plugin<Project> {

    // ANSI 256-color codes (for CLI terminals)
    private static final String ANSI_RESET = '\033[0m'
    private static final String ANSI_CYAN = '\033[96m'     // 255 bright cyan
    private static final String ANSI_RED = '\033[91m'       // 255 bright red
    private static final String ANSI_BOLD = '\033[1m'
    private static final String ANSI_LINE_CLEAR = '\033[2K' // Clear entire line

    @Override
    void apply(Project project) {
        final long buildStartTime = System.currentTimeMillis()
        final AtomicBoolean running = new AtomicBoolean(true)

        // Detect if running in a real terminal (supports \r overwrite)
        // IntelliJ's Gradle console does NOT support ANSI cursor movement
        boolean isTerminal = System.console() != null ||
            System.getenv('TERM') != null ||
            System.getProperty('idea.version') == null

        if (isTerminal) {
            project.logger.lifecycle('[GradleSystemTeleviewer] 📊 Live monitoring started (terminal mode, 10ms refresh)')
        } else {
            project.logger.lifecycle('[GradleSystemTeleviewer] 📊 Live monitoring started (IntelliJ mode, 10ms refresh)')
        }

        // Background sampling thread — 10ms sampling, display updates vary by mode
        final Thread monitorThread = Thread.startDaemon('GradleSystemTeleviewer-Monitor') {
            try {
                com.sun.management.OperatingSystemMXBean osBean =
                    (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()
                java.lang.management.MemoryMXBean memBean =
                    java.lang.management.ManagementFactory.getMemoryMXBean()
                java.lang.management.GarbageCollectorMXBean[] gcBeans =
                    java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()

                final int barWidth = 20

                AtomicLong windowCpuBusy = new AtomicLong(0)
                AtomicLong windowCpuTotal = new AtomicLong(0)
                AtomicLong windowDiskBytes = new AtomicLong(0)
                long lastWindowReset = System.currentTimeMillis()

                long lastDisplayUpdate = 0
                final long displayInterval = 10 // 10ms refresh for both modes
                AtomicBoolean firstWrite = new AtomicBoolean(true)

                // 10ms sampling loop — collect & display every 10ms
                while (running.get() && !Thread.currentThread().isInterrupted()) {
                    Thread.sleep(10)

                    // === CPU sampling ===
                    long prevBusy = windowCpuBusy.get()
                    long prevTotal = windowCpuTotal.get()

                    long systemCpuLoad = (long) (osBean.getCpuLoad() * 10000)
                    long windowBusy = prevBusy + systemCpuLoad
                    long windowTotal = prevTotal + 10000
                    windowCpuBusy.set(windowBusy)
                    windowCpuTotal.set(windowTotal)

                    // === Disk activity proxy (file store space changes) ===
                    try {
                        java.io.File tempDir = new java.io.File(System.getProperty('java.io.tmpdir'))
                        long freeSpace = tempDir.getFreeSpace()
                        long usableSpace = tempDir.getUsableSpace()
                        long diskActivity = Math.abs(freeSpace - usableSpace)
                        windowDiskBytes.addAndGet(diskActivity)
                    } catch (Exception ignored) {}

                    // Reset window every 1 second for smooth averaging
                    long now = System.currentTimeMillis()
                    if (now - lastWindowReset >= 1000) {
                        windowCpuBusy.set(0)
                        windowCpuTotal.set(0)
                        windowDiskBytes.set(0)
                        lastWindowReset = now
                    }

                    // === Update display every 10ms ===
                    if (now - lastDisplayUpdate < displayInterval) continue
                    lastDisplayUpdate = now

                    // === Calculate metrics ===
                    long totalCpu = windowCpuTotal.get()
                    long busyCpu = windowCpuBusy.get()
                    int cpuPercent = totalCpu > 0 ? (int) ((busyCpu * 100) / totalCpu) : 0
                    int cpuCores = Runtime.getRuntime().availableProcessors()

                    // Use MemoryPoolMXBeans for accurate heap stats
                    long heapUsed = 0
                    long heapCommitted = 0
                    long heapMax = 0
                    long peakHeap = 0
                    try {
                        def pools = java.lang.management.ManagementFactory.getMemoryPoolMXBeans()
                        for (def pool : pools) {
                            if (pool.getType() == java.lang.management.MemoryType.HEAP) {
                                java.lang.management.MemoryUsage usage = pool.getUsage()
                                heapUsed += usage.getUsed()
                                heapCommitted += usage.getCommitted()
                                if (usage.getMax() > 0) heapMax += usage.getMax()
                                java.lang.management.MemoryUsage peak = pool.getPeakUsage()
                                if (peak != null) peakHeap = Math.max(peakHeap, peak.getUsed())
                            }
                        }
                    } catch (Exception ignored) {
                        // Fallback to MemoryMXBean
                        java.lang.management.MemoryUsage heapUsage = memBean.getHeapMemoryUsage()
                        heapUsed = heapUsage.getUsed()
                        heapCommitted = heapUsage.getCommitted()
                        heapMax = heapUsage.getMax()
                        peakHeap = heapMax
                    }
                    if (heapMax <= 0) heapMax = heapCommitted // Fallback if getMax() returns -1
                    if (peakHeap <= 0) peakHeap = heapUsed

                    java.lang.management.MemoryUsage nonHeapUsage = memBean.getNonHeapMemoryUsage()
                    long nonHeapUsed = nonHeapUsage.getUsed()

                    int threads = Thread.activeCount()

                    long gcCount = 0
                    long gcTime = 0
                    for (java.lang.management.GarbageCollectorMXBean gc : gcBeans) {
                        gcCount += gc.getCollectionCount()
                        gcTime += gc.getCollectionTime()
                    }

                    long diskBytes = windowDiskBytes.get()
                    long diskRate = (now - lastWindowReset > 0) ? (diskBytes * 1000 / (now - lastWindowReset)) : 0

                    long elapsed = System.currentTimeMillis() - buildStartTime
                    long elapsedSec = elapsed / 1000
                    long elapsedMin = elapsedSec / 60
                    long elapsedSecRem = elapsedSec % 60

                    String timeStr
                    if (elapsedMin > 0) {
                        timeStr = String.format('%dm %02ds', elapsedMin, elapsedSecRem)
                    } else {
                        timeStr = String.format('%ds', elapsedSecRem)
                    }

                    // === Build color-coded bars ===

                    // CPU: cyan for busy (█), red for idle (░)
                    int cpuFilled = (cpuPercent * barWidth) / 100
                    String cpuBar = ''
                    for (int i = 0; i < barWidth; i++) {
                        if (i < cpuFilled) {
                            cpuBar += ANSI_CYAN + '█' + ANSI_RESET
                        } else {
                            cpuBar += ANSI_RED + '░' + ANSI_RESET
                        }
                    }

                    // Memory: cyan for used (▓), default for committed (▒), red for free (░)
                    int memUsedChars = heapMax > 0 ? (int) ((heapUsed * barWidth) / heapMax) : 0
                    int memCommittedChars = heapMax > 0 ? (int) ((heapCommitted * barWidth) / heapMax) : 0
                    String memBar = ''
                    for (int i = 0; i < barWidth; i++) {
                        if (i < memUsedChars) {
                            memBar += ANSI_CYAN + '▓' + ANSI_RESET
                        } else if (i < memCommittedChars) {
                            memBar += '▒'
                        } else {
                            memBar += ANSI_RED + '░' + ANSI_RESET
                        }
                    }

                    // Disk: cyan for active (●), red for idle (○)
                    int diskPercent = diskRate > 1048576 ? Math.min(100, (int) (diskRate / 104857)) : 0 // 10MB/s = 100%
                    int diskFilled = (diskPercent * barWidth) / 100
                    String diskBar = ''
                    for (int i = 0; i < barWidth; i++) {
                        if (i < diskFilled) {
                            diskBar += ANSI_CYAN + '●' + ANSI_RESET
                        } else {
                            diskBar += ANSI_RED + '○' + ANSI_RESET
                        }
                    }

                    // === Format strings ===
                    String cpuPercentStr = String.format('%3d%%', cpuPercent)
                    String heapUsedStr = formatSize(heapUsed)
                    String heapMaxStr = formatSize(heapMax)
                    String peakHeapStr = formatSize(peakHeap)
                    String nonHeapStr = formatSize(nonHeapUsed)
                    String diskStr = formatRate(diskRate)

                    // === Build single status line ===
                    String statusLine = String.format(
                        '%s⚡ CPU%s %s %s %d cores | %s💾 MEM%s %s %s/%s (peak: %s) %s threads | %s💿 DISK%s %s %s | %s⏱%s %s | GC: %d/%dms',
                        ANSI_BOLD, ANSI_RESET, cpuBar, cpuPercentStr, cpuCores,
                        ANSI_BOLD, ANSI_RESET, memBar, heapUsedStr, heapMaxStr, peakHeapStr, threads,
                        ANSI_BOLD, ANSI_RESET, diskBar, diskStr,
                        ANSI_BOLD, ANSI_RESET, timeStr,
                        gcCount, gcTime
                    )

                    // === Output based on detected mode ===
                    if (isTerminal) {
                        // Terminal mode: Use \r carriage-return to overwrite the same line on System.err
                        synchronized (System.err) {
                            if (firstWrite.compareAndSet(true, false)) {
                                System.err.print(statusLine)
                            } else {
                                System.err.print('\r' + ANSI_LINE_CLEAR + statusLine)
                            }
                            System.err.flush()
                        }
                    } else {
                        // IntelliJ mode: Use logger — each update produces a new line,
                        // but we update only every 1 second to minimize clutter
                        project.logger.lifecycle(statusLine)
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt()
            } catch (Exception e) {
                // Ignore any monitoring errors
            }
        }

        // Stop monitoring and print summary when build finishes
        project.gradle.buildFinished { result ->
            running.set(false)
            monitorThread.interrupt()
            monitorThread.join(2000)

            // Clear the monitoring line in terminal mode
            if (isTerminal) {
                synchronized (System.err) {
                    System.err.print('\r' + ANSI_LINE_CLEAR + '\n')
                    System.err.flush()
                }
            }

            // Print final summary using Gradle logger (visible in IntelliJ console)
            long elapsed = System.currentTimeMillis() - buildStartTime
            long elapsedSec = elapsed / 1000
            long elapsedMin = elapsedSec / 60
            long elapsedSecRem = elapsedSec % 60

            String timeStr
            if (elapsedMin > 0) {
                timeStr = String.format('%dm %02ds', elapsedMin, elapsedSecRem)
            } else {
                timeStr = String.format('%ds', elapsedSecRem)
            }

            long peakHeap = 0
            try {
                def pools = java.lang.management.ManagementFactory.getMemoryPoolMXBeans()
                for (def pool : pools) {
                    if (pool.getType() == java.lang.management.MemoryType.HEAP) {
                        peakHeap = Math.max(peakHeap, pool.getPeakUsage().getUsed())
                    }
                }
            } catch (Exception ignored) {
                peakHeap = 0
            }

            String status = result.failure != null ? '❌ FAILED' : '✅ SUCCESS'

            String sep = '──────────────────────────────────────────────────────────────────────────────'
            String summary = '\n' +
                ANSI_BOLD + '┌' + sep + '┐\n' +
                ANSI_BOLD + '│' + ANSI_CYAN + ' Gradle System Televiewer — Build Summary ' + ANSI_BOLD + '│\n' +
                ANSI_BOLD + '├' + sep + '┤\n' +
                ANSI_BOLD + '│ ' + ANSI_BOLD + '⏱' + ANSI_BOLD + ' Elapsed: ' + String.format('%-36s', timeStr) + ' │\n' +
                ANSI_BOLD + '│ ' + ANSI_BOLD + '💾 MEM' + ANSI_RESET + ' Peak heap: ' + String.format('%-32s', formatSize(peakHeap)) + ' │\n' +
                ANSI_BOLD + '│ ' + ANSI_BOLD + status + ANSI_RESET + ' ' + String.format('%-44s', '') + ' │\n' +
                ANSI_BOLD + '└' + sep + '┘' + ANSI_RESET

            project.logger.lifecycle(summary)
        }
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return '0B'
        if (bytes < 1024) return bytes + 'B'
        if (bytes < 1048576) return String.format('%.1fK', bytes / 1024.0)
        if (bytes < 1073741824) return String.format('%.1fM', bytes / 1048576.0)
        if (bytes < 1099511627776L) return String.format('%.1fG', bytes / 1073741824.0)
        return String.format('%.1fT', bytes / 1099511627776.0)
    }

    private static String formatRate(long bytesPerSec) {
        if (bytesPerSec < 1024) return bytesPerSec + 'B/s'
        if (bytesPerSec < 1048576) return String.format('%.1fK/s', bytesPerSec / 1024.0)
        if (bytesPerSec < 1073741824) return String.format('%.1fM/s', bytesPerSec / 1048576.0)
        return String.format('%.1fG/s', bytesPerSec / 1073741824.0)
    }
}
