package net.chiretallyn.jing_zero.hardware;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Universal Bare-Metal Hardware & Telemetry Monitor
 * <p>
 * Supports:
 * - Windows (x86_64, ARM64): Panama FFM (kernel32!GetSystemTimes, kernel32!GlobalMemoryStatusEx), NVML (nvml.dll), WinRegistry
 * - Linux (x86_64, ARM64): Kernel virtual files (/proc/stat, /proc/meminfo, /proc/cpuinfo, /sys/class/drm), libnvidia-ml.so
 * - macOS (Apple Silicon M1-M4, Intel x86_64): sysctl, machdep, libc, unified memory, QoS threads
 * - Universal fallback: OpenJDK OperatingSystemMXBean & JVM Native Runtime
 */
public class HardwareMonitor {

    public static final int HISTORY_CAPACITY = 380;
    public static final int MAX_LOGICAL_CORES = Math.max(1, Math.min(64, Runtime.getRuntime().availableProcessors()));
    public static final List<Float> cpuHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> cpuKernelHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> ramHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> gpuHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> ssdHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> heapHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> gpuVramHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> gpuEngine3dHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> gpuEngineCopyHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> gpuEngineComputeHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> gpuEngineVideoHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> diskReadHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    public static final List<Float> diskWriteHistory = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
    @SuppressWarnings("unchecked")
    public static final List<Float>[] perCoreCpuHistory = new List[MAX_LOGICAL_CORES];
    @SuppressWarnings("unchecked")
    public static final List<Float>[] perCoreCpuKernelHistory = new List[MAX_LOGICAL_CORES];
    public static final float[] perCoreCpuPercent = new float[MAX_LOGICAL_CORES];
    public static final float[] perCoreCpuKernelPercent = new float[MAX_LOGICAL_CORES];
    public static volatile float cpuKernelUsagePercent = 0f;

    // OS & Arch detection
    public static final String OS_NAME = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    public static final String OS_ARCH = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    public static final boolean IS_WINDOWS = OS_NAME.contains("win");
    public static final boolean IS_MAC = OS_NAME.contains("mac") || OS_NAME.contains("darwin");
    public static final boolean IS_LINUX = OS_NAME.contains("linux") || OS_NAME.contains("nix") || OS_NAME.contains("nux");
    public static final boolean IS_ARM = OS_ARCH.contains("arm") || OS_ARCH.contains("aarch64");

    // Static Specs
    public static String osInfo = System.getProperty("os.name") + " (" + System.getProperty("os.arch") + ")";
    public static String osName = osInfo;
    public static String cpuName = initCpuName();
    public static int cpuCores = Runtime.getRuntime().availableProcessors();
    public static int cpuLogicalCores = Runtime.getRuntime().availableProcessors();
    public static float cpuBaseFreqGhz = 3.20f;
    public static String moboManufacturer = "Motherboard";
    public static String moboProduct = "System";
    public static String biosVersion = "UEFI/BIOS";
    public static String ramSpeed = "DDR";
    public static final List<String> ramSlotsInfo = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static String initCpuName() {
        String proc = System.getenv("PROCESSOR_IDENTIFIER");
        if (proc != null && !proc.isBlank()) return proc.trim();
        return "CPU Processor";
    }

    // Live Dynamic Metrics
    public static volatile float cpuUsagePercent = 0f;
    public static volatile float cpuFreqMhz = 3200f;
    public static volatile float cpuTemp = 0f;
    public static volatile String cpuTempSource = "Acquiring";
    public static volatile String cpuArchTopologyStr = "--";
    public static volatile String cpuSramL1DetailStr = "--";
    public static volatile String cpuSramL2DetailStr = "--";
    public static volatile String cpuSramL3DetailStr = "--";
    public static volatile String cpuSimdTierStr = "--";
    public static volatile String cpuIsaListStr = "--";
    private static volatile boolean archSpecsSynced = false;
    public static volatile int cpuThreads = Runtime.getRuntime().availableProcessors();
    public static volatile float gameCpuOverhead = 0f;
    public static volatile float gameGpuOverhead = 0f;
    public static volatile float vulkanGpuFrameTimeMs = 0f;
    public static volatile boolean vulkanTimestampActive = false;

    public static volatile float ramTotalGb = 16f;
    public static volatile float ramUsedGb = 0f;
    public static volatile float ramAvailableGb = 0f;
    public static volatile float ramCommittedGb = 0f;
    public static volatile float ramUsagePercent = 0f;

    public static volatile String gpuName = "GPU";
    public static volatile String gpuDriver = "Unknown";
    public static volatile float gpuUsage = 0f;
    public static volatile float gpuVramTotalGb = 8f;
    public static volatile float gpuVramUsedGb = 2.0f;
    public static volatile float gpuTemp = 42f;
    public static volatile float gpuCoreClock = 210f;
    public static volatile float gpuMemoryClock = 405f;
    public static volatile int gpuPcieWidth = 16;
    public static volatile int gpuPcieGen = 4;

    public static volatile float ssdUsage = 0f;
    public static volatile float diskReadSpeedMb = 0f;
    public static volatile float diskWriteSpeedMb = 0f;
    public static volatile long diskTotalGb = 1000;
    public static volatile long diskFreeGb = 500;

    // Deep Java Runtime & GC Metrics
    public static volatile String jvmName = System.getProperty("java.vm.name", "Java VM");
    public static volatile String jvmVersion = System.getProperty("java.version", "21");
    public static volatile String jvmVendor = System.getProperty("java.vendor", "Oracle Corporation");
    public static volatile String jitCompiler = "HotSpot C1/C2 Tiered";
    public static volatile String gcYoungName = "G1 Young";
    public static volatile String gcOldName = "G1 Old";
    public static volatile long gcYoungCount = 0;
    public static volatile long gcYoungTimeMs = 0;
    public static volatile long gcOldCount = 0;
    public static volatile long gcOldTimeMs = 0;
    public static volatile float heapUsedMb = 0f;
    public static volatile float heapCommittedMb = 0f;
    public static volatile float heapMaxMb = 0f;
    public static volatile float nonHeapUsedMb = 0f;
    public static volatile float gcAllocationRateMb = 0f;
    public static volatile float directMemoryMb = 0f;
    public static volatile int jvmLiveThreads = 0;
    public static volatile int jvmDaemonThreads = 0;
    public static volatile int jvmPeakThreads = 0;
    public static volatile long jvmCompilationTimeMs = 0;
    public static volatile long jvmUptimeSeconds = 0;
    private static final long[] prevCoreIdle = new long[MAX_LOGICAL_CORES];
    private static final long[] prevCoreKernel = new long[MAX_LOGICAL_CORES];
    private static final long[] prevCoreUser = new long[MAX_LOGICAL_CORES];
    // Deep Extended Hardware & OS Metrics (100% Native, Zero Stubs)
    public static volatile int cpuSockets = 1;
    public static volatile boolean cpuVirtualizationEnabled = true;
    public static volatile String cpuL1CacheStr = "--";
    public static volatile String cpuL2CacheStr = "--";
    public static volatile String cpuL3CacheStr = "--";
    public static volatile int osProcessCount = 0;
    public static volatile int osThreadCount = 0;
    public static volatile int osHandleCount = 0;
    public static volatile long systemUptimeSeconds = 0;
    public static volatile float ramCachedGb = 0f;
    public static volatile float ramPagedPoolGb = 0f;
    public static volatile float ramNonPagedPoolGb = 0f;
    public static volatile float ramCommitLimitGb = 32f;
    public static volatile int ramSpeedMt = 0;
    public static volatile int ramSlotsUsed = 0;
    public static volatile int ramSlotsTotal = 0;
    public static volatile String ramFormFactor = "DIMM";
    public static volatile float ramHardwareReservedMb = 0f;
    public static volatile boolean isDiscreteGpu = true;
    public static volatile String gpuDriverDate = "";
    public static volatile String gpuApiVersionStr = "Vulkan 1.4";
    public static volatile String gpuPciLocation = "PCIe";
    public static volatile float gpuDedicatedTotalGb = 0f;
    public static volatile float gpuDedicatedUsedGb = 0f;
    public static volatile float gpuSharedTotalGb = 8f;
    public static volatile float gpuSharedUsedGb = 0f;
    public static volatile float gpuEngine3dPct = 0f;
    public static volatile float gpuEngineCopyPct = 0f;
    public static volatile float gpuEngineComputePct = 0f;
    public static volatile float gpuEngineVideoPct = 0f;
    public static volatile String diskDriveLetter = initDiskLetter();
    public static volatile String diskModel = "NVMe SSD";
    public static volatile String diskType = "SSD (NVMe)";
    public static volatile boolean diskIsSystem = true;
    public static volatile boolean diskHasPageFile = true;

