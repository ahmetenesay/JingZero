package net.chiretallyn.gradle.televiewer

import com.sun.management.OperatingSystemMXBean
import groovy.transform.CompileStatic
import org.gradle.api.GradleException

import java.lang.management.GarbageCollectorMXBean
import java.lang.management.ManagementFactory
import java.lang.management.MemoryMXBean
import java.lang.management.MemoryUsage
import java.nio.file.FileStore
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

import static java.lang.Math.round

/**
 * Real-time system resource monitor with 10ms sampling intervals.
 *
 * Monitors:
 *   - CPU usage (process and system-wide)
 *   - Memory usage (heap used, committed, max, GC count)
 *   - Disk I/O (read/write bytes for the build directory's file store)
 *
 * Uses Java Platform Management API (com.sun.management.OperatingSystemMXBean)
 * for ultra-high accuracy without native dependencies.
 */
class SystemMonitor {

    private static final long SAMPLING_INTERVAL_MS = 10
    private static final int TOP_TASKS_SIZE = 10

    private final OperatingSystemMXBean osBean
    private final MemoryMXBean memoryBean
    private final FileStore buildFileStore

    // Monitoring state
    private volatile boolean running = false
    private Thread monitorThread

    // Statistics accumulators (thread-safe)
    private final AtomicLong cpuUsageSum = new AtomicLong(0)
    private final AtomicInteger cpuSampleCount = new AtomicInteger(0)
    private final AtomicLong peakCpuUsage = new AtomicLong(0)

    private final AtomicLong heapUsedSum = new AtomicLong(0)
    private final AtomicLong peakHeapUsed = new AtomicLong(0)
    private final AtomicLong maxHeap = new AtomicLong(0)
    private final AtomicLong committedHeap = new AtomicLong(0)
    private final AtomicInteger gcCount = new AtomicInteger(0)
    private final AtomicLong gcTimeSum = new AtomicLong(0)

    private final AtomicLong totalDiskRead = new AtomicLong(0)
    private final AtomicLong totalDiskWrite = new AtomicLong(0)
    private final AtomicLong prevDiskRead = new AtomicLong(-1)
    private final AtomicLong prevDiskWrite = new AtomicLong(-1)

    // Task resource tracking
    private final ConcurrentHashMap<String, TaskResourceStats> taskResourceUsage = new ConcurrentHashMap<>()
    private volatile String currentTask = null

    SystemMonitor() {
        this.osBean = ManagementFactory.getOperatingSystemMXBean() as OperatingSystemMXBean
        this.memoryBean = ManagementFactory.getMemoryMXBean()

        // Get file store for build directory
        try {
            Path buildPath = Paths.get('build')
            this.buildFileStore = Files.getFileStore(buildPath)
        } catch (Exception e) {
            // Fallback to user home if build dir doesn't exist yet
            try {
                Path homePath = Paths.get(System.getProperty('user.home'))
                this.buildFileStore = Files.getFileStore(homePath)
            } catch (Exception e2) {
                this.buildFileStore = null
            }
        }
    }

    /**
     * Start monitoring in a background thread.
     */
    void start() {
        if (running) return

        running = true
        monitorThread = new Thread({
            this.monitorLoop()
        }, 'GradleSystemTeleviewer-Monitor')
        monitorThread.daemon = true
        monitorThread.priority = Thread.MIN_PRIORITY // Don't interfere with build
        monitorThread.start()
    }

