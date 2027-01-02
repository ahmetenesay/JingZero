package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.jing_zero.memory.TbbArena;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>CpuThreadScheduler</h1>
 * Bare-Metal Panama FFM OS Thread Scheduler &amp; Hybrid/Homogeneous/SMT Affinity Engine.
 * <p>
 * Eliminates the Windows 11 Hybrid CPU E-Core pileup &amp; system lockup where Windows Thread Director
 * and EcoQoS dump background/console JVM processes, Graphics/Vulkan, Audio/Miniaudio, and Embree ART
 * threads onto saturated E-cores while leaving P-cores idle.
 * <p>
 * Supports all 6 CPU architectures transparently:
 * <ul>
 *   <li><b>Hybrid Non-SMT</b> (e.g., Intel Arrow Lake Core Ultra 5 245K/265K/285K):
 *       Render &amp; Audio pinned to P-Cores (HighQoS); Compute across P+E (HighQoS); Background/I/O on E-Cores (EcoQoS).</li>
 *   <li><b>Hybrid SMT</b> (Intel 12th/13th/14th Gen Alder/Raptor Lake):
 *       Render &amp; Audio pinned strictly to <i>primary physical P-core threads</i> (zero HT sibling contention!);
 *       Compute across all P+E logical threads; Background/I/O on E-Cores (EcoQoS).</li>
 *   <li><b>Tri-Hybrid SMT / Non-SMT</b> (Intel Nova Lake / Arrow Lake-H / Meteor Lake):
 *       Render &amp; Audio on primary P-cores (bLLC tile); Compute on P+E tiles (excluding LP-E stragglers);
 *       Background on Compute E-cores; I/O &amp; Telemetry on LP-E SoC Island (EcoQoS).</li>
 *   <li><b>Homogeneous SMT</b> (AMD Ryzen 5000/7000/9000, X3D, Intel 10th/11th Gen):
 *       On Dual-CCD X3D, Render &amp; Audio on V-Cache CCD primary physical cores, Background/I/O on non-X3D CCD;
 *       on Single-CCD, Render &amp; Audio on primary physical cores (1 thread/core), Compute on all logical cores,
 *       Background/I/O on upper cores (BelowNormal).</li>
 *   <li><b>Homogeneous Non-SMT</b> (Intel 9700K/9600K, ARM homogeneous):
 *       Render &amp; Audio on primary cores (HighQoS, AboveNormal/Highest), Background/I/O on upper cores (BelowNormal).</li>
 * </ul>
 */