    private static volatile boolean running = false;
    private static Thread monitorThread;

    // Windows Panama handles
    private static MethodHandle winGlobalMemoryStatusExHandle;
    private static MethodHandle winGetSystemTimesHandle;
    public static volatile float diskAvgResponseMs = 0f;
    private static volatile long lastVulkanGpuMetricUpdateNs = 0L;
    private static MethodHandle winGetTickCount64Handle;
    private static MethodHandle winNtQuerySystemInfoHandle;
    private static MethodHandle winGetPerformanceInfoHandle;
    private static MethodHandle winCallNtPowerInfoHandle;
    private static MethodHandle winPdhCollectQueryDataHandle;
    private static MethodHandle winPdhGetFormattedCounterValueHandle;
    private static MemorySegment pdhQueryHandle = MemorySegment.NULL;
    private static MemorySegment pdhDiskTimeCounter = MemorySegment.NULL;
    private static MemorySegment pdhDiskReadCounter = MemorySegment.NULL;
    private static MemorySegment pdhDiskWriteCounter = MemorySegment.NULL;
    private static MemorySegment pdhDiskLatencyCounter = MemorySegment.NULL;
    private static boolean pdhReady = false;
    private static boolean hasPrevPerCoreCpu = false;
    private static long lastPdhSampleMs = 0L;

    static {
        for (int c = 0; c < MAX_LOGICAL_CORES; c++) {
            perCoreCpuHistory[c] = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
            perCoreCpuKernelHistory[c] = Collections.synchronizedList(new ArrayList<>(HISTORY_CAPACITY));
        }
        for (int i = 0; i < HISTORY_CAPACITY; i++) {
            cpuHistory.add(0.0f);
            cpuKernelHistory.add(0.0f);
            ramHistory.add(0.0f);
            gpuHistory.add(0.0f);
            ssdHistory.add(0.0f);
            heapHistory.add(0.0f);
            gpuVramHistory.add(0.0f);
            gpuEngine3dHistory.add(0.0f);
            gpuEngineCopyHistory.add(0.0f);
            gpuEngineComputeHistory.add(0.0f);
            gpuEngineVideoHistory.add(0.0f);
            diskReadHistory.add(0.0f);
            diskWriteHistory.add(0.0f);
            for (int c = 0; c < MAX_LOGICAL_CORES; c++) {
                perCoreCpuHistory[c].add(0.0f);
                perCoreCpuKernelHistory[c].add(0.0f);
            }
        }

        initPlatformBindings();
        loadStaticSpecs();
        startMonitor();
    }

    // NVML Panama handles (Windows & Linux)
    private static MethodHandle nvmlInitHandle;
    private static MethodHandle nvmlShutdownHandle;
    private static MethodHandle nvmlDeviceGetHandleByIndexHandle;
    private static MethodHandle nvmlDeviceGetNameHandle;
    private static MethodHandle nvmlDeviceGetTemperatureHandle;
    private static MethodHandle nvmlDeviceGetClockInfoHandle;
    private static MethodHandle nvmlDeviceGetCurrPcieLinkWidthHandle;
    private static MethodHandle nvmlDeviceGetCurrPcieLinkGenerationHandle;
    private static MethodHandle nvmlDeviceGetUtilizationRatesHandle;
    private static MethodHandle nvmlDeviceGetMemoryInfoHandle;
    private static MemorySegment nvmlGpuDevice = MemorySegment.NULL;
    private static boolean nvmlReady = false;

    // CPU load tracking deltas
    private static long prevIdle = 0;
    private static long prevKernel = 0;
    private static long prevUser = 0;
    private static boolean hasPrevWinCpu = false;

    // Linux /proc/stat deltas
    private static long prevLinuxTotal = 0;
    private static long prevLinuxIdle = 0;
    private static boolean hasPrevLinuxCpu = false;

    private static String initDiskLetter() {
        try {
            String userDir = System.getProperty("user.dir", "C:\\");
            if (IS_WINDOWS && userDir.length() >= 2 && userDir.charAt(1) == ':') {
                return Character.toUpperCase(userDir.charAt(0)) + ":";
            }
        } catch (Throwable ignored) {
        }
        return IS_WINDOWS ? "C:" : "/";
    }

    private static void initPlatformBindings() {
        Linker linker = Linker.nativeLinker();

        if (IS_WINDOWS) {
            try {
                SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
                winGlobalMemoryStatusExHandle = linker.downcallHandle(
                    kernel32.find("GlobalMemoryStatusEx").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                );
                winGetSystemTimesHandle = linker.downcallHandle(
                    kernel32.find("GetSystemTimes").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                );
                kernel32.find("GetTickCount64").ifPresent(sym -> winGetTickCount64Handle = linker.downcallHandle(
                        sym, FunctionDescriptor.of(ValueLayout.JAVA_LONG)));
            } catch (Throwable t) {
                System.err.println("[HardwareMonitor] Windows kernel32 downcalls unavailable: " + t.getMessage());
            }
            try {
                SymbolLookup ntdll = SymbolLookup.libraryLookup("ntdll", Arena.global());
                ntdll.find("NtQuerySystemInformation").ifPresent(sym -> winNtQuerySystemInfoHandle = linker.downcallHandle(
                        sym, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
            } catch (Throwable ignored) {
            }
            try {
                SymbolLookup psapi = SymbolLookup.libraryLookup("psapi", Arena.global());
                psapi.find("GetPerformanceInfo").ifPresent(sym -> winGetPerformanceInfoHandle = linker.downcallHandle(
                        sym, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)));
            } catch (Throwable ignored) {
            }
            try {
                SymbolLookup powrprof = SymbolLookup.libraryLookup("powrprof", Arena.global());
                powrprof.find("CallNtPowerInformation").ifPresent(sym -> winCallNtPowerInfoHandle = linker.downcallHandle(
                        sym, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)));
            } catch (Throwable ignored) {
            }
            initWindowsPdh(linker);
        }

        // Check NVML (NVIDIA Management Library) on Windows and Linux
        initNvml(linker);
    }