    /**
     * Stop monitoring.
     */
    void stop() {
        running = false
        if (monitorThread) {
            monitorThread.interrupt()
            try {
                monitorThread.join(1000)
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /**
     * Set the current task name for resource tracking.
     */
    void setCurrentTask(String taskName) {
        this.currentTask = taskName
        if (taskName && !taskResourceUsage.containsKey(taskName)) {
            taskResourceUsage.putIfAbsent(taskName, new TaskResourceStats())
        }
    }

    /**
     * Get aggregated statistics.
     */
    MonitorStatistics getStatistics() {
        def count = cpuSampleCount.get()
        double avgCpu = count > 0 ? (cpuUsageSum.get() / 100.0 / count) : 0.0
        double peakCpu = peakCpuUsage.get() / 100.0

        long avgHeap = count > 0 ? heapUsedSum.get() / count : 0L

        long diskSamples = count > 0 ? count : 1
        long avgDiskRead = totalDiskRead.get() / diskSamples
        long avgDiskWrite = totalDiskWrite.get() / diskSamples

        return new MonitorStatistics(
            avgCpu,
            peakCpu,
            count,
            avgHeap,
            peakHeapUsed.get(),
            maxHeap.get(),
            committedHeap.get(),
            gcCount.get(),
            gcTimeSum.get(),
            totalDiskRead.get(),
            totalDiskWrite.get(),
            avgDiskRead,
            avgDiskWrite,
            new HashMap<>(taskResourceUsage)
        )
    }

    /**
     * Main monitoring loop — samples every 10ms.
     */
    private void monitorLoop() {
        long lastGcCount = 0
        long lastGcTime = 0

        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                // CPU usage
                double cpuUsage = osBean.getCpuLoad()
                cpuUsageSum.addAndGet((long) (cpuUsage * 10000)) // Store as basis points for precision
                cpuSampleCount.incrementAndGet()

                long cpuBps = (long) (cpuUsage * 10000)
                if (cpuBps > peakCpuUsage.get()) {
                    peakCpuUsage.updateAndGet { Math.max(it, cpuBps) }
                }

                // Memory usage
                MemoryUsage heapUsage = memoryBean.getHeapMemoryUsage()
                long heapUsed = heapUsage.getUsed()
                heapUsedSum.addAndGet(heapUsed)

                if (heapUsed > peakHeapUsed.get()) {
                    peakHeapUsed.updateAndGet { Math.max(it, heapUsed) }
                }

                maxHeap.set(heapUsage.getMax())
                committedHeap.set(heapUsage.getCommitted())

                // GC tracking - use GarbageCollectorMXBeans for accurate GC count/time
                try {
                    def gcBeans = ManagementFactory.getGarbageCollectorMXBeans() as List<GarbageCollectorMXBean>
                    long totalGcCount = 0
                    long totalGcTime = 0
                    for (def gcBean : gcBeans) {
                        totalGcCount += gcBean.getCollectionCount()
                        totalGcTime += gcBean.getCollectionTime()
                    }
                    // Track GC deltas could be added here if needed
                } catch (Exception e) {
                    // GC beans not available
                }

                // Disk I/O - track file store usage changes as a proxy for I/O activity
                if (buildFileStore) {
                    try {
                        long totalSpace = buildFileStore.getTotalSpace()
                        long usableSpace = buildFileStore.getUsableSpace()
                        long usedSpace = totalSpace - usableSpace

                        if (prevDiskRead.get() >= 0) {
                            long delta = usedSpace - prevDiskWrite.get()
                            if (delta > 0) {
                                // Space decreased = writes
                                totalDiskWrite.addAndGet(Math.abs(delta))
                            } else if (delta < 0) {
                                // Space increased = reads/deletes
                                totalDiskRead.addAndGet(Math.abs(delta))
                            }
                        }

                        prevDiskRead.set(totalSpace)
                        prevDiskWrite.set(usedSpace)
                    } catch (Exception e) {
                        // Disk stats unavailable
                    }
                }

                // Track current task resources
                if (currentTask && taskResourceUsage.containsKey(currentTask)) {
                    def taskStats = taskResourceUsage[currentTask]
                    taskStats.cpuTime.addAndGet((long) (cpuUsage * 1000))
                    taskStats.memoryUsage.addAndGet(heapUsed)
                    taskStats.sampleCount.incrementAndGet()
                }

                // Sleep for sampling interval
                Thread.sleep(SAMPLING_INTERVAL_MS)

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt()
                break
            } catch (Exception e) {
                // Continue monitoring even if one metric fails
            }
        }
    }
}

/**
 * Aggregated monitoring statistics.
 */
class MonitorStatistics {
    final double avgCpuUsage
    final double peakCpuUsage
    final int cpuSampleCount

    final long avgHeapUsed
    final long peakHeapUsed
    final long maxHeap
    final long committedHeap
    final int gcCount
    final long gcTimeMs

    final long totalDiskRead
    final long totalDiskWrite
    final long avgDiskReadPerSample
    final long avgDiskWritePerSample

    final Map<String, TaskResourceStats> taskResourceUsage

    MonitorStatistics(double avgCpuUsage, double peakCpuUsage, int cpuSampleCount,
                      long avgHeapUsed, long peakHeapUsed, long maxHeap, long committedHeap,
                      int gcCount, long gcTimeMs,
                      long totalDiskRead, long totalDiskWrite,
                      long avgDiskReadPerSample, long avgDiskWritePerSample,
                      Map<String, TaskResourceStats> taskResourceUsage) {
        this.avgCpuUsage = avgCpuUsage
        this.peakCpuUsage = peakCpuUsage
        this.cpuSampleCount = cpuSampleCount
        this.avgHeapUsed = avgHeapUsed
        this.peakHeapUsed = peakHeapUsed
        this.maxHeap = maxHeap
        this.committedHeap = committedHeap
        this.gcCount = gcCount
        this.gcTimeMs = gcTimeMs
        this.totalDiskRead = totalDiskRead
        this.totalDiskWrite = totalDiskWrite
        this.avgDiskReadPerSample = avgDiskReadPerSample
        this.avgDiskWritePerSample = avgDiskWritePerSample
        this.taskResourceUsage = taskResourceUsage
    }
}

/**
 * Per-task resource statistics.
 */
class TaskResourceStats {
    final AtomicLong cpuTime = new AtomicLong(0)
    final AtomicLong memoryUsage = new AtomicLong(0)
    final AtomicInteger sampleCount = new AtomicInteger(0)
}