public final class CpuThreadScheduler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-CpuSched");
    public static final int WIN_PRIO_IDLE = -15;
    private static final int THREAD_POWER_THROTTLING = 3;
    private static final int POWER_THROTTLING_CURRENT_VERSION = 1;
    private static final int POWER_THROTTLING_EXECUTION_SPEED = 0x1;
    public static final int WIN_PRIO_TIME_CRITICAL = 15;
    public static final int WIN_PRIO_LOWEST = -2;
    public static final int WIN_PRIO_BELOW_NORMAL = -1;
    public static final int WIN_PRIO_NORMAL = 0;
    public static final int WIN_PRIO_ABOVE_NORMAL = 1;
    public static final int WIN_PRIO_HIGHEST = 2;
    // Windows kernel32 constants (verified against Windows SDK 10.0.26100.0)
    // NOTE: Win32 SetThreadPriority ONLY accepts {-15, -2, -1, 0, +1, +2, +15} — intermediate values
    // (such as 14, 13, 12, 5) fail with ERROR_INVALID_PARAMETER.
    // TIME_CRITICAL (+15) and IDLE (-15) are exposed as constants for reference only and intentionally
    // excluded from active engine worker roles to prevent DWM/HID/audio starvation and mutex priority inversion.
    private static final int PROCESS_POWER_THROTTLING = 4;
    private static final int THREAD_PRIORITY_BELOW_NORMAL = WIN_PRIO_BELOW_NORMAL;
    private static final int THREAD_PRIORITY_NORMAL = WIN_PRIO_NORMAL;
    private static final int THREAD_PRIORITY_ABOVE_NORMAL = WIN_PRIO_ABOVE_NORMAL;
    private static final int THREAD_PRIORITY_HIGHEST = WIN_PRIO_HIGHEST;
    // Linux libc priority constant
    private static final int LINUX_PRIO_PROCESS = 0;
    private static final boolean IS_WINDOWS = HardwareMonitor.IS_WINDOWS;
    private static final boolean IS_LINUX = HardwareMonitor.IS_LINUX;
    private static final MethodHandle MH_GET_CURRENT_PROCESS;
    private static final MethodHandle MH_GET_CURRENT_THREAD;
    private static final MethodHandle MH_SET_PROCESS_INFO;
    private static final MethodHandle MH_SET_THREAD_INFO;
    private static final MethodHandle MH_SET_THREAD_SELECTED_CPU_SETS;
    private static final MethodHandle MH_SET_THREAD_AFFINITY_MASK;
    private static final MethodHandle MH_SET_THREAD_PRIORITY;
    private static final MethodHandle MH_GET_THREAD_PRIORITY;
    private static final MethodHandle MH_GET_CURRENT_PROCESSOR_NUMBER;
    // Linux libc handles
    private static final MethodHandle MH_LINUX_SCHED_SETAFFINITY;
    private static final MethodHandle MH_LINUX_SCHED_GETCPU;
    private static final MethodHandle MH_LINUX_GETTID;
    private static final MethodHandle MH_LINUX_GETPRIORITY;
    private static final MethodHandle MH_LINUX_SETPRIORITY;
    // 0 = unknown, 1 = CAP_SYS_NICE / RLIMIT_NICE allows lowering nice, -1 = unprivileged (raising nice is irreversible!)
    private static final java.util.concurrent.atomic.AtomicInteger LINUX_NICE_LOWER_CAPABILITY =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final ThreadLocal<ThreadRole> ACTIVE_ARENA_ROLE = new ThreadLocal<>();
    // Persistent TBB-allocated native arrays for zero-alloc per-thread CPU Set & QoS structs
    private static final Arena SCHED_ARENA = TbbArena.ofShared();
    private static final MemorySegment HIGH_QOS_STATE;
    private static final MemorySegment ECO_QOS_STATE;
    private static final MemorySegment CPU_SETS_RENDER;
    private static final int CPU_SETS_RENDER_LEN;
    private static final MemorySegment CPU_SETS_AUDIO;
    private static final int CPU_SETS_AUDIO_LEN;
    private static final MemorySegment CPU_SETS_COMPUTE;
    private static final int CPU_SETS_COMPUTE_LEN;
    private static final MemorySegment CPU_SETS_BACKGROUND;
    private static final int CPU_SETS_BACKGROUND_LEN;
    private static final MemorySegment CPU_SETS_IO;
    private static final int CPU_SETS_IO_LEN;
    private static final long MASK_RENDER;
    private static final long MASK_AUDIO;
    private static final long MASK_COMPUTE;
    private static final long MASK_BACKGROUND;
    private static final long MASK_IO;
    private static final AtomicBoolean PROCESS_QOS_CONFIGURED = new AtomicBoolean(false);
    private static volatile boolean PREFER_TBBBIND_MODE = false;

    private static final ThreadLocal<WinThreadSchedState> WIN_THREAD_STATE =
            ThreadLocal.withInitial(WinThreadSchedState::new);

    /**
     * Disables Windows 11 Process-Level Power Throttling (EcoQoS) so the JVM process is NEVER
     * automatically downgraded onto E-cores when running in console, Gradle, or unfocused window mode.
     * Safe &amp; idempotent on all platforms.
     */
    public static boolean disableProcessPowerThrottling() {
        if (PROCESS_QOS_CONFIGURED.get()) {
            return true;
        }
        if (!IS_WINDOWS || MH_GET_CURRENT_PROCESS == null || MH_SET_PROCESS_INFO == null) {
            return false;
        }
        try {
            long hProc = (long) MH_GET_CURRENT_PROCESS.invokeExact();
            int ok = (int) MH_SET_PROCESS_INFO.invokeExact(
                    hProc, PROCESS_POWER_THROTTLING, HIGH_QOS_STATE.address(), 12);
            if (PROCESS_QOS_CONFIGURED.compareAndSet(false, true)) {
                LOGGER.info("[CpuThreadScheduler] Process-level Windows EcoQoS disabled (result={}, Arch={}, P-Mask=0x{}, E-Mask=0x{}).",
                        ok, CpuArchitecture.getArchitectureType().name(),
                        Long.toHexString(MASK_RENDER), Long.toHexString(MASK_BACKGROUND));
            }
            return ok != 0;
        } catch (Throwable t) {
            LOGGER.debug("[CpuThreadScheduler] SetProcessInformation fallback: {}", t.getMessage());
            return false;
        }
    }

    public static boolean isPreferTbbBindMode() {
        return PREFER_TBBBIND_MODE;
    }

    /**
     * Enables or disables explicit {@code tbbbind_2_5} scheduling preference over soft OS CPU-Set pinning.
     */
    public static void setPreferTbbBindMode(boolean enabled) {
        PREFER_TBBBIND_MODE = enabled;
    }
    private CpuThreadScheduler() {
    }

    private static MemorySegment copyIntArrayToNative(int[] arr) {
        if (arr == null || arr.length == 0) return MemorySegment.NULL;
        MemorySegment seg = SCHED_ARENA.allocate((long) arr.length * 4L, 16L);
        MemorySegment.copy(arr, 0, seg, ValueLayout.JAVA_INT, 0L, arr.length);
        return seg;
    }
    // Tracks [lastConfirmedNice, lastAttemptedFailedNice] per thread so we never lie about nice or spam EACCES syscalls
    private static final ThreadLocal<int[]> LINUX_NICE_STATE =
            ThreadLocal.withInitial(() -> new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE});

    private static long resolveMaskForRole(CpuArchitecture.Type arch, boolean dualVcache, ThreadRole role) {
        long pPrim = CpuArchitecture.getPCorePrimaryMask();
        long pAll = CpuArchitecture.getPCoreAffinityMask();
        long eAll = CpuArchitecture.getECoreAffinityMask();
        long lpeAll = CpuArchitecture.getLpeCoreAffinityMask();
        long compute = CpuArchitecture.getComputeTileAffinityMask();
        long all = CpuArchitecture.getAllCoresAffinityMask();

        return switch (role) {
            case RENDER_GRAPHICS, AUDIO_REALTIME -> {
                if (dualVcache && CpuArchitecture.getBllcPrimaryMask() != 0L) {
                    yield CpuArchitecture.getBllcPrimaryMask();
                }
                if (arch.isHybrid()) {
                    // Hybrid SMT -> primary physical P-cores (zero HT contention); Hybrid Non-SMT -> all P-cores
                    yield (pPrim != 0L) ? pPrim : pAll;
                }
                if (arch.hasSmt()) {
                    // Homogeneous SMT -> primary physical cores (1 thread per physical core)
                    yield (pPrim != 0L) ? pPrim : all;
                }
                // Homogeneous Non-SMT -> all physical cores
                yield all;
            }
            case COMPUTE_PARALLEL, PHYSICS_SIMULATION, SERVER_TICK_ADAPTIVE -> {
                // Tri-Hybrid: exclude LP-E island stragglers; all others: full compute tile
                yield (compute != 0L) ? compute : all;
            }
            case DISTANT_HORIZONS, BACKGROUND_WORKER -> {
                if (arch.isHybrid() && eAll != 0L) {
                    yield eAll;
                }
                if (dualVcache && CpuArchitecture.getNonBllcAffinityMask() != 0L) {
                    yield CpuArchitecture.getNonBllcAffinityMask();
                }
                yield upperHalfMask(all);
            }
            case IO_LOW_POWER -> {
                if (arch.isTriHybrid() && lpeAll != 0L) {
                    yield lpeAll;
                }
                if (arch.isHybrid() && eAll != 0L) {
                    yield eAll;
                }
                if (dualVcache && CpuArchitecture.getNonBllcAffinityMask() != 0L) {
                    yield CpuArchitecture.getNonBllcAffinityMask();
                }
                yield upperHalfMask(all);
            }
        };
    }

    private static long upperHalfMask(long mask) {
        int bits = Long.bitCount(mask);
        if (bits <= 2) return mask;
        int skip = bits / 2;
        long out = 0L;
        int seen = 0;
        long tmp = mask;
        while (tmp != 0L) {
            long bit = Long.lowestOneBit(tmp);
            if (seen >= skip) out |= bit;
            seen++;
            tmp ^= bit;
        }
        return (out != 0L) ? out : mask;
    }

    private static int[] upperHalfArray(int[] arr) {
        if (arr == null || arr.length <= 2) return (arr != null) ? arr : new int[0];
        int start = arr.length / 2;
        int[] out = new int[arr.length - start];
        System.arraycopy(arr, start, out, 0, out.length);
        return out;
    }

    private static int[] resolveCpuSetsForRole(CpuArchitecture.Type arch, boolean dualVcache, ThreadRole role) {
        int[] pPrim = CpuArchitecture.getPCorePrimaryCpuSetIds();
        int[] pAll = CpuArchitecture.getPCoreCpuSetIds();
        int[] eAll = CpuArchitecture.getECoreCpuSetIds();
        int[] lpeAll = CpuArchitecture.getLpeCoreCpuSetIds();
        int[] compute = CpuArchitecture.getComputeTileCpuSetIds();
        int[] all = CpuArchitecture.getAllCpuSetIds();

        return switch (role) {
            case RENDER_GRAPHICS, AUDIO_REALTIME -> {
                if (dualVcache && CpuArchitecture.getBllcPrimaryCpuSetIds().length > 0) {
                    yield CpuArchitecture.getBllcPrimaryCpuSetIds();
                }
                if (arch.isHybrid()) {
                    yield (pPrim.length > 0) ? pPrim : pAll;
                }
                if (arch.hasSmt()) {
                    yield (pPrim.length > 0) ? pPrim : all;
                }
                yield all;
            }
            case COMPUTE_PARALLEL, PHYSICS_SIMULATION, SERVER_TICK_ADAPTIVE -> (compute.length > 0) ? compute : all;
            case DISTANT_HORIZONS, BACKGROUND_WORKER -> {
                if (arch.isHybrid() && eAll.length > 0) yield eAll;
                if (dualVcache && CpuArchitecture.getNonBllcCpuSetIds().length > 0) {
                    yield CpuArchitecture.getNonBllcCpuSetIds();
                }
                yield upperHalfArray(all);
            }
            case IO_LOW_POWER -> {
                if (arch.isTriHybrid() && lpeAll.length > 0) yield lpeAll;
                if (arch.isHybrid() && eAll.length > 0) yield eAll;
                if (dualVcache && CpuArchitecture.getNonBllcCpuSetIds().length > 0) {
                    yield CpuArchitecture.getNonBllcCpuSetIds();
                }
                yield upperHalfArray(all);
            }
        };
    }

    static {
        Linker linker = Linker.nativeLinker();
        Linker.Option critical = Linker.Option.critical(false);

        MethodHandle getProc = null, getThr = null, setProcInfo = null, setThrInfo = null;
        MethodHandle setCpuSets = null, setAffMask = null, setPrio = null, getPrio = null, getCurCpu = null;
        MethodHandle linuxSetAff = null, linuxGetCpu = null, linuxGetTid = null, linuxGetPrio = null, linuxSetPrio = null;

        if (IS_WINDOWS) {
            try {
                SymbolLookup k32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
                getProc = k32.find("GetCurrentProcess").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_LONG), critical)).orElse(null);
                getThr = k32.find("GetCurrentThread").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_LONG), critical)).orElse(null);
                setProcInfo = k32.find("SetProcessInformation").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        critical)).orElse(null);
                setThrInfo = k32.find("SetThreadInformation").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        critical)).orElse(null);
                setCpuSets = k32.find("SetThreadSelectedCpuSets").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        critical)).orElse(null);
                setAffMask = k32.find("SetThreadAffinityMask").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                        critical)).orElse(null);
                setPrio = k32.find("SetThreadPriority").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                        critical)).orElse(null);
                getPrio = k32.find("GetThreadPriority").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                        critical)).orElse(null);
                getCurCpu = k32.find("GetCurrentProcessorNumber").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT), critical)).orElse(null);
            } catch (Throwable t) {
                LOGGER.debug("[CpuThreadScheduler] Windows kernel32 bind fallback: {}", t.getMessage());
            }
        } else if (IS_LINUX) {
            try {
                SymbolLookup libc = linker.defaultLookup();
                linuxSetAff = libc.find("sched_setaffinity").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                        critical)).orElse(null);
                linuxGetCpu = libc.find("sched_getcpu").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT), critical)).orElse(null);
                linuxGetTid = libc.find("gettid").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT), critical)).orElse(null);
                linuxGetPrio = libc.find("getpriority").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                        critical)).orElse(null);
                linuxSetPrio = libc.find("setpriority").map(a -> linker.downcallHandle(
                        a, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                        critical)).orElse(null);
            } catch (Throwable t) {
                LOGGER.debug("[CpuThreadScheduler] Linux libc bind fallback: {}", t.getMessage());
            }
        }

        MH_GET_CURRENT_PROCESS = getProc;
        MH_GET_CURRENT_THREAD = getThr;
        MH_SET_PROCESS_INFO = setProcInfo;
        MH_SET_THREAD_INFO = setThrInfo;
        MH_SET_THREAD_SELECTED_CPU_SETS = setCpuSets;
        MH_SET_THREAD_AFFINITY_MASK = setAffMask;
        MH_SET_THREAD_PRIORITY = setPrio;
        MH_GET_THREAD_PRIORITY = getPrio;
        MH_GET_CURRENT_PROCESSOR_NUMBER = getCurCpu;
        MH_LINUX_SCHED_SETAFFINITY = linuxSetAff;
        MH_LINUX_SCHED_GETCPU = linuxGetCpu;
        MH_LINUX_GETTID = linuxGetTid;
        MH_LINUX_GETPRIORITY = linuxGetPrio;
        MH_LINUX_SETPRIORITY = linuxSetPrio;

        // Pre-build PowerThrottling structs (12 bytes each: DWORD Version, DWORD ControlMask, DWORD StateMask)
        HIGH_QOS_STATE = SCHED_ARENA.allocate(16L, 8L);
        HIGH_QOS_STATE.set(ValueLayout.JAVA_INT, 0L, POWER_THROTTLING_CURRENT_VERSION);
        HIGH_QOS_STATE.set(ValueLayout.JAVA_INT, 4L, POWER_THROTTLING_EXECUTION_SPEED);
        HIGH_QOS_STATE.set(ValueLayout.JAVA_INT, 8L, 0); // StateMask = 0 => Disable EcoQoS (HighQoS -> P-Cores!)

        ECO_QOS_STATE = SCHED_ARENA.allocate(16L, 8L);
        ECO_QOS_STATE.set(ValueLayout.JAVA_INT, 0L, POWER_THROTTLING_CURRENT_VERSION);
        ECO_QOS_STATE.set(ValueLayout.JAVA_INT, 4L, POWER_THROTTLING_EXECUTION_SPEED);
        ECO_QOS_STATE.set(ValueLayout.JAVA_INT, 8L, POWER_THROTTLING_EXECUTION_SPEED); // StateMask = 1 => EcoQoS (E/LP-E!)

        // Compute architecture-tuned affinity masks & Windows CPU Set arrays across ALL 6 CPU types!
        CpuArchitecture.Type arch = CpuArchitecture.getArchitectureType();
        boolean dualVcache = CpuArchitecture.isDualCcdX3d() || CpuArchitecture.isAsymmetricBllc();

        MASK_RENDER = resolveMaskForRole(arch, dualVcache, ThreadRole.RENDER_GRAPHICS);
        MASK_AUDIO = resolveMaskForRole(arch, dualVcache, ThreadRole.AUDIO_REALTIME);
        MASK_COMPUTE = resolveMaskForRole(arch, dualVcache, ThreadRole.COMPUTE_PARALLEL);
        MASK_BACKGROUND = resolveMaskForRole(arch, dualVcache, ThreadRole.BACKGROUND_WORKER);
        MASK_IO = resolveMaskForRole(arch, dualVcache, ThreadRole.IO_LOW_POWER);

        int[] renderSets = resolveCpuSetsForRole(arch, dualVcache, ThreadRole.RENDER_GRAPHICS);
        int[] audioSets = resolveCpuSetsForRole(arch, dualVcache, ThreadRole.AUDIO_REALTIME);
        int[] computeSets = resolveCpuSetsForRole(arch, dualVcache, ThreadRole.COMPUTE_PARALLEL);
        int[] bgSets = resolveCpuSetsForRole(arch, dualVcache, ThreadRole.BACKGROUND_WORKER);
        int[] ioSets = resolveCpuSetsForRole(arch, dualVcache, ThreadRole.IO_LOW_POWER);

        CPU_SETS_RENDER = copyIntArrayToNative(renderSets);
        CPU_SETS_RENDER_LEN = renderSets.length;
        CPU_SETS_AUDIO = copyIntArrayToNative(audioSets);
        CPU_SETS_AUDIO_LEN = audioSets.length;
        CPU_SETS_COMPUTE = copyIntArrayToNative(computeSets);
        CPU_SETS_COMPUTE_LEN = computeSets.length;
        CPU_SETS_BACKGROUND = copyIntArrayToNative(bgSets);
        CPU_SETS_BACKGROUND_LEN = bgSets.length;
        CPU_SETS_IO = copyIntArrayToNative(ioSets);
        CPU_SETS_IO_LEN = ioSets.length;
    }

    /**
     * Marks the calling thread as having entered a role-scoped TBB arena so global fallback observers
     * (e.g. {@code TbbParallel.GLOBAL_WORKER_OBSERVER}) never clobber arena-specific priority/QoS/affinity.
     */
    public static void enterArenaRole(ThreadRole role, boolean isWorker) {
        if (isWorker && role != null) {
            ACTIVE_ARENA_ROLE.set(role);
        }
    }

    /**
     * Clears the calling thread's active arena role marker on TBB arena exit.
     */
    public static void exitArenaRole(boolean isWorker) {
        if (isWorker) {
            ACTIVE_ARENA_ROLE.remove();
        }
    }

    /**
     * Returns {@code true} if the calling worker thread is currently governed by an explicit arena role.
     */
    public static boolean hasActiveArenaRole() {
        return ACTIVE_ARENA_ROLE.get() != null;
    }

    /**
     * Applies full hardware QoS, CPU Set preference (soft affinity), and OS thread priority
     * for {@code role} to the calling OS thread (works for both Java threads and native TBB worker threads!).
     */
    public static boolean applyRoleToCurrentThread(ThreadRole role) {
        return applyRoleToCurrentThread(role, false);
    }

    /**
     * Applies full hardware QoS, CPU Set preference (soft affinity), and OS thread priority
     * for {@code role} to the calling OS thread. When {@code isPooledWorker} is {@code true},
     * OS-permanent registrations (Windows MMCSS, unprivileged one-way Linux {@code nice &gt; 0})
     * are strictly guarded so pooled TBB workers can never become permanently stuck at extreme priorities.
     */
    public static boolean applyRoleToCurrentThread(ThreadRole role, boolean isPooledWorker) {
        if (role == null) return false;
        disableProcessPowerThrottling();

        if (IS_WINDOWS) {
            return applyRoleWindows(role, false, isPooledWorker);
        }
        if (IS_LINUX) {
            return applyRoleLinux(role, isPooledWorker);
        }
        if (HardwareMonitor.IS_MAC) {
            return applyRoleMacOs(role);
        }
        return false;
    }

    /**
     * Applies strict hardware core mask + QoS to the calling OS thread (used for real-time audio/render
     * or hardware verification where immediate core-type residency must be guaranteed).
     */
    public static boolean applyRoleStrictToCurrentThread(ThreadRole role) {
        return applyRoleStrictToCurrentThread(role, false);
    }

    public static boolean applyRoleStrictToCurrentThread(ThreadRole role, boolean isPooledWorker) {
        if (role == null) return false;
        disableProcessPowerThrottling();

        if (IS_WINDOWS) {
            return applyRoleWindows(role, true, isPooledWorker);
        }
        if (IS_LINUX) {
            return applyRoleLinux(role, isPooledWorker);
        }
        if (HardwareMonitor.IS_MAC) {
            return applyRoleMacOs(role);
        }
        return false;
    }

    /**
     * Restores the calling OS thread to neutral HighQoS / unrestricted CPU sets / Normal priority.
     * Called on TBB arena exit so worker threads migrating across arenas NEVER carry stale E-core EcoQoS,
     * Linux nice, or macOS UTILITY/BACKGROUND QoS into P-core Render or Audio arenas!
     */
    public static void resetCurrentThreadToNeutral() {
        if (IS_LINUX) {
            applyLinuxNiceToCurrentThread(0, /*isPooledWorker=*/true);
            return;
        }
        if (HardwareMonitor.IS_MAC) {
            // QOS_CLASS_DEFAULT = 0x15
            net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                    .applyMacOsThreadQoS(0x15, 0);
            return;
        }
        if (!IS_WINDOWS || MH_GET_CURRENT_THREAD == null) return;
        try {
            WinThreadSchedState st = WIN_THREAD_STATE.get();
            long allMask = CpuArchitecture.getAllCoresAffinityMask();
            boolean needEcoReset = (MH_SET_THREAD_INFO != null && st.ecoState != 0);
            boolean needSetsReset = (MH_SET_THREAD_SELECTED_CPU_SETS != null && (st.cpuSetsAddr != 0L || st.cpuSetsLen != 0));
            boolean needAffReset = ((MH_SET_THREAD_SELECTED_CPU_SETS == null || !CpuArchitecture.isTbbBindActive())
                    && MH_SET_THREAD_AFFINITY_MASK != null && allMask != 0L && st.affMask != allMask && st.affMask != -1L);
            boolean needPrioReset = (MH_SET_THREAD_PRIORITY != null && st.winPrio != THREAD_PRIORITY_NORMAL);
            if (!needEcoReset && !needSetsReset && !needAffReset && !needPrioReset) {
                return;
            }
            long hThread = (long) MH_GET_CURRENT_THREAD.invokeExact();
            if (needEcoReset) {
                int ok = (int) MH_SET_THREAD_INFO.invokeExact(
                        hThread, THREAD_POWER_THROTTLING, HIGH_QOS_STATE.address(), 12);
                if (ok != 0) st.ecoState = 0;
            }
            if (needSetsReset) {
                int ok = (int) MH_SET_THREAD_SELECTED_CPU_SETS.invokeExact(hThread, 0L, 0);
                if (ok != 0) {
                    st.cpuSetsAddr = 0L;
                    st.cpuSetsLen = 0;
                }
            }
            // Only restore legacy single-group affinity mask when CPU Sets or embedded tbbbind_2_5 are NOT active,
            // so we never fight tbbbind_2_5_embedded's processor-group binding_handler::restore_affinity()!
            if (needAffReset) {
                long prev = (long) MH_SET_THREAD_AFFINITY_MASK.invokeExact(hThread, allMask);
                if (prev != 0L) st.affMask = allMask;
            }
            if (needPrioReset) {
                int ok = (int) MH_SET_THREAD_PRIORITY.invokeExact(hThread, THREAD_PRIORITY_NORMAL);
                if (ok != 0) st.winPrio = THREAD_PRIORITY_NORMAL;
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean applyRoleWindows(ThreadRole role, boolean strictAffinity, boolean isPooledWorker) {
        if (MH_GET_CURRENT_THREAD == null) return false;
        try {
            WinThreadSchedState st = WIN_THREAD_STATE.get();
            long hThread = (long) MH_GET_CURRENT_THREAD.invokeExact();
            boolean anyApplied = false;

            // 1. Thread Power Throttling (HighQoS for Render/Audio/Compute, EcoQoS for Background/IO)
            if (MH_SET_THREAD_INFO != null) {
                int desiredEco = (role == ThreadRole.BACKGROUND_WORKER || role == ThreadRole.IO_LOW_POWER) ? 1 : 0;
                if (st.ecoState != desiredEco) {
                    long qosAddr = (desiredEco == 1) ? ECO_QOS_STATE.address() : HIGH_QOS_STATE.address();
                    int ok = (int) MH_SET_THREAD_INFO.invokeExact(hThread, THREAD_POWER_THROTTLING, qosAddr, 12);
                    if (ok != 0) {
                        st.ecoState = desiredEco;
                        anyApplied = true;
                    }
                } else {
                    anyApplied = true;
                }
            }

            // 2. CPU Set preference (Windows 10/11 Thread Director soft pinning, supports >64 cores)
            // When user explicitly selects tbbbind_2_5 work strategy and tbbbind_2_5 is active, yield
            // core placement to tbbbind_2_5 unless strict affinity is explicitly requested.
            boolean yieldToTbbBind = !strictAffinity && PREFER_TBBBIND_MODE && CpuArchitecture.isTbbBindActive();
            MemorySegment setsSeg = getCpuSetSegment(role);
            int setsLen = getCpuSetLength(role);
            if (!yieldToTbbBind) {
                if (!strictAffinity && MH_SET_THREAD_SELECTED_CPU_SETS != null
                        && setsSeg != null && !setsSeg.equals(MemorySegment.NULL) && setsLen > 0) {
                    long desiredAddr = setsSeg.address();
                    if (st.cpuSetsAddr != desiredAddr || st.cpuSetsLen != setsLen) {
                        int ok = (int) MH_SET_THREAD_SELECTED_CPU_SETS.invokeExact(hThread, desiredAddr, setsLen);
                        if (ok != 0) {
                            st.cpuSetsAddr = desiredAddr;
                            st.cpuSetsLen = setsLen;
                            anyApplied = true;
                        }
                    } else {
                        anyApplied = true;
                    }
                } else if (MH_SET_THREAD_AFFINITY_MASK != null) {
                    long mask = getAffinityMaskForRole(role);
                    if (mask != 0L) {
                        if (strictAffinity || st.affMask != mask) {
                            long prev = (long) MH_SET_THREAD_AFFINITY_MASK.invokeExact(hThread, mask);
                            if (prev != 0L) {
                                st.affMask = mask;
                                anyApplied = true;
                            }
                        } else {
                            anyApplied = true;
                        }
                    }
                }
            }

            // 3. Tiered OS thread priority ("hermit crab shell swapping"):
            //    RENDER_GRAPHICS (+2 HIGHEST) > AUDIO_REALTIME (+1 ABOVE_NORMAL) >
            //    SERVER_TICK (0 NORMAL, adaptive +1 on burst) > PHYSICS_SIMULATION (-1 BELOW_NORMAL) >
            //    COMPUTE_PARALLEL / DISTANT_HORIZONS (-2 LOWEST, HighQoS) >
            //    BACKGROUND_WORKER / IO_LOW_POWER (-2 LOWEST, EcoQoS).
            //    Lower tiers harvest every idle CPU cycle immediately while yielding instantaneously
            //    to higher tiers, DWM, HID input, and OS responsiveness (zero TIME_CRITICAL starvation!).
            if (MH_SET_THREAD_PRIORITY != null) {
                int prio = getRecommendedWinPriorityForRole(role);
                if (st.winPrio != prio) {
                    int ok = (int) MH_SET_THREAD_PRIORITY.invokeExact(hThread, prio);
                    if (ok != 0) {
                        st.winPrio = prio;
                        anyApplied = true;
                    }
                } else {
                    anyApplied = true;
                }
            }

            // 4. Windows MMCSS ("Games" / "Pro Audio"): NEVER register on pooled TBB worker threads!
            //    AvSetMmThreadCharacteristicsW("Games"/"Pro Audio") permanently locks the OS thread at
            //    real-time MMCSS priority (os_prio=15+), which freezes Windows/Browser/Task Manager when TBB
            //    workers later migrate into COMPUTE_ARENA and saturate all cores!
            //    Primary guard is explicit isPooledWorker flag from TbbTaskArena; thread-name check is backup.
            String curThreadName = Thread.currentThread().getName();
            boolean isTbbWorker = isPooledWorker
                    || (curThreadName != null && curThreadName.startsWith("JingZero-TbbWorker-"));
            if (!isTbbWorker) {
                if (role == ThreadRole.RENDER_GRAPHICS && !st.mmcssGames) {
                    boolean ok = net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                            .registerWindowsMmcssThread("Games");
                    if (ok) st.mmcssGames = true;
                    anyApplied |= ok;
                } else if (role == ThreadRole.AUDIO_REALTIME && !st.mmcssAudio) {
                    boolean ok = net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                            .registerWindowsMmcssThread("Pro Audio");
                    if (ok) st.mmcssAudio = true;
                    anyApplied |= ok;
                }
            }
            return anyApplied;
        } catch (Throwable t) {
            LOGGER.debug("[CpuThreadScheduler] applyRoleWindows({}) failed: {}", role, t.getMessage());
            return false;
        }
    }

    private static boolean applyLinuxNiceToCurrentThread(int desiredNice, boolean isPooledWorker) {
        if (MH_LINUX_GETTID == null || MH_LINUX_SETPRIORITY == null) {
            return false;
        }
        int safeNice = Math.max(-20, Math.min(19, desiredNice));
        int[] st = LINUX_NICE_STATE.get();
        if (st[0] == safeNice) {
            return true;
        }
        if (st[1] == safeNice) {
            return false;
        }
        try {
            int tid = (int) MH_LINUX_GETTID.invokeExact();
            if (tid <= 0) {
                return false;
            }
            // Guard against irreversible nice ratcheting on unprivileged pooled TBB worker threads:
            // without CAP_SYS_NICE / RLIMIT_NICE, raising nice from 0 -> +8/+12/+16 cannot be undone!
            if (isPooledWorker && safeNice > 0) {
                int cap = LINUX_NICE_LOWER_CAPABILITY.get();
                if (cap == 0) {
                    int probeCur = (MH_LINUX_GETPRIORITY != null)
                            ? (int) MH_LINUX_GETPRIORITY.invokeExact(LINUX_PRIO_PROCESS, tid)
                            : 0;
                    int raiseRc = (int) MH_LINUX_SETPRIORITY.invokeExact(LINUX_PRIO_PROCESS, tid, probeCur + 1);
                    if (raiseRc == 0) {
                        int lowerRc = (int) MH_LINUX_SETPRIORITY.invokeExact(LINUX_PRIO_PROCESS, tid, probeCur);
                        cap = (lowerRc == 0) ? 1 : -1;
                        st[0] = (lowerRc == 0) ? probeCur : (probeCur + 1);
                    } else {
                        cap = -1;
                    }
                    LINUX_NICE_LOWER_CAPABILITY.set(cap);
                }
                if (cap < 0) {
                    st[1] = safeNice;
                    return false;
                }
            }
            int rc = (int) MH_LINUX_SETPRIORITY.invokeExact(LINUX_PRIO_PROCESS, tid, safeNice);
            if (rc == 0) {
                st[0] = safeNice;
                st[1] = Integer.MIN_VALUE;
                return true;
            }
            st[1] = safeNice;
            if (MH_LINUX_GETPRIORITY != null) {
                st[0] = (int) MH_LINUX_GETPRIORITY.invokeExact(LINUX_PRIO_PROCESS, tid);
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean applyRoleLinux(ThreadRole role, boolean isPooledWorker) {
        boolean anyApplied = false;
        if (role == ThreadRole.RENDER_GRAPHICS || role == ThreadRole.AUDIO_REALTIME) {
            anyApplied |= net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                    .applyLinuxLowTimerSlack();
        }
        // Apply per-thread nice priority via setpriority(PRIO_PROCESS, tid, nice) — ONLY when gettid() > 0
        // so we strictly scope priority changes to this LWP/thread and never alter the whole JVM process.
        anyApplied |= applyLinuxNiceToCurrentThread(getRecommendedLinuxNiceForRole(role), isPooledWorker);
        if (MH_LINUX_SCHED_SETAFFINITY == null) return anyApplied;
        long mask = getAffinityMaskForRole(role);
        if (mask == 0L) return anyApplied;
        try (Arena local = TbbArena.ofConfined()) {
            MemorySegment cpuSet = local.allocate(128L, 8L);
            cpuSet.set(ValueLayout.JAVA_LONG, 0L, mask);
            int rc = (int) MH_LINUX_SCHED_SETAFFINITY.invokeExact(0, 128L, cpuSet.address());
            return anyApplied || (rc == 0);
        } catch (Throwable ignored) {
            return anyApplied;
        }
    }

    private static boolean applyRoleMacOs(ThreadRole role) {
        // Apple Silicon / macOS GCD QoS mapping with fine-grained relative priority inside each QoS class:
        // P-cores (USER_INTERACTIVE) vs balanced (USER_INITIATED) vs E-cores (UTILITY/BACKGROUND)
        int qosClass = getRecommendedMacOsQosClass(role);
        int relPrio = getRecommendedMacOsRelPrio(role);
        return net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                .applyMacOsThreadQoS(qosClass, relPrio);
    }

    /**
     * Returns {@code true} if {@code winPrio} is one of the 7 legal Win32 {@code SetThreadPriority}
     * constants ({@code -15, -2, -1, 0, +1, +2, +15}).
     */
    public static boolean isValidWindowsThreadPriority(int winPrio) {
        return winPrio == WIN_PRIO_IDLE
                || winPrio == WIN_PRIO_LOWEST
                || winPrio == WIN_PRIO_BELOW_NORMAL
                || winPrio == WIN_PRIO_NORMAL
                || winPrio == WIN_PRIO_ABOVE_NORMAL
                || winPrio == WIN_PRIO_HIGHEST
                || winPrio == WIN_PRIO_TIME_CRITICAL;
    }

    /**
     * Returns the safe, valid Win32 {@code SetThreadPriority} constant for {@code role}.
     * Explicitly avoids {@code TIME_CRITICAL (+15)} and {@code IDLE (-15)} to prevent OS/DWM/audio
     * starvation and mutex priority inversion.
     */
    public static int getRecommendedWinPriorityForRole(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS -> THREAD_PRIORITY_HIGHEST;           // +2 (strictly above audio/server/physics)
            case AUDIO_REALTIME -> THREAD_PRIORITY_ABOVE_NORMAL;       // +1 (above server/physics, below render)
            case SERVER_TICK_ADAPTIVE -> net.chiretallyn.jing_zero.server.tick.AdaptiveTickPriorityGovernor
                    .getInstance().getCurrentWorkerWindowsPriority();  // 0 (NORMAL), adaptive +1 on burst
            case PHYSICS_SIMULATION ->
                    THREAD_PRIORITY_BELOW_NORMAL;   // -1 (above compute/DH, below server/audio/render)
            case COMPUTE_PARALLEL, DISTANT_HORIZONS, BACKGROUND_WORKER, IO_LOW_POWER -> WIN_PRIO_LOWEST; // -2
        };
    }

    /**
     * Returns the tiered Linux {@code nice} priority ({@code [-20..+19]}) for {@code role}.
     * Negative values require {@code CAP_SYS_NICE} / {@code RLIMIT_NICE}; on unprivileged systems
     * {@code applyRoleLinux} gracefully skips rejected negative adjustments.
     */
    public static int getRecommendedLinuxNiceForRole(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS -> -8;
            case AUDIO_REALTIME -> -6;
            case SERVER_TICK_ADAPTIVE -> (net.chiretallyn.jing_zero.server.tick.AdaptiveTickPriorityGovernor
                    .getInstance().getCurrentWorkerWindowsPriority() > WIN_PRIO_NORMAL) ? -4 : -2;
            case PHYSICS_SIMULATION -> 0;
            case COMPUTE_PARALLEL -> 4;
            case DISTANT_HORIZONS -> 8;
            case BACKGROUND_WORKER -> 12;
            case IO_LOW_POWER -> 16;
        };
    }

    /**
     * Returns the Apple Grand Central Dispatch QoS class constant for {@code role}.
     */
    public static int getRecommendedMacOsQosClass(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS, AUDIO_REALTIME ->
                    0x21;                          // QOS_CLASS_USER_INTERACTIVE (P-cores)
            case SERVER_TICK_ADAPTIVE, PHYSICS_SIMULATION, COMPUTE_PARALLEL -> 0x19; // QOS_CLASS_USER_INITIATED
            case DISTANT_HORIZONS, BACKGROUND_WORKER -> 0x11;                      // QOS_CLASS_UTILITY (E-cores)
            case IO_LOW_POWER -> 0x09;                                             // QOS_CLASS_BACKGROUND
        };
    }

    /**
     * Returns the macOS relative priority offset ({@code [-15..0]}) inside the role's GCD QoS class.
     */
    public static int getRecommendedMacOsRelPrio(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS -> 0;
            case AUDIO_REALTIME -> -2;
            case SERVER_TICK_ADAPTIVE -> 0;
            case PHYSICS_SIMULATION -> -4;
            case COMPUTE_PARALLEL -> -8;
            case DISTANT_HORIZONS -> -2;
            case BACKGROUND_WORKER -> -8;
            case IO_LOW_POWER -> 0;
        };
    }

    /**
     * Dynamically adjusts the calling thread's Windows relative priority safely within
     * {@code [WIN_PRIO_BELOW_NORMAL (-1) .. WIN_PRIO_HIGHEST (+2)]}.
     */
    public static boolean applyDynamicWindowsThreadPriority(int winRelativePrio) {
        if (!IS_WINDOWS || MH_GET_CURRENT_THREAD == null || MH_SET_THREAD_PRIORITY == null) {
            return false;
        }
        int safePrio = Math.max(WIN_PRIO_BELOW_NORMAL, Math.min(WIN_PRIO_HIGHEST, winRelativePrio));
        WinThreadSchedState st = WIN_THREAD_STATE.get();
        if (st.winPrio == safePrio) {
            return true;
        }
        try {
            long hThread = (long) MH_GET_CURRENT_THREAD.invokeExact();
            int ok = (int) MH_SET_THREAD_PRIORITY.invokeExact(hThread, safePrio);
            if (ok != 0) {
                st.winPrio = safePrio;
                return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Cross-platform dynamic OS priority adjustment for adaptive roles (such as {@code SERVER_TICK_ADAPTIVE}).
     */
    public static boolean applyDynamicOsPriority(ThreadRole role, int winRelativePrio, boolean isPooledWorker) {
        if (IS_WINDOWS) {
            return applyDynamicWindowsThreadPriority(winRelativePrio);
        }
        if (IS_LINUX) {
            int nice = switch (winRelativePrio) {
                case WIN_PRIO_HIGHEST -> -6;
                case WIN_PRIO_ABOVE_NORMAL -> -4;
                case WIN_PRIO_NORMAL -> -2;
                case WIN_PRIO_BELOW_NORMAL -> 2;
                default -> 8;
            };
            return applyLinuxNiceToCurrentThread(nice, isPooledWorker);
        }
        if (HardwareMonitor.IS_MAC && role != null) {
            int qos = getRecommendedMacOsQosClass(role);
            int rel = (winRelativePrio >= WIN_PRIO_ABOVE_NORMAL) ? 0 : getRecommendedMacOsRelPrio(role);
            return net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                    .applyMacOsThreadQoS(qos, rel);
        }
        return false;
    }

    /**
     * Applies a pooled TBB worker's arena role (preserving its CPU Set soft focus &amp; HighQoS without MMCSS)
     * while capping Windows thread priority at {@code winPrio} (typically {@link #WIN_PRIO_LOWEST}).
     */
    public static boolean applyTbbWorkerRoleYielding(ThreadRole role, int winPrio) {
        boolean ok = applyRoleToCurrentThread(role, /*isPooledWorker=*/true);
        if (IS_WINDOWS && MH_GET_CURRENT_THREAD != null && MH_SET_THREAD_PRIORITY != null) {
            int safePrio = Math.max(WIN_PRIO_LOWEST, Math.min(WIN_PRIO_HIGHEST, winPrio));
            WinThreadSchedState st = WIN_THREAD_STATE.get();
            if (st.winPrio != safePrio) {
                try {
                    long hThread = (long) MH_GET_CURRENT_THREAD.invokeExact();
                    int res = (int) MH_SET_THREAD_PRIORITY.invokeExact(hThread, safePrio);
                    if (res != 0) {
                        st.winPrio = safePrio;
                        ok = true;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return ok;
    }

    /**
     * Configures a native TBB parallel worker thread for MAXIMUM flat throughput across ALL P+E compute cores
     * ({@code HighQoS}, full boost clocks) at Windows {@code THREAD_PRIORITY_LOWEST (-2)} so the Render Thread (+2),
     * Audio (+1), Server Thread (0), Vulkan driver (0), Windows DWM (+1), AND user browser tabs (-1) ALL preempt
     * TBB workers instantaneously (&lt;0.05ms) with ZERO OS/browser/game stutter!
     */
    public static boolean applyTbbWorkerMaxThroughputYieldingRole() {
        return applyTbbWorkerRoleYielding(ThreadRole.COMPUTE_PARALLEL, WIN_PRIO_LOWEST);
    }

    public static boolean pinCurrentThreadForRender() {
        return applyRoleToCurrentThread(ThreadRole.RENDER_GRAPHICS);
    }

    public static boolean pinCurrentThreadForAudio() {
        return applyRoleToCurrentThread(ThreadRole.AUDIO_REALTIME);
    }

    public static boolean pinCurrentThreadForPhysics() {
        return applyRoleToCurrentThread(ThreadRole.PHYSICS_SIMULATION);
    }

    public static boolean pinCurrentThreadForCompute() {
        return applyRoleToCurrentThread(ThreadRole.COMPUTE_PARALLEL);
    }

    public static boolean pinCurrentThreadForDistantHorizons() {
        return applyRoleToCurrentThread(ThreadRole.DISTANT_HORIZONS);
    }

    public static boolean pinCurrentThreadForBackground() {
        return applyRoleToCurrentThread(ThreadRole.BACKGROUND_WORKER);
    }

    public static boolean pinCurrentThreadForIo() {
        return applyRoleToCurrentThread(ThreadRole.IO_LOW_POWER);
    }

    /**
     * Returns the current OS logical processor ID executing this thread via bare-metal
     * {@code kernel32!GetCurrentProcessorNumber} (Windows) or {@code sched_getcpu} (Linux),
     * or {@code -1} if unavailable.
     */
    public static int getCurrentProcessorNumber() {
        try {
            if (IS_WINDOWS && MH_GET_CURRENT_PROCESSOR_NUMBER != null) {
                return (int) MH_GET_CURRENT_PROCESSOR_NUMBER.invokeExact();
            }
            if (IS_LINUX && MH_LINUX_SCHED_GETCPU != null) {
                return (int) MH_LINUX_SCHED_GETCPU.invokeExact();
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /**
     * Deterministic, safe translation between Java's 1..10 thread priority range and Windows'
     * safe relative thread priority band {@code [-2 .. +2]} (explicitly excluding {@code IDLE=-15}
     * and {@code TIME_CRITICAL=+15} to prevent DWM/audio starvation).
     */
    public static int mapJavaPriorityToWindowsRelative(int javaPriority) {
        int clamped = Math.max(Thread.MIN_PRIORITY, Math.min(Thread.MAX_PRIORITY, javaPriority));
        if (clamped <= 2) return WIN_PRIO_LOWEST;
        if (clamped <= 4) return WIN_PRIO_BELOW_NORMAL;
        if (clamped <= 6) return WIN_PRIO_NORMAL;
        if (clamped <= 8) return WIN_PRIO_ABOVE_NORMAL;
        return WIN_PRIO_HIGHEST;
    }

    /**
     * Per-OS-thread Win32 scheduler cache: eliminates redundant SetThreadPriority (4.12s VTune hotspot),
     * SetThreadInformation, and SetThreadSelectedCpuSets kernel syscalls on hot TBB arena re-entries!
     */
    private static final class WinThreadSchedState {
        int ecoState = -1;            // -1=unknown, 0=HighQoS, 1=EcoQoS
        long cpuSetsAddr = -1L;       // -1=unknown, 0=cleared
        int cpuSetsLen = -1;
        long affMask = -1L;           // -1=unknown
        int winPrio = Integer.MIN_VALUE;
        boolean mmcssGames = false;
        boolean mmcssAudio = false;
    }

    /**
     * Reads the calling thread's current Windows relative thread priority (or {@code 0} on non-Windows).
     */
    public static int getCurrentWindowsThreadPriority() {
        if (!IS_WINDOWS || MH_GET_CURRENT_THREAD == null || MH_GET_THREAD_PRIORITY == null) {
            return WIN_PRIO_NORMAL;
        }
        try {
            long hThread = (long) MH_GET_CURRENT_THREAD.invokeExact();
            return (int) MH_GET_THREAD_PRIORITY.invokeExact(hThread);
        } catch (Throwable ignored) {
            return WIN_PRIO_NORMAL;
        }
    }

    /**
     * Returns {@code true} when the host OS natively supports non-blocking <b>soft</b> core-focus
     * hinting (Windows 10/11 {@code SetThreadSelectedCpuSets} + QoS or macOS GCD QoS).
     * When {@code false} (legacy Windows, Wine, sandboxed kernels, or Linux without soft CPU sets),
     * {@link TbbTaskArena} automatically falls back to {@code tbbbind_2_5} {@code core_type} constraints.
     */
    public static boolean isSoftCoreFocusHintingAvailable() {
        if (IS_WINDOWS) {
            return MH_GET_CURRENT_THREAD != null
                    && MH_SET_THREAD_SELECTED_CPU_SETS != null
                    && CpuArchitecture.getAllCpuSetIds().length > 0;
        }
        return HardwareMonitor.IS_MAC;
    }

    public static long getAffinityMaskForRole(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS -> MASK_RENDER;
            case AUDIO_REALTIME -> MASK_AUDIO;
            case COMPUTE_PARALLEL, PHYSICS_SIMULATION, SERVER_TICK_ADAPTIVE -> MASK_COMPUTE;
            case DISTANT_HORIZONS, BACKGROUND_WORKER -> MASK_BACKGROUND;
            case IO_LOW_POWER -> MASK_IO;
        };
    }

    public static int getCpuSetCountForRole(ThreadRole role) {
        return getCpuSetLength(role);
    }

    private static MemorySegment getCpuSetSegment(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS -> CPU_SETS_RENDER;
            case AUDIO_REALTIME -> CPU_SETS_AUDIO;
            case COMPUTE_PARALLEL, PHYSICS_SIMULATION, SERVER_TICK_ADAPTIVE -> CPU_SETS_COMPUTE;
            case DISTANT_HORIZONS, BACKGROUND_WORKER -> CPU_SETS_BACKGROUND;
            case IO_LOW_POWER -> CPU_SETS_IO;
        };
    }

    private static int getCpuSetLength(ThreadRole role) {
        return switch (role) {
            case RENDER_GRAPHICS -> CPU_SETS_RENDER_LEN;
            case AUDIO_REALTIME -> CPU_SETS_AUDIO_LEN;
            case COMPUTE_PARALLEL, PHYSICS_SIMULATION, SERVER_TICK_ADAPTIVE -> CPU_SETS_COMPUTE_LEN;
            case DISTANT_HORIZONS, BACKGROUND_WORKER -> CPU_SETS_BACKGROUND_LEN;
            case IO_LOW_POWER -> CPU_SETS_IO_LEN;
        };
    }

    public enum ThreadRole {
        /**
         * Tier 1: Main RenderThread, Vulkan submission, Skia UI, TBB RENDER_ARENA: soft P-Core focus, HighQoS.
         */
        RENDER_GRAPHICS,
        /**
         * Tier 2: Miniaudio WASAPI/PipeWire/CoreAudio, Embree 4 CPU ART, TBB AUDIO_ARENA: soft P-Core focus, HighQoS.
         */
        AUDIO_REALTIME,
        /**
         * Tier 3: Multithreaded Server Tick 4-Color DAG workers: P+E work-stealing with AdaptiveTickPriorityGovernor boost.
         */
        SERVER_TICK_ADAPTIVE,
        /**
         * Tier 4: BEPU physics, OpenVKL volumetrics, active block edits: P+E Compute tiles, HighQoS, BELOW_NORMAL (-1).
         */
        PHYSICS_SIMULATION,
        /**
         * Tier 5: Chunk meshing, shaderc JIT, KTX2 decode, worldgen, TBB COMPUTE_ARENA: P+E Compute tiles, HighQoS, LOWEST (-2).
         */
        COMPUTE_PARALLEL,
        /**
         * Tier 6: Distant Horizons LOD sampling &amp; meshing, TBB DISTANT_HORIZONS_ARENA: soft E-Core focus, HighQoS, LOWEST (-2).
         */
        DISTANT_HORIZONS,
        /**
         * Tier 7: Async background prep, Repair AI, VRAM cleaner, F3/Telemetry, TBB BACKGROUND_ARENA: soft E-Core focus, EcoQoS.
         */
        BACKGROUND_WORKER,
        /**
         * Tier 8: Disk/SQLite WAL/HardwareSensors, TBB IO_ARENA &amp; LOW_POWER_ISLAND_ARENA: soft LP-E/E-Core focus, EcoQoS.
         */
        IO_LOW_POWER
    }
}