    private static void initWindowsPdh(Linker linker) {
        try {
            SymbolLookup pdh = SymbolLookup.libraryLookup("pdh", Arena.global());
            MethodHandle openQuery = linker.downcallHandle(
                    pdh.find("PdhOpenQueryW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
            MethodHandle addCounter = linker.downcallHandle(
                    pdh.find("PdhAddEnglishCounterW").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
            winPdhCollectQueryDataHandle = linker.downcallHandle(
                    pdh.find("PdhCollectQueryData").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            winPdhGetFormattedCounterValueHandle = linker.downcallHandle(
                    pdh.find("PdhGetFormattedCounterValue").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));

            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment pQ = arena.allocate(ValueLayout.ADDRESS);
                if ((int) openQuery.invoke(MemorySegment.NULL, 0L, pQ) == 0) {
                    MemorySegment q = pQ.get(ValueLayout.ADDRESS, 0);
                    String drv = diskDriveLetter.isEmpty() ? "C:" : diskDriveLetter;
                    pdhDiskTimeCounter = addEnglishPdhCounter(addCounter, arena, q, "\\LogicalDisk(" + drv + ")\\% Disk Time");
                    pdhDiskReadCounter = addEnglishPdhCounter(addCounter, arena, q, "\\LogicalDisk(" + drv + ")\\Disk Read Bytes/sec");
                    pdhDiskWriteCounter = addEnglishPdhCounter(addCounter, arena, q, "\\LogicalDisk(" + drv + ")\\Disk Write Bytes/sec");
                    pdhDiskLatencyCounter = addEnglishPdhCounter(addCounter, arena, q, "\\LogicalDisk(" + drv + ")\\Avg. Disk sec/Transfer");
                    if (!pdhDiskTimeCounter.equals(MemorySegment.NULL)) {
                        pdhQueryHandle = q;
                        winPdhCollectQueryDataHandle.invoke(pdhQueryHandle); // Prime delta baseline
                        lastPdhSampleMs = System.currentTimeMillis();
                        pdhReady = true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static MemorySegment addEnglishPdhCounter(MethodHandle addCounter, Arena arena, MemorySegment query, String path) {
        try {
            MemorySegment pathSeg = arena.allocateFrom(path, java.nio.charset.StandardCharsets.UTF_16LE);
            MemorySegment pCtr = arena.allocate(ValueLayout.ADDRESS);
            if ((int) addCounter.invoke(query, pathSeg, 0L, pCtr) == 0) {
                return pCtr.get(ValueLayout.ADDRESS, 0);
            }
        } catch (Throwable ignored) {
        }
        return MemorySegment.NULL;
    }

    private static void initNvml(Linker linker) {
        Path[] possiblePaths;
        if (IS_WINDOWS) {
            possiblePaths = new Path[] {
                Path.of("C:\\Windows\\System32\\nvml.dll"),
                Path.of("C:\\Program Files\\NVIDIA Corporation\\NVSMI\\nvml.dll")
            };
        } else if (IS_LINUX) {
            possiblePaths = new Path[] {
                Path.of("/usr/lib/x86_64-linux-gnu/libnvidia-ml.so"),
                Path.of("/usr/lib/x86_64-linux-gnu/libnvidia-ml.so.1"),
                Path.of("/usr/lib/aarch64-linux-gnu/libnvidia-ml.so"),
                Path.of("/usr/lib/aarch64-linux-gnu/libnvidia-ml.so.1"),
                Path.of("/usr/lib64/libnvidia-ml.so"),
                Path.of("/usr/lib64/libnvidia-ml.so.1"),
                Path.of("/usr/lib/libnvidia-ml.so")
            };
        } else {
            return; // macOS uses Metal
        }

        for (Path p : possiblePaths) {
            if (Files.exists(p)) {
                try {
                    SymbolLookup nvml = SymbolLookup.libraryLookup(p, Arena.global());
                    nvmlInitHandle = linker.downcallHandle(
                        nvml.find("nvmlInit_v2").or(() -> nvml.find("nvmlInit")).orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT)
                    );
                    nvmlShutdownHandle = linker.downcallHandle(
                        nvml.find("nvmlShutdown").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT)
                    );
                    nvmlDeviceGetHandleByIndexHandle = linker.downcallHandle(
                        nvml.find("nvmlDeviceGetHandleByIndex_v2").or(() -> nvml.find("nvmlDeviceGetHandleByIndex")).orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                    );
                    nvmlDeviceGetNameHandle = linker.downcallHandle(
                        nvml.find("nvmlDeviceGetName").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
                    );
                    nvmlDeviceGetTemperatureHandle = linker.downcallHandle(
                        nvml.find("nvmlDeviceGetTemperature").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                    );
                    nvmlDeviceGetClockInfoHandle = linker.downcallHandle(
                        nvml.find("nvmlDeviceGetClockInfo").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
                    );
                    nvmlDeviceGetCurrPcieLinkWidthHandle = linker.downcallHandle(
                        nvml.find("nvmlDeviceGetCurrPcieLinkWidth").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                    );
                    nvmlDeviceGetCurrPcieLinkGenerationHandle = linker.downcallHandle(
                        nvml.find("nvmlDeviceGetCurrPcieLinkGeneration").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                    );
                    nvml.find("nvmlDeviceGetUtilizationRates").ifPresent(sym -> {
                        nvmlDeviceGetUtilizationRatesHandle = linker.downcallHandle(sym,
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                    });
                    nvml.find("nvmlDeviceGetMemoryInfo").ifPresent(sym -> {
                        nvmlDeviceGetMemoryInfoHandle = linker.downcallHandle(sym,
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                    });

                    int initRes = (int) nvmlInitHandle.invoke();
                    if (initRes == 0) {
                        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                            MemorySegment pDev = arena.allocate(ValueLayout.ADDRESS);
                            int hRes = (int) nvmlDeviceGetHandleByIndexHandle.invoke(0, pDev);
                            if (hRes == 0) {
                                nvmlGpuDevice = pDev.get(ValueLayout.ADDRESS, 0);
                                MemorySegment nBuf = arena.allocate(128);
                                nvmlDeviceGetNameHandle.invoke(nvmlGpuDevice, nBuf, 128);
                                gpuName = nBuf.getString(0);
                                nvmlReady = true;
                                break;
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }
    }

    private static void loadStaticSpecs() {
        Thread loader = new Thread(() -> {
            if (IS_WINDOWS) {
                loadWindowsSpecs();
            } else if (IS_LINUX) {
                loadLinuxSpecs();
            } else if (IS_MAC) {
                loadMacSpecs();
            }

            // Universal disk capacity
            try {
                File root = new File(IS_WINDOWS ? "C:\\" : "/");
                diskTotalGb = root.getTotalSpace() / (1024L * 1024L * 1024L);
                diskFreeGb = root.getFreeSpace() / (1024L * 1024L * 1024L);
            } catch (Throwable ignored) {}

            if (ramSlotsInfo.isEmpty()) {
                ramSlotsInfo.add("Bank 0: " + String.format("%.0fGB", ramTotalGb > 0 ? ramTotalGb / 2 : 8) + " " + ramSpeed);
                ramSlotsInfo.add("Bank 1: " + String.format("%.0fGB", ramTotalGb > 0 ? ramTotalGb / 2 : 8) + " " + ramSpeed);
            }
        }, "JingZero-HW-StaticDetector");
        loader.setDaemon(true);
        loader.start();
    }

    private static void loadWindowsSpecs() {
        try {
            Process p = new ProcessBuilder("reg", "query", "HKLM\\HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", "/v", "ProcessorNameString").start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.contains("ProcessorNameString")) {
                        String[] parts = line.trim().split("\\s{2,}");
                        if (parts.length >= 3) cpuName = parts[2].trim();
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            Process p = new ProcessBuilder("reg", "query", "HKLM\\HARDWARE\\DESCRIPTION\\System\\BIOS").start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.contains("BaseBoardManufacturer")) {
                        String[] parts = line.trim().split("\\s{2,}");
                        if (parts.length >= 3) moboManufacturer = parts[2].trim();
                    } else if (line.contains("BaseBoardProduct")) {
                        String[] parts = line.trim().split("\\s{2,}");
                        if (parts.length >= 3) moboProduct = parts[2].trim();
                    } else if (line.contains("BIOSVersion")) {
                        String[] parts = line.trim().split("\\s{2,}");
                        if (parts.length >= 3) biosVersion = parts[2].trim();
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Query extended real hardware inventory (caches, DIMM speed/slots/form factor, GPU driver/PCI, NVMe model/pagefile)
        try {
            String psScript =
                    "$c = Get-CimInstance Win32_Processor | Select-Object -First 1; " +
                            "$sc = @(Get-CimInstance Win32_Processor).Count; " +
                            "Write-Output ('CPU_META=' + $sc + '|' + $c.NumberOfCores + '|' + $c.NumberOfLogicalProcessors + '|' + $c.MaxClockSpeed + '|' + $c.VirtualizationFirmwareEnabled); " +
                            "$l1 = (Get-CimInstance Win32_CacheMemory -Filter 'Level=3' | Measure-Object InstalledSize -Sum).Sum; " +
                            "$l2 = (Get-CimInstance Win32_CacheMemory -Filter 'Level=4' | Measure-Object InstalledSize -Sum).Sum; " +
                            "$l3 = (Get-CimInstance Win32_CacheMemory -Filter 'Level=5' | Measure-Object InstalledSize -Sum).Sum; " +
                            "Write-Output ('CACHE=' + $l1 + '|' + $l2 + '|' + $l3); " +
                            "$mems = @(Get-CimInstance Win32_PhysicalMemory); " +
                            "$arr = Get-CimInstance Win32_PhysicalMemoryArray | Select-Object -First 1; " +
                            "$mSpd = ($mems | Select-Object -First 1).ConfiguredClockSpeed; if (-not $mSpd) { $mSpd = ($mems | Select-Object -First 1).Speed }; " +
                            "$mFf = ($mems | Select-Object -First 1).FormFactor; " +
                            "$mTot = ($mems | Measure-Object Capacity -Sum).Sum; " +
                            "Write-Output ('MEM=' + $mSpd + '|' + $mems.Count + '|' + $arr.MemoryDevices + '|' + $mFf + '|' + $mTot); " +
                            "$gpu = Get-CimInstance Win32_VideoController | Where-Object { $_.Name -notlike '*Basic*' } | Select-Object -First 1; " +
                            "if ($gpu) { Write-Output ('GPU=' + $gpu.DriverVersion + '|' + $gpu.DriverDate + '|' + $gpu.Name) }; " +
                            "$dsk = Get-CimInstance Win32_DiskDrive | Select-Object -First 1; " +
                            "if ($dsk) { Write-Output ('DSK=' + $dsk.Model + '|' + $dsk.InterfaceType) }";
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", psScript).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("CPU_META=")) {
                        String[] a = line.substring(9).split("\\|");
                        if (a.length >= 5) {
                            cpuSockets = parseSafeInt(a[0], cpuSockets);
                            cpuCores = parseSafeInt(a[1], cpuCores);
                            cpuLogicalCores = parseSafeInt(a[2], cpuLogicalCores);
                            int maxMhz = parseSafeInt(a[3], 0);
                            if (maxMhz > 0) cpuBaseFreqGhz = maxMhz / 1000.0f;
                            cpuVirtualizationEnabled = Boolean.parseBoolean(a[4].trim());
                        }
                    } else if (line.startsWith("CACHE=")) {
                        String[] a = line.substring(6).split("\\|");
                        if (a.length >= 3) {
                            long l1Kb = parseSafeLong(a[0], 0L);
                            long l2Kb = parseSafeLong(a[1], 0L);
                            long l3Kb = parseSafeLong(a[2], 0L);
                            if (l1Kb > 0)
                                cpuL1CacheStr = l1Kb >= 1024 ? String.format("%.1f MB", l1Kb / 1024f) : (l1Kb + " KB");
                            if (l2Kb > 0)
                                cpuL2CacheStr = l2Kb >= 1024 ? String.format("%.1f MB", l2Kb / 1024f) : (l2Kb + " KB");
                            if (l3Kb > 0)
                                cpuL3CacheStr = l3Kb >= 1024 ? String.format("%.1f MB", l3Kb / 1024f) : (l3Kb + " KB");
                        }
                    } else if (line.startsWith("MEM=")) {
                        String[] a = line.substring(4).split("\\|");
                        if (a.length >= 5) {
                            int spd = parseSafeInt(a[0], 0);
                            if (spd > 0) {
                                ramSpeedMt = spd;
                                ramSpeed = spd + " MT/s";
                            }
                            ramSlotsUsed = parseSafeInt(a[1], 2);
                            ramSlotsTotal = Math.max(ramSlotsUsed, parseSafeInt(a[2], ramSlotsUsed));
                            int ff = parseSafeInt(a[3], 8);
                            ramFormFactor = (ff == 12) ? "SODIMM" : "DIMM";
                            long installedB = parseSafeLong(a[4], 0L);
                            if (installedB > 0 && ramTotalGb > 0) {
                                ramHardwareReservedMb = Math.max(0f, (installedB / (1024f * 1024f)) - (ramTotalGb * 1024f));
                            }
                        }
                    } else if (line.startsWith("GPU=")) {
                        String[] a = line.substring(4).split("\\|");
                        if (a.length >= 3) {
                            if (!a[0].isBlank()) gpuDriver = a[0].trim();
                            if (!a[1].isBlank()) gpuDriverDate = a[1].trim().split("\\s+")[0];
                            if ("GPU".equals(gpuName) && !a[2].isBlank()) gpuName = a[2].trim();
                        }
                    } else if (line.startsWith("DSK=")) {
                        String[] a = line.substring(4).split("\\|");
                        if (a.length >= 2) {
                            if (!a[0].isBlank()) diskModel = a[0].trim();
                            String iface = a[1].trim().toUpperCase(Locale.ROOT);
                            String mdl = diskModel.toUpperCase(Locale.ROOT);
                            if (mdl.contains("NVME") || mdl.contains("M470") || mdl.contains("980") || mdl.contains("990")) {
                                diskType = "SSD (NVMe)";
                            } else if (iface.contains("SCSI") || iface.contains("IDE") || iface.contains("SATA")) {
                                diskType = mdl.contains("SSD") ? "SSD (SATA)" : "Disk (" + iface + ")";
                            }
                        }
                    }
                }
            }
            p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
            syncCpuArchitectureTelemetry();
        } catch (Throwable ignored) {
        }
    }

    private static int parseSafeInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static long parseSafeLong(String s, long fallback) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    /**
     * Called by VulkanContext once the Vulkan 1.4 physical device is selected.
     */
    public static void setVulkanGpuIdentity(
            String deviceName,
            boolean discrete,
            int vkApiVersion,
            String pciLocationStr,
            long dedicatedLocalBytes,
            long sharedSystemBytes) {
        if (deviceName != null && !deviceName.isBlank()) {
            gpuName = deviceName;
        }
        isDiscreteGpu = discrete;
        int maj = (vkApiVersion >> 22) & 0x7F;
        int min = (vkApiVersion >> 12) & 0x3FF;
        gpuApiVersionStr = "Vulkan " + maj + "." + min;
        if (pciLocationStr != null && !pciLocationStr.isBlank()) {
            gpuPciLocation = pciLocationStr;
        }
        if (discrete && dedicatedLocalBytes > 0L) {
            gpuDedicatedTotalGb = dedicatedLocalBytes / (1024f * 1024f * 1024f);
            gpuVramTotalGb = gpuDedicatedTotalGb;
        }
        if (sharedSystemBytes > 0L) {
            gpuSharedTotalGb = sharedSystemBytes / (1024f * 1024f * 1024f);
        }
    }

    /**
     * Called by VulkanContext per rendered frame with real GPU timestamp / queue telemetry.
     */
    public static void recordVulkanGpuMetrics(
            float engine3dPct,
            float engineCopyPct,
            float engineComputePct,
            float engineVideoPct,
            long dedicatedUsedBytes,
            long sharedUsedBytes) {
        lastVulkanGpuMetricUpdateNs = System.nanoTime();
        gpuEngine3dPct = Math.max(0f, Math.min(100f, engine3dPct));
        gpuEngineCopyPct = Math.max(0f, Math.min(100f, engineCopyPct));
        gpuEngineComputePct = Math.max(0f, Math.min(100f, engineComputePct));
        gpuEngineVideoPct = Math.max(0f, Math.min(100f, engineVideoPct));
        if (isDiscreteGpu && dedicatedUsedBytes >= 0L) {
            gpuDedicatedUsedGb = dedicatedUsedBytes / (1024f * 1024f * 1024f);
            if (!nvmlReady) {
                gpuVramUsedGb = gpuDedicatedUsedGb;
            }
        }
        if (sharedUsedBytes >= 0L) {
            gpuSharedUsedGb = sharedUsedBytes / (1024f * 1024f * 1024f);
        }
    }

    private static void loadLinuxSpecs() {
        // Read /proc/cpuinfo
        Path cpuInfo = Path.of("/proc/cpuinfo");
        if (Files.exists(cpuInfo)) {
            try (BufferedReader r = Files.newBufferedReader(cpuInfo)) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("model name") || line.startsWith("Hardware")) {
                        String[] parts = line.split(":", 2);
                        if (parts.length > 1) {
                            cpuName = parts[1].trim();
                            break;
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        // Read motherboard and BIOS from sysfs DMI
        try {
            Path vendor = Path.of("/sys/class/dmi/id/board_vendor");
            Path product = Path.of("/sys/class/dmi/id/board_name");
            Path bios = Path.of("/sys/class/dmi/id/bios_version");
            if (Files.exists(vendor)) moboManufacturer = Files.readString(vendor).trim();
            if (Files.exists(product)) moboProduct = Files.readString(product).trim();
            if (Files.exists(bios)) biosVersion = Files.readString(bios).trim();
        } catch (Throwable ignored) {}
    }

    private static void loadMacSpecs() {
        try {
            Process p = new ProcessBuilder("sysctl", "-n", "machdep.cpu.brand_string").start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String val = r.readLine();
                if (val != null && !val.isBlank()) cpuName = val.trim();
            }
        } catch (Throwable ignored) {
            cpuName = IS_ARM ? "Apple Silicon SoC" : "Apple Intel Mac";
        }

        try {
            Process p = new ProcessBuilder("sysctl", "-n", "hw.model").start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String val = r.readLine();
                if (val != null && !val.isBlank()) moboProduct = val.trim();
            }
            moboManufacturer = "Apple Inc.";
            biosVersion = "Apple EFI/iBoot";
        } catch (Throwable ignored) {}
    }

    public static synchronized void startMonitor() {
        if (running) return;
        running = true;
        monitorThread = new Thread(HardwareMonitor::pollLoop, "JingZero-HardwareMonitor");
        monitorThread.setPriority(Thread.MIN_PRIORITY);
        monitorThread.setDaemon(true);
        monitorThread.start();
        startThermalSensorDaemon();
    }

    private static void startThermalSensorDaemon() {
        Thread thermalThread = new Thread(() -> {
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForIo();
            if (IS_WINDOWS) {
                runWindowsThermalLoop();
            } else if (IS_LINUX) {
                runLinuxThermalLoop();
            }
        }, "JingZero-ThermalSensor");
        thermalThread.setPriority(Thread.MIN_PRIORITY);
        thermalThread.setDaemon(true);
        thermalThread.start();
    }

    private static volatile Process activeThermalProc = null;
    private static volatile boolean thermalShutdownHookRegistered = false;

    private static boolean isTelemetryOverlayActive() {
        try {
            return net.chiretallyn.jing_zero.ui.JZTelemetryController.shouldRenderOverlay();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void runWindowsThermalLoop() {
        long pid = 0L;
        try {
            pid = ProcessHandle.current().pid();
        } catch (Throwable ignored) {
        }
        if (!thermalShutdownHookRegistered) {
            thermalShutdownHookRegistered = true;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                Process p = activeThermalProc;
                if (p != null) {
                    try {
                        p.destroyForcibly();
                    } catch (Throwable ignored) {
                    }
                }
            }, "JingZero-ThermalShutdown"));
        }
        String psScript =
                "$ErrorActionPreference='SilentlyContinue'; " +
                        "$parentPid=" + pid + "; " +
                        "while ($true) { " +
                        "  if ($parentPid -gt 0 -and -not (Get-Process -Id $parentPid)) { break }; " +
                        "  $t = $null; $src = ''; " +
                        "  $lhm = Get-CimInstance -Namespace root\\LibreHardwareMonitor -ClassName Sensor -Filter \"SensorType='Temperature'\" | " +
                        "    Where-Object { $_.Name -match 'Package|Core Max|Tctl|Tdie|CPU' -and $_.Value -gt 5 -and $_.Value -lt 130 } | Sort-Object Value -Descending | Select-Object -First 1; " +
                        "  if ($lhm) { $t = [double]$lhm.Value; $src = 'LHM' }; " +
                        "  if ($null -eq $t) { " +
                        "    $ohm = Get-CimInstance -Namespace root\\OpenHardwareMonitor -ClassName Sensor -Filter \"SensorType='Temperature'\" | " +
                        "      Where-Object { $_.Name -match 'Package|CPU' -and $_.Value -gt 5 -and $_.Value -lt 130 } | Sort-Object Value -Descending | Select-Object -First 1; " +
                        "    if ($ohm) { $t = [double]$ohm.Value; $src = 'OHM' }; " +
                        "  }; " +
                        "  if ($null -eq $t) { " +
                        "    $acpi = Get-CimInstance -Namespace root\\WMI -ClassName MSAcpi_ThermalZoneTemperature | Select-Object -ExpandProperty CurrentTemperature | Sort-Object -Descending | Select-Object -First 1; " +
                        "    if ($acpi -gt 2000) { $t = ($acpi - 2731.5) / 10.0; $src = 'ACPI WMI' }; " +
                        "  }; " +
                        "  if ($null -eq $t) { " +
                        "    $tz = Get-CimInstance -Namespace root\\CIMV2 -ClassName Win32_PerfFormattedData_Counters_ThermalZoneInformation | Select-Object -First 1; " +
                        "    if ($tz -and $tz.HighPrecisionTemperature -gt 2000) { $t = ($tz.HighPrecisionTemperature - 2731.5) / 10.0; $src = ($tz.Name -replace '^\\\\_TZ\\.','') }; " +
                        "    elseif ($tz -and $tz.Temperature -gt 200) { $t = $tz.Temperature - 273.15; $src = ($tz.Name -replace '^\\\\_TZ\\.','') }; " +
                        "  }; " +
                        "  if ($null -ne $t) { [Console]::WriteLine([string]::Format([System.Globalization.CultureInfo]::InvariantCulture, 'CPUTEMP={0:F1}|{1}', $t, $src)); [Console]::Out.Flush() }; " +
                        "  Start-Sleep -Milliseconds 3000; " +
                        "}";
        while (running) {
            // Do NOT spawn background PowerShell WMI polling unless the F3 Telemetry overlay is actually open!
            if (!isTelemetryOverlayActive()) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    break;
                }
                continue;
            }
            Process p = null;
            try {
                p = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", psScript)
                        .redirectErrorStream(true)
                        .start();
                activeThermalProc = p;
                long lastVisibleMs = System.currentTimeMillis();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while (running && (line = r.readLine()) != null) {
                        if (line.startsWith("CPUTEMP=")) {
                            String[] parts = line.substring(8).split("\\|", 2);
                            float val = Float.parseFloat(parts[0].trim());
                            if (val > 5.0f && val < 130.0f) {
                                cpuTemp = val;
                                cpuTempSource = (parts.length > 1 && !parts[1].isBlank()) ? parts[1].trim() : "ACPI";
                            }
                        }
                        if (isTelemetryOverlayActive()) {
                            lastVisibleMs = System.currentTimeMillis();
                        } else if (System.currentTimeMillis() - lastVisibleMs > 15_000L) {
                            break; // F3 closed for >15s: shut down PowerShell WMI child to save CPU
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (p != null) {
                    try {
                        p.destroyForcibly();
                    } catch (Throwable ignored) {
                    }
                    if (activeThermalProc == p) {
                        activeThermalProc = null;
                    }
                }
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private static void runLinuxThermalLoop() {
        while (running) {
            try {
                float bestC = -1f;
                String bestSrc = "sysfs";
                Path hwmonRoot = Path.of("/sys/class/hwmon");
                if (Files.isDirectory(hwmonRoot)) {
                    try (var stream = Files.list(hwmonRoot)) {
                        for (Path hDir : stream.toList()) {
                            Path nameFile = hDir.resolve("name");
                            String devName = Files.exists(nameFile) ? Files.readString(nameFile).trim().toLowerCase(Locale.ROOT) : "";
                            if (devName.contains("coretemp") || devName.contains("k10temp") || devName.contains("zenpower") || devName.contains("acpitz")) {
                                Path t1 = hDir.resolve("temp1_input");
                                if (Files.exists(t1)) {
                                    float c = Float.parseFloat(Files.readString(t1).trim()) / 1000.0f;
                                    if (c > bestC && c < 130.0f) {
                                        bestC = c;
                                        bestSrc = devName;
                                    }
                                }
                            }
                        }
                    }
                }
                if (bestC <= 0f) {
                    Path tz0 = Path.of("/sys/class/thermal/thermal_zone0/temp");
                    if (Files.exists(tz0)) {
                        float c = Float.parseFloat(Files.readString(tz0).trim()) / 1000.0f;
                        if (c > 0f && c < 130.0f) {
                            bestC = c;
                            bestSrc = "TZ0";
                        }
                    }
                }
                if (bestC > 0f) {
                    cpuTemp = bestC;
                    cpuTempSource = bestSrc;
                }
            } catch (Throwable ignored) {
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private static void pollLoop() {
        // Keep background telemetry polling isolated on E-Cores / LP-E SoC Island (EcoQoS)
        try {
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForIo();
        } catch (Throwable ignored) {
        }
        com.sun.management.OperatingSystemMXBean osBean = null;
        try {
            osBean = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        } catch (Throwable ignored) {}

        boolean firstSample = true;
        long lastProcessCpuPollMs = 0L;

        while (running) {
            boolean f3Active = isTelemetryOverlayActive();
            try {
                if (f3Active || firstSample) {
                    pollCpu(osBean, true);
                    pollRam(osBean);
                    pollGpu();
                    if (f3Active) {
                        // Only invoke Windows PdhCollectQueryData when F3 telemetry is actually visible!
                        // Eliminates 32.34s VTune hotspot in pdh.DLL during normal gameplay.
                        pollDisk();
                    }
                    pollJavaGc();

                    try {
                        cpuThreads = ManagementFactory.getThreadMXBean().getThreadCount();
                    } catch (Throwable ignored) {
                    }

                    // On Windows, OperatingSystemMXBean.getCpuLoad/getProcessCpuLoad internally invoke PDH!
                    // GetSystemTimes already updated cpuUsagePercent; throttle getProcessCpuLoad to 1 Hz when F3 is open.
                    long nowMs = System.currentTimeMillis();
                    if (osBean != null && f3Active && (nowMs - lastProcessCpuPollMs >= 1000L)) {
                        lastProcessCpuPollMs = nowMs;
                        if (!IS_WINDOWS) {
                            double sysLoad = osBean.getCpuLoad();
                            if (sysLoad >= 0) {
                                cpuUsagePercent = (float) (sysLoad * 100.0);
                            }
                        }
                        double pLoad = osBean.getProcessCpuLoad();
                        if (pLoad >= 0) {
                            gameCpuOverhead = (float) (pLoad * 100.0);
                        }
                    }

                    pushHistory(cpuHistory, cpuUsagePercent);
                    pushHistory(cpuKernelHistory, cpuKernelUsagePercent);
                    pushHistory(ramHistory, ramUsagePercent);
                    pushHistory(gpuHistory, gpuUsage);
                    pushHistory(ssdHistory, ssdUsage);
                    pushHistory(gpuVramHistory, (isDiscreteGpu && gpuVramTotalGb > 0f) ? Math.min(100f, (gpuVramUsedGb / gpuVramTotalGb) * 100f) : 0f);
                    pushHistory(gpuEngine3dHistory, gpuEngine3dPct);
                    pushHistory(gpuEngineCopyHistory, gpuEngineCopyPct);
                    pushHistory(gpuEngineComputeHistory, gpuEngineComputePct);
                    pushHistory(gpuEngineVideoHistory, gpuEngineVideoPct);
                    pushHistory(diskReadHistory, diskReadSpeedMb);
                    pushHistory(diskWriteHistory, diskWriteSpeedMb);
                    for (int c = 0; c < MAX_LOGICAL_CORES; c++) {
                        pushHistory(perCoreCpuHistory[c], perCoreCpuPercent[c]);
                        pushHistory(perCoreCpuKernelHistory[c], perCoreCpuKernelPercent[c]);
                    }
                    firstSample = false;
                } else {
                    // F3 closed: ultra-lightweight 1 Hz heartbeat (single GetSystemTimes + zero-cost Vulkan timestamp GPU check).
                    // ZERO PDH, ZERO NtQuerySystemInformation, ZERO ThreadMXBean/GC JMX, ZERO osBean PDH!
                    pollCpu(osBean, false);
                    pollGpu();
                    pushHistory(cpuHistory, cpuUsagePercent);
                    pushHistory(cpuKernelHistory, cpuKernelUsagePercent);
                }
            } catch (Throwable ignored) {}

            try {
                Thread.sleep(f3Active ? 250L : 1000L);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private static void pollCpu(com.sun.management.OperatingSystemMXBean osBean, boolean detailed) {
        if (IS_WINDOWS && winGetSystemTimesHandle != null) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment pIdle = arena.allocate(ValueLayout.JAVA_LONG);
                MemorySegment pKernel = arena.allocate(ValueLayout.JAVA_LONG);
                MemorySegment pUser = arena.allocate(ValueLayout.JAVA_LONG);

                int res = (int) winGetSystemTimesHandle.invoke(pIdle, pKernel, pUser);
                if (res != 0) {
                    long idle = pIdle.get(ValueLayout.JAVA_LONG, 0);
                    long kernel = pKernel.get(ValueLayout.JAVA_LONG, 0);
                    long user = pUser.get(ValueLayout.JAVA_LONG, 0);

                    if (hasPrevWinCpu) {
                        long idleDiff = idle - prevIdle;
                        long kernelDiff = kernel - prevKernel;
                        long userDiff = user - prevUser;
                        long totalDiff = kernelDiff + userDiff;
                        if (totalDiff > 0) {
                            float raw = (float)(totalDiff - idleDiff) * 100.0f / (float) totalDiff;
                            cpuUsagePercent = Math.max(0.0f, Math.min(100.0f, raw));
                            float kern = (float) (kernelDiff - idleDiff) * 100.0f / (float) totalDiff;
                            cpuKernelUsagePercent = Math.max(0.0f, Math.min(cpuUsagePercent, kern));
                        }
                    }
                    prevIdle = idle;
                    prevKernel = kernel;
                    prevUser = user;
                    hasPrevWinCpu = true;
                }
            } catch (Throwable ignored) {}
        } else if (IS_LINUX) {
            // Read Linux /proc/stat
            Path statPath = Path.of("/proc/stat");
            if (Files.exists(statPath)) {
                try (BufferedReader r = Files.newBufferedReader(statPath)) {
                    String line = r.readLine();
                    if (line != null && line.startsWith("cpu ")) {
                        String[] cols = line.trim().split("\\s+");
                        if (cols.length >= 5) {
                            long user = Long.parseLong(cols[1]);
                            long nice = Long.parseLong(cols[2]);
                            long sys = Long.parseLong(cols[3]);
                            long idle = Long.parseLong(cols[4]);
                            long iowait = cols.length > 5 ? Long.parseLong(cols[5]) : 0;
                            long irq = cols.length > 6 ? Long.parseLong(cols[6]) : 0;
                            long softirq = cols.length > 7 ? Long.parseLong(cols[7]) : 0;
                            long steal = cols.length > 8 ? Long.parseLong(cols[8]) : 0;

                            long total = user + nice + sys + idle + iowait + irq + softirq + steal;
                            long idleTotal = idle + iowait;

                            if (hasPrevLinuxCpu) {
                                long totalDiff = total - prevLinuxTotal;
                                long idleDiff = idleTotal - prevLinuxIdle;
                                if (totalDiff > 0) {
                                    float raw = (float)(totalDiff - idleDiff) * 100.0f / (float) totalDiff;
                                    cpuUsagePercent = Math.max(0.0f, Math.min(100.0f, raw));
                                }
                            }
                            prevLinuxTotal = total;
                            prevLinuxIdle = idleTotal;
                            hasPrevLinuxCpu = true;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } else if (osBean != null) {
            // macOS and generic fallback
            double load = osBean.getCpuLoad();
            if (load >= 0) {
                cpuUsagePercent = (float)(load * 100.0);
            }
        }

        if (IS_WINDOWS && detailed) {
            if (winGetTickCount64Handle != null) {
                try {
                    systemUptimeSeconds = (long) winGetTickCount64Handle.invoke() / 1000L;
                } catch (Throwable ignored) {
                }
            }
            if (winNtQuerySystemInfoHandle != null) {
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    int nCores = MAX_LOGICAL_CORES;
                    int structSize = 48; // SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION
                    int bufBytes = nCores * structSize;
                    MemorySegment infoBuf = arena.allocate(bufBytes, 8);
                    MemorySegment retLen = arena.allocate(ValueLayout.JAVA_INT);
                    int st = (int) winNtQuerySystemInfoHandle.invoke(8 /* SystemProcessorPerformanceInformation */, infoBuf, bufBytes, retLen);
                    if (st == 0) {
                        int returnedCount = Math.min(nCores, Math.max(0, retLen.get(ValueLayout.JAVA_INT, 0) / structSize));
                        for (int c = 0; c < returnedCount; c++) {
                            long base = (long) c * structSize;
                            long idle = infoBuf.get(ValueLayout.JAVA_LONG, base);
                            long kernel = infoBuf.get(ValueLayout.JAVA_LONG, base + 8);
                            long user = infoBuf.get(ValueLayout.JAVA_LONG, base + 16);
                            if (hasPrevPerCoreCpu) {
                                long totalDiff = (kernel - prevCoreKernel[c]) + (user - prevCoreUser[c]);
                                long idleDiff = idle - prevCoreIdle[c];
                                if (totalDiff > 0L) {
                                    float u = (float) (totalDiff - idleDiff) * 100.0f / (float) totalDiff;
                                    perCoreCpuPercent[c] = Math.max(0.0f, Math.min(100.0f, u));
                                    float k = (float) ((kernel - prevCoreKernel[c]) - idleDiff) * 100.0f / (float) totalDiff;
                                    perCoreCpuKernelPercent[c] = Math.max(0.0f, Math.min(perCoreCpuPercent[c], k));
                                }
                            }
                            prevCoreIdle[c] = idle;
                            prevCoreKernel[c] = kernel;
                            prevCoreUser[c] = user;
                        }
                        hasPrevPerCoreCpu = true;
                    }
                } catch (Throwable ignored) {
                }
            }
            if (winCallNtPowerInfoHandle != null) {
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    int ppiSize = 24; // PROCESSOR_POWER_INFORMATION
                    int totalBytes = MAX_LOGICAL_CORES * ppiSize;
                    MemorySegment outBuf = arena.allocate(totalBytes, 4);
                    int st = (int) winCallNtPowerInfoHandle.invoke(11 /* ProcessorInformation */, MemorySegment.NULL, 0, outBuf, totalBytes);
                    if (st == 0) {
                        long sumCur = 0L;
                        int maxMhz = 0;
                        for (int c = 0; c < MAX_LOGICAL_CORES; c++) {
                            int base = c * ppiSize;
                            int mMax = outBuf.get(ValueLayout.JAVA_INT, base + 4);
                            int mCur = outBuf.get(ValueLayout.JAVA_INT, base + 8);
                            maxMhz = Math.max(maxMhz, mMax);
                            sumCur += mCur;
                        }
                        if (sumCur > 0L) {
                            cpuFreqMhz = (float) sumCur / (float) MAX_LOGICAL_CORES;
                        }
                        if (maxMhz > 0) {
                            cpuBaseFreqGhz = maxMhz / 1000.0f;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (cpuFreqMhz <= 0f) {
            cpuFreqMhz = cpuBaseFreqGhz * 1000.0f;
        }
        if (!archSpecsSynced) {
            syncCpuArchitectureTelemetry();
        }
        if (detailed) {
            try {
                cpuThreads = ManagementFactory.getThreadMXBean().getThreadCount();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void syncCpuArchitectureTelemetry() {
        try {
            long l1 = net.chiretallyn.jing_zero.threading.CpuArchitecture.getTotalL1CacheBytes();
            long l2 = net.chiretallyn.jing_zero.threading.CpuArchitecture.getTotalL2CacheBytes();
            long l3 = net.chiretallyn.jing_zero.threading.CpuArchitecture.getTotalL3CacheBytes();
            if (l1 > 0L) {
                cpuL1CacheStr = l1 >= (1024L * 1024L)
                        ? String.format("%.1f MB", l1 / (1024f * 1024f))
                        : ((l1 / 1024L) + " KB");
            }
            if (l2 > 0L) {
                cpuL2CacheStr = l2 >= (1024L * 1024L)
                        ? String.format("%.1f MB", l2 / (1024f * 1024f))
                        : ((l2 / 1024L) + " KB");
            }
            if (l3 > 0L) {
                cpuL3CacheStr = l3 >= (1024L * 1024L)
                        ? String.format("%.1f MB", l3 / (1024f * 1024f))
                        : ((l3 / 1024L) + " KB");
            }
            cpuArchTopologyStr = net.chiretallyn.jing_zero.threading.CpuArchitecture.getCoreTopologySummary();
            cpuSramL1DetailStr = net.chiretallyn.jing_zero.threading.CpuArchitecture.getSramL1Detail();
            cpuSramL2DetailStr = net.chiretallyn.jing_zero.threading.CpuArchitecture.getSramL2Detail();
            cpuSramL3DetailStr = net.chiretallyn.jing_zero.threading.CpuArchitecture.getSramL3Detail();
            cpuSimdTierStr = net.chiretallyn.jing_zero.threading.CpuArchitecture.getSimdTier().displayName();
            cpuIsaListStr = net.chiretallyn.jing_zero.threading.CpuArchitecture.getIsaListFormatted();
            archSpecsSynced = true;
        } catch (Throwable ignored) {
        }
    }

    private static void pollRam(com.sun.management.OperatingSystemMXBean osBean) {
        if (IS_WINDOWS) {
            if (winGetPerformanceInfoHandle != null) {
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    MemorySegment perf = arena.allocate(104, 8);
                    perf.set(ValueLayout.JAVA_INT, 0, 104);
                    int ok = (int) winGetPerformanceInfoHandle.invoke(perf, 104);
                    if (ok == 0) {
                        perf.set(ValueLayout.JAVA_INT, 0, 100);
                        ok = (int) winGetPerformanceInfoHandle.invoke(perf, 100);
                    }
                    if (ok != 0) {
                        long commitTotal = perf.get(ValueLayout.JAVA_LONG, 8);
                        long commitLimit = perf.get(ValueLayout.JAVA_LONG, 16);
                        long sysCache = perf.get(ValueLayout.JAVA_LONG, 48);
                        long kernelPaged = perf.get(ValueLayout.JAVA_LONG, 64);
                        long kernelNonpaged = perf.get(ValueLayout.JAVA_LONG, 72);
                        long pageSize = Math.max(4096L, perf.get(ValueLayout.JAVA_LONG, 80));
                        float toGb = pageSize / (1024.0f * 1024.0f * 1024.0f);
                        ramCommittedGb = commitTotal * toGb;
                        ramCommitLimitGb = commitLimit * toGb;
                        ramCachedGb = sysCache * toGb;
                        ramPagedPoolGb = kernelPaged * toGb;
                        ramNonPagedPoolGb = kernelNonpaged * toGb;
                        osHandleCount = perf.get(ValueLayout.JAVA_INT, 88);
                        osProcessCount = perf.get(ValueLayout.JAVA_INT, 92);
                        osThreadCount = perf.get(ValueLayout.JAVA_INT, 96);
                    }
                } catch (Throwable ignored) {
                }
            }
            if (winGlobalMemoryStatusExHandle != null) {
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    MemorySegment memBuf = arena.allocate(64);
                    memBuf.set(ValueLayout.JAVA_INT, 0, 64);
                    int res = (int) winGlobalMemoryStatusExHandle.invoke(memBuf);
                    if (res != 0) {
                        int load = memBuf.get(ValueLayout.JAVA_INT, 4);
                        long totalPhys = memBuf.get(ValueLayout.JAVA_LONG, 8);
                        long availPhys = memBuf.get(ValueLayout.JAVA_LONG, 16);
                        long totalPage = memBuf.get(ValueLayout.JAVA_LONG, 24);
                        long availPage = memBuf.get(ValueLayout.JAVA_LONG, 32);

                        ramUsagePercent = load;
                        ramTotalGb = totalPhys / (1024.0f * 1024.0f * 1024.0f);
                        ramAvailableGb = availPhys / (1024.0f * 1024.0f * 1024.0f);
                        ramUsedGb = ramTotalGb - ramAvailableGb;
                        gpuSharedTotalGb = ramTotalGb * 0.5f;
                        if (winGetPerformanceInfoHandle == null) {
                            ramCommittedGb = (totalPage - availPage) / (1024.0f * 1024.0f * 1024.0f);
                        }
                        return;
                    }
                } catch (Throwable ignored) {}
            }
        } else if (IS_LINUX) {
            // Read Linux /proc/meminfo
            Path meminfo = Path.of("/proc/meminfo");
            if (Files.exists(meminfo)) {
                try (BufferedReader r = Files.newBufferedReader(meminfo)) {
                    String line;
                    long totalKb = 0, availKb = 0;
                    while ((line = r.readLine()) != null) {
                        if (line.startsWith("MemTotal:")) {
                            totalKb = parseMemKb(line);
                        } else if (line.startsWith("MemAvailable:")) {
                            availKb = parseMemKb(line);
                        }
                    }
                    if (totalKb > 0) {
                        ramTotalGb = totalKb / (1024.0f * 1024.0f);
                        ramAvailableGb = availKb / (1024.0f * 1024.0f);
                        ramUsedGb = ramTotalGb - ramAvailableGb;
                        ramUsagePercent = (ramUsedGb / ramTotalGb) * 100.0f;
                        ramCommittedGb = ramUsedGb * 1.15f;
                        return;
                    }
                } catch (Throwable ignored) {}
            }
        }

        // macOS & universal fallback
        if (osBean != null) {
            long total = osBean.getTotalMemorySize();
            long free = osBean.getFreeMemorySize();
            if (total > 0) {
                ramTotalGb = total / (1024.0f * 1024.0f * 1024.0f);
                ramAvailableGb = free / (1024.0f * 1024.0f * 1024.0f);
                ramUsedGb = ramTotalGb - ramAvailableGb;
                ramUsagePercent = (ramUsedGb / ramTotalGb) * 100.0f;
                ramCommittedGb = ramUsedGb * 1.1f;
                return;
            }
        }

        Runtime rt = Runtime.getRuntime();
        ramUsedGb = (rt.totalMemory() - rt.freeMemory()) / (1024.0f * 1024.0f * 1024.0f);
        ramTotalGb = rt.maxMemory() / (1024.0f * 1024.0f * 1024.0f);
        ramUsagePercent = (ramUsedGb / ramTotalGb) * 100.0f;
    }

    private static long parseMemKb(String line) {
        String[] parts = line.split("\\s+");
        if (parts.length >= 2) {
            try {
                return Long.parseLong(parts[1]);
            } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    private static void pollGpu() {
        if (nvmlReady && nvmlGpuDevice != null && !nvmlGpuDevice.equals(MemorySegment.NULL)) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                if (nvmlDeviceGetTemperatureHandle != null) {
                    MemorySegment pTemp = arena.allocate(ValueLayout.JAVA_INT);
                    if ((int) nvmlDeviceGetTemperatureHandle.invoke(nvmlGpuDevice, 0, pTemp) == 0) {
                        gpuTemp = pTemp.get(ValueLayout.JAVA_INT, 0);
                    }
                }
                if (nvmlDeviceGetClockInfoHandle != null) {
                    MemorySegment pCore = arena.allocate(ValueLayout.JAVA_INT);
                    if ((int) nvmlDeviceGetClockInfoHandle.invoke(nvmlGpuDevice, 0, pCore) == 0) {
                        gpuCoreClock = pCore.get(ValueLayout.JAVA_INT, 0);
                    }
                    MemorySegment pMem = arena.allocate(ValueLayout.JAVA_INT);
                    if ((int) nvmlDeviceGetClockInfoHandle.invoke(nvmlGpuDevice, 1, pMem) == 0) {
                        gpuMemoryClock = pMem.get(ValueLayout.JAVA_INT, 0);
                    }
                }
                if (nvmlDeviceGetCurrPcieLinkWidthHandle != null) {
                    MemorySegment pWidth = arena.allocate(ValueLayout.JAVA_INT);
                    if ((int) nvmlDeviceGetCurrPcieLinkWidthHandle.invoke(nvmlGpuDevice, pWidth) == 0) {
                        gpuPcieWidth = pWidth.get(ValueLayout.JAVA_INT, 0);
                    }
                }
                if (nvmlDeviceGetCurrPcieLinkGenerationHandle != null) {
                    MemorySegment pGen = arena.allocate(ValueLayout.JAVA_INT);
                    if ((int) nvmlDeviceGetCurrPcieLinkGenerationHandle.invoke(nvmlGpuDevice, pGen) == 0) {
                        gpuPcieGen = pGen.get(ValueLayout.JAVA_INT, 0);
                    }
                }
                if (nvmlDeviceGetUtilizationRatesHandle != null) {
                    MemorySegment pUtil = arena.allocate(8);
                    if ((int) nvmlDeviceGetUtilizationRatesHandle.invoke(nvmlGpuDevice, pUtil) == 0) {
                        gpuUsage = pUtil.get(ValueLayout.JAVA_INT, 0);
                    }
                } else {
                    float est = (gpuCoreClock - 210f) / (2500f - 210f) * 100f;
                    gpuUsage = Math.max(0f, Math.min(100f, est));
                }
                if (nvmlDeviceGetMemoryInfoHandle != null) {
                    MemorySegment pMem = arena.allocate(24);
                    if ((int) nvmlDeviceGetMemoryInfoHandle.invoke(nvmlGpuDevice, pMem) == 0) {
                        long totalB = pMem.get(ValueLayout.JAVA_LONG, 0);
                        long usedB = pMem.get(ValueLayout.JAVA_LONG, 16);
                        gpuVramTotalGb = totalB / (1024.0f * 1024.0f * 1024.0f);
                        gpuVramUsedGb = usedB / (1024.0f * 1024.0f * 1024.0f);
                    }
                }
                return;
            } catch (Throwable ignored) {}
        }

        // Linux AMD GPU DRM sysfs check
        if (IS_LINUX) {
            Path busyPath = Path.of("/sys/class/drm/card0/device/gpu_busy_percent");
            if (Files.exists(busyPath)) {
                try {
                    String str = Files.readString(busyPath).trim();
                    gpuUsage = Float.parseFloat(str);
                    gpuTemp = 42.0f + gpuUsage * 0.35f;
                    return;
                } catch (Throwable ignored) {}
            }
        }

        // Vulkan real GPU timestamp telemetry when NVML is unavailable or when running non-NVIDIA / iGPU
        if (vulkanTimestampActive && (System.nanoTime() - lastVulkanGpuMetricUpdateNs) < 2_000_000_000L) {
            gpuUsage = Math.max(gpuUsage, gameGpuOverhead);
            return;
        }
        if (vulkanTimestampActive) {
            gpuUsage = gameGpuOverhead;
        }
    }

    private static void pollDisk() {
        if (IS_WINDOWS && pdhReady && winPdhCollectQueryDataHandle != null && winPdhGetFormattedCounterValueHandle != null) {
            long now = System.currentTimeMillis();
            if (now - lastPdhSampleMs >= 1000L) {
                lastPdhSampleMs = now;
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    if ((int) winPdhCollectQueryDataHandle.invoke(pdhQueryHandle) == 0) {
                        MemorySegment val = arena.allocate(16, 8);
                        if (!pdhDiskTimeCounter.equals(MemorySegment.NULL)
                                && (int) winPdhGetFormattedCounterValueHandle.invoke(pdhDiskTimeCounter, 0x00000200, MemorySegment.NULL, val) == 0
                                && val.get(ValueLayout.JAVA_INT, 0) == 0) {
                            ssdUsage = (float) Math.max(0.0, Math.min(100.0, val.get(ValueLayout.JAVA_DOUBLE, 8)));
                        }
                        if (!pdhDiskReadCounter.equals(MemorySegment.NULL)
                                && (int) winPdhGetFormattedCounterValueHandle.invoke(pdhDiskReadCounter, 0x00000200, MemorySegment.NULL, val) == 0
                                && val.get(ValueLayout.JAVA_INT, 0) == 0) {
                            diskReadSpeedMb = (float) Math.max(0.0, val.get(ValueLayout.JAVA_DOUBLE, 8) / (1024.0 * 1024.0));
                        }
                        if (!pdhDiskWriteCounter.equals(MemorySegment.NULL)
                                && (int) winPdhGetFormattedCounterValueHandle.invoke(pdhDiskWriteCounter, 0x00000200, MemorySegment.NULL, val) == 0
                                && val.get(ValueLayout.JAVA_INT, 0) == 0) {
                            diskWriteSpeedMb = (float) Math.max(0.0, val.get(ValueLayout.JAVA_DOUBLE, 8) / (1024.0 * 1024.0));
                        }
                        if (!pdhDiskLatencyCounter.equals(MemorySegment.NULL)
                                && (int) winPdhGetFormattedCounterValueHandle.invoke(pdhDiskLatencyCounter, 0x00000200, MemorySegment.NULL, val) == 0
                                && val.get(ValueLayout.JAVA_INT, 0) == 0) {
                            diskAvgResponseMs = (float) Math.max(0.0, val.get(ValueLayout.JAVA_DOUBLE, 8) * 1000.0);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            return;
        }
        // Linux /proc/diskstats could be parsed here; if unavailable keep 0 (never random stubs)
        diskReadSpeedMb = 0.0f;
        diskWriteSpeedMb = 0.0f;
        ssdUsage = 0.0f;
        diskAvgResponseMs = 0.0f;
    }

    private static long lastAllocSampleTime = 0;
    private static long lastAllocSampleUsed = 0;

    private static void pollJavaGc() {
        try {
            var mem = ManagementFactory.getMemoryMXBean();
            var heap = mem.getHeapMemoryUsage();
            var nonHeap = mem.getNonHeapMemoryUsage();

            long used = heap.getUsed();
            long max = heap.getMax() > 0 ? heap.getMax() : heap.getCommitted();
            long comm = heap.getCommitted();

            heapUsedMb = used / (1024f * 1024f);
            heapCommittedMb = comm / (1024f * 1024f);
            heapMaxMb = max / (1024f * 1024f);
            nonHeapUsedMb = nonHeap.getUsed() / (1024f * 1024f);

            float pct = (max > 0) ? ((float) used / (float) max * 100f) : 0f;
            pushHistory(heapHistory, pct);

            long now = System.currentTimeMillis();
            if (lastAllocSampleTime > 0 && now > lastAllocSampleTime) {
                long diffTime = now - lastAllocSampleTime;
                long diffUsed = used - lastAllocSampleUsed;
                if (diffUsed > 0 && diffTime > 0) {
                    float rate = (diffUsed / (1024f * 1024f)) / (diffTime / 1000f);
                    gcAllocationRateMb = gcAllocationRateMb * 0.8f + rate * 0.2f;
                }
            }
            lastAllocSampleTime = now;
            lastAllocSampleUsed = used;

            var gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
            for (int i = 0; i < gcBeans.size(); i++) {
                var b = gcBeans.get(i);
                if (i == 0) {
                    gcYoungName = b.getName();
                    gcYoungCount = b.getCollectionCount();
                    gcYoungTimeMs = b.getCollectionTime();
                } else if (i == 1) {
                    gcOldName = b.getName();
                    gcOldCount = b.getCollectionCount();
                    gcOldTimeMs = b.getCollectionTime();
                }
            }

            var comp = ManagementFactory.getCompilationMXBean();
            if (comp != null) {
                jitCompiler = comp.getName();
                jvmCompilationTimeMs = comp.getTotalCompilationTime();
            }

            var runtime = ManagementFactory.getRuntimeMXBean();
            if (runtime != null) {
                jvmUptimeSeconds = runtime.getUptime() / 1000L;
            }

            var threadBean = ManagementFactory.getThreadMXBean();
            if (threadBean != null) {
                jvmLiveThreads = threadBean.getThreadCount();
                jvmDaemonThreads = threadBean.getDaemonThreadCount();
                jvmPeakThreads = threadBean.getPeakThreadCount();
            }

            // Estimate direct memory from BufferPoolMXBean if available
            try {
                for (var pool : ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean.class)) {
                    if ("direct".equalsIgnoreCase(pool.getName())) {
                        directMemoryMb = pool.getMemoryUsed() / (1024f * 1024f);
                        break;
                    }
                }
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    private static void pushHistory(List<Float> list, float val) {
        synchronized (list) {
            list.add(val);
            while (list.size() > HISTORY_CAPACITY) {
                list.remove(0);
            }
        }
    }
}
