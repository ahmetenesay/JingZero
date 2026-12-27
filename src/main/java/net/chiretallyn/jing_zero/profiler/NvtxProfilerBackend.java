package net.chiretallyn.jing_zero.profiler;

import net.chiretallyn.nvtx.Nvtx;
import net.chiretallyn.nvtx.NvtxLoader;
import net.chiretallyn.nvtx.nvtx_h;
import net.chiretallyn.nvtx.types.nvtxEventAttributes_v2;
import net.chiretallyn.nvtx.types.nvtxMessageValue_t;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Complete NVIDIA NVTX v3 + Nsight Systems ({@code nsys}) integration backend:
 * <ul>
 *   <li>In-process NVTX v3 domains, registered strings, pre-allocated ARGB-colored
 *       {@code nvtxEventAttributes_v2} structs, zero-allocation push/pop ranges, markers,
 *       cross-thread capture-range triggers ({@code JZ_CAPTURE_SESSION@JZ_CAPTURE}), and
 *       native OS thread naming via Win32 {@code GetCurrentThreadId}.</li>
 *   <li>Automatic detection &amp; live driving of active {@code nsys} interactive sessions
 *       ({@code nsys start --session=<name> -o <file>} / {@code nsys stop --session=<name>})
 *       producing {@code .nsys-rep} GPU+Vulkan+NVTX captures openable directly in Nsight Systems GUI.</li>
 * </ul>
 */
public final class NvtxProfilerBackend {

    public static final String CAPTURE_RANGE_NAME = "JZ_CAPTURE_SESSION";
    public static final String PREFERRED_NSYS_SESSION = "jingzero";
    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler-NVTX");

    private final Arena arena = Arena.ofShared();
    private final MemorySegment[] domainHandles = new MemorySegment[ProfilerDomain.VALUES.length];
    @SuppressWarnings("unchecked")
    private final ConcurrentHashMap<String, MemorySegment>[] eventAttrByDomain =
            new ConcurrentHashMap[ProfilerDomain.VALUES.length];
    private final AtomicBoolean captureRunning = new AtomicBoolean(false);
    private volatile boolean initialized = false;
    private volatile boolean nativeReady = false;
    private volatile MethodHandle win32GetCurrentThreadId = null;
    private volatile long activeCaptureRangeId = 0L;
    private volatile String activeNsysSession = null;
    private volatile Path activeNsysCli = null;
    private volatile Path activeOutputPrefix = null;
    private volatile Thread activeStarterThread = null;

    public NvtxProfilerBackend() {
        for (int i = 0; i < eventAttrByDomain.length; i++) {
            eventAttrByDomain[i] = new ConcurrentHashMap<>(32);
        }
    }

    /**
     * Parses the stdout table of {@code nsys sessions list} (e.g. Windows Nsight Systems 2025.5.2:
     * {@code ID TIME STATE LAUNCH NAME -> 1011248 00:02 Launched 1 jingzero}) and returns the active
     * session name (preferring {@link #PREFERRED_NSYS_SESSION}), or {@code null} if none exist.
     */
    public static String parseActiveNsysSessionOutput(String out) {
        if (out == null || out.isBlank()) return null;
        int nameColIdx = -1;
        int stateColIdx = -1;
        String firstSession = null;
        for (String rawLine : out.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("---") || line.startsWith("===")
                    || line.toLowerCase(Locale.ROOT).contains("no active sessions")) {
                continue;
            }
            String[] cols = line.split("\\s+");
            if (cols[0].equalsIgnoreCase("ID")) {
                for (int c = 0; c < cols.length; c++) {
                    if (cols[c].equalsIgnoreCase("NAME")) {
                        nameColIdx = c;
                    } else if (cols[c].equalsIgnoreCase("STATE")) {
                        stateColIdx = c;
                    }
                }
                continue;
            }
            if (cols.length >= 2) {
                if (stateColIdx >= 0 && stateColIdx < cols.length) {
                    String st = cols[stateColIdx].trim().toLowerCase(Locale.ROOT);
                    if (st.equals("exited") || st.equals("stopped") || st.equals("terminated")
                            || st.equals("finished") || st.equals("failed") || st.equals("dead")) {
                        continue;
                    }
                }
                String candidate;
                if (nameColIdx >= 0 && nameColIdx < cols.length) {
                    candidate = cols[nameColIdx].trim();
                } else {
                    // Fallback: NAME is the last column in modern nsys ("ID TIME STATE LAUNCH NAME")
                    candidate = cols[cols.length - 1].trim();
                }
                if (candidate.isEmpty() || candidate.contains(":") || candidate.startsWith("===")) {
                    continue;
                }
                if (candidate.equalsIgnoreCase(PREFERRED_NSYS_SESSION)) {
                    return candidate;
                }
                if (firstSession == null) {
                    firstSession = candidate;
                }
            }
        }
        return firstSession;
    }

    /**
     * Queries {@code nsys sessions list} and returns the active session name (preferring {@code jingzero}),
     * or {@code null} if no interactive Nsight Systems launch session is active.
     */
    public static String detectActiveNsysSession(Path nsysCli) {
        if (nsysCli == null || !Files.isRegularFile(nsysCli)) return null;
        try {
            Process p = new ProcessBuilder(nsysCli.toString(), "sessions", "list")
                    .redirectErrorStream(true).start();
            byte[] bytes = p.getInputStream().readAllBytes();
            boolean finished = p.waitFor(8, TimeUnit.SECONDS);
            if (!finished || p.exitValue() != 0) {
                return null;
            }
            return parseActiveNsysSessionOutput(new String(bytes, StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            return null;
        }
    }

    public synchronized boolean init() {
        if (initialized) {
            return nativeReady;
        }
        initialized = true;
        resolveOsThreadIdHandle();
        if (!NvtxLoader.isEnabled()) {
            LOGGER.info("[NVTX] Native NVTX3 bindings disabled (launch with -Djz.profile=true to enable).");
            return false;
        }
        try {
            NvtxLoader.load();
            if (!NvtxLoader.isLoaded()) {
                return false;
            }
            for (ProfilerDomain dom : ProfilerDomain.VALUES) {
                try {
                    MemorySegment nameSeg = arena.allocateFrom(dom.domainName());
                    domainHandles[dom.ordinal()] = nvtx_h.nvtxDomainCreateA(nameSeg);
                } catch (Throwable ignored) {
                    domainHandles[dom.ordinal()] = MemorySegment.NULL;
                }
            }
            this.nativeReady = true;
            LOGGER.info("[NVTX] NVTX v3 native runtime initialized (path={}, domains={}).",
                    NvtxLoader.getLoadedPath(), ProfilerDomain.VALUES.length);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[NVTX] Native NVTX3 runtime unavailable: {}", t.getMessage());
            this.nativeReady = false;
            return false;
        }
    }

    private void resolveOsThreadIdHandle() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return;
        }
        try {
            SymbolLookup k32 = SymbolLookup.libraryLookup("kernel32.dll", arena);
            Optional<MemorySegment> sym = k32.find("GetCurrentThreadId");
            if (sym.isPresent()) {
                this.win32GetCurrentThreadId = Linker.nativeLinker().downcallHandle(
                        sym.get(), FunctionDescriptor.of(ValueLayout.JAVA_INT));
            }
        } catch (Throwable ignored) {
            this.win32GetCurrentThreadId = null;
        }
    }

    private int currentOsThreadId() {
        MethodHandle mh = this.win32GetCurrentThreadId;
        if (mh != null) {
            try {
                return (int) mh.invokeExact();
            } catch (Throwable ignored) {
            }
        }
        return (int) Thread.currentThread().threadId();
    }

    public boolean isNativeReady() {
        return nativeReady;
    }

    public boolean isCaptureRunning() {
        return captureRunning.get();
    }

    public Path getActiveOutputPrefix() {
        return activeOutputPrefix;
    }

    public void beginRange(ProfilerDomain domain, String name) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        MemorySegment attr = getOrCreateEventAttributes(domain, dom, name);
        if (attr == null || attr.address() == 0L) return;
        try {
            if (dom != null && dom.address() != 0L) {
                Nvtx.nvtxDomainRangePushEx(dom, attr);
            } else {
                Nvtx.nvtxRangePushEx(attr);
            }
        } catch (Throwable ignored) {
        }
    }

    public void endRange(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        try {
            if (dom != null && dom.address() != 0L) {
                Nvtx.nvtxDomainRangePop(dom);
            } else {
                Nvtx.nvtxRangePop();
            }
        } catch (Throwable ignored) {
        }
    }

    public void mark(ProfilerDomain domain, String name) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        MemorySegment attr = getOrCreateEventAttributes(domain, dom, name);
        if (attr == null || attr.address() == 0L) return;
        try {
            if (dom != null && dom.address() != 0L) {
                Nvtx.nvtxDomainMarkEx(dom, attr);
            } else {
                Nvtx.nvtxMarkEx(attr);
            }
        } catch (Throwable ignored) {
        }
    }

    public void nameCurrentThread(String threadName) {
        if (!nativeReady || threadName == null || threadName.isBlank()) return;
        try (Arena tmp = Arena.ofConfined()) {
            Nvtx.nvtxNameOsThreadA(currentOsThreadId(), tmp.allocateFrom(threadName));
        } catch (Throwable ignored) {
        }
    }

    private MemorySegment getOrCreateEventAttributes(ProfilerDomain domain, MemorySegment domHandle, String name) {
        if (domain == null || name == null) return MemorySegment.NULL;
        return eventAttrByDomain[domain.ordinal()].computeIfAbsent(name, k -> {
            try {
                MemorySegment attrs = nvtxEventAttributes_v2.allocate(arena);
                nvtxEventAttributes_v2.version(attrs, (short) Nvtx.NVTX_VERSION());
                nvtxEventAttributes_v2.size(attrs, (short) nvtxEventAttributes_v2.layout().byteSize());
                nvtxEventAttributes_v2.colorType(attrs, Nvtx.NVTX_COLOR_ARGB());
                nvtxEventAttributes_v2.color(attrs, domain.argbColor());

                MemorySegment asciiSeg = arena.allocateFrom(k);
                MemorySegment regHandle = MemorySegment.NULL;
                if (domHandle != null && domHandle.address() != 0L) {
                    try {
                        regHandle = Nvtx.nvtxDomainRegisterStringA(domHandle, asciiSeg);
                    } catch (Throwable ignored) {
                        regHandle = MemorySegment.NULL;
                    }
                }
                if (regHandle != null && regHandle.address() != 0L) {
                    nvtxEventAttributes_v2.messageType(attrs, Nvtx.NVTX_MESSAGE_TYPE_REGISTERED());
                    nvtxMessageValue_t.registered(nvtxEventAttributes_v2.message(attrs), regHandle);
                } else {
                    nvtxEventAttributes_v2.messageType(attrs, Nvtx.NVTX_MESSAGE_TYPE_ASCII());
                    nvtxMessageValue_t.ascii(nvtxEventAttributes_v2.message(attrs), asciiSeg);
                }
                return attrs;
            } catch (Throwable ignored) {
                return MemorySegment.NULL;
            }
        });
    }

    /**
     * Starts an NVTX capture session:
     * <ol>
     *   <li>Starts cross-thread NVTX range {@code JZ_CAPTURE_SESSION@JZ_CAPTURE} (triggers Nsight Systems
     *       {@code --capture-range=nvtx --nvtx-capture="JZ_CAPTURE_SESSION@JZ_CAPTURE"} automatically).</li>
     *   <li>If an interactive {@code nsys} session is active (e.g. launched via {@code ./gradlew runClientNsys}),
     *       invokes {@code nsys start --session=<name> -o <outputPrefix>} to record a real {@code .nsys-rep}.</li>
     * </ol>
     */
    public synchronized boolean startCapture(Path outputPrefix, Consumer<String> feedback) {
        if (!captureRunning.compareAndSet(false, true)) {
            feedback.accept(JzProfilerCliFormatter.warning("NVTX ZATEN KAYITTA",
                    JzProfilerCliFormatter.kv("Hedef", "\u00a7e", JzProfilerCliFormatter.shortenPath(activeOutputPrefix))));
            return false;
        }
        this.activeOutputPrefix = outputPrefix.toAbsolutePath().normalize();
        this.activeNsysSession = null;
        this.activeNsysCli = null;

        try {
            if (activeOutputPrefix.getParent() != null) {
                Files.createDirectories(activeOutputPrefix.getParent());
            }
        } catch (Throwable ignored) {
        }

        // 1. Start cross-thread NVTX capture-range marker (works across Start/Stop threads!)
        if (nativeReady) {
            try {
                ProfilerDomain capDom = ProfilerDomain.JZ_CAPTURE;
                MemorySegment dom = domainHandles[capDom.ordinal()];
                MemorySegment attr = getOrCreateEventAttributes(capDom, dom, CAPTURE_RANGE_NAME);
                if (dom != null && dom.address() != 0L) {
                    this.activeCaptureRangeId = Nvtx.nvtxDomainRangeStartEx(dom, attr);
                } else {
                    this.activeCaptureRangeId = Nvtx.nvtxRangeStartEx(attr);
                }
            } catch (Throwable t) {
                LOGGER.warn("[NVTX] Failed pushing capture range marker: {}", t.getMessage());
            }
        }

        // 2. Detect active interactive nsys session asynchronously so client render thread never stalls
        Optional<Path> nsysOpt = ProfilerTool.resolveNsysCli();
        if (nsysOpt.isPresent()) {
            Path nsysCli = nsysOpt.get();
            this.activeNsysCli = nsysCli;
            Thread starter = new Thread(() -> {
                String sessionName = detectActiveNsysSession(nsysCli);
                if (sessionName != null && captureRunning.get()) {
                    Path logFile = activeOutputPrefix.getParent().resolve(activeOutputPrefix.getFileName() + "_nsys.log");
                    String gpuName = String.valueOf(net.chiretallyn.jing_zero.hardware.HardwareMonitor.gpuName).toUpperCase(Locale.ROOT);
                    String metricsSet = null;
                    if (gpuName.contains("RTX 30") || gpuName.contains("A2000") || gpuName.contains("A4000") || gpuName.contains("A5000") || gpuName.contains("A6000")) {
                        metricsSet = "ga10x-gfxt"; // Ampere GA10x Graphics Throughput (SM, RT, Raster/ROP, Tensor, FP16/32, L1/L2, DRAM)
                    } else if (gpuName.contains("RTX 40") || gpuName.contains("ADA")) {
                        metricsSet = "ad10x-gfxt";
                    } else if (gpuName.contains("RTX 20") || gpuName.contains("TITAN RTX")) {
                        metricsSet = "tu10x-gfxt";
                    } else if (gpuName.contains("RTX 50")) {
                        metricsSet = "gb20x";
                    }

                    boolean isWindowsOs = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
                    java.util.ArrayList<String> tier1 = new java.util.ArrayList<>(List.of(
                            nsysCli.toString(), "start", "--session=" + sessionName,
                            "--gpu-metrics-devices=all", "--gpu-metrics-frequency=10000",
                            "--sample=process-tree", "--cpuctxsw=process-tree",
                            "--backtrace=" + (isWindowsOs ? "auto" : "lbr"),
                            "--force-overwrite=true", "-o", activeOutputPrefix.toString()));
                    java.util.ArrayList<String> tier2 = new java.util.ArrayList<>(List.of(
                            nsysCli.toString(), "start", "--session=" + sessionName,
                            "--gpu-metrics-devices=all", "--gpu-metrics-frequency=10000",
                            "--sample=none", "--cpuctxsw=none", "--backtrace=none",
                            "--force-overwrite=true", "-o", activeOutputPrefix.toString()));
                    if (metricsSet != null) {
                        tier1.add(4, "--gpu-metrics-set=" + metricsSet);
                        tier2.add(4, "--gpu-metrics-set=" + metricsSet);
                    }
                    List<String> tier3 = List.of(
                            nsysCli.toString(), "start", "--session=" + sessionName,
                            "--sample=process-tree", "--cpuctxsw=process-tree", "--backtrace=auto",
                            "--force-overwrite=true", "-o", activeOutputPrefix.toString());
                    List<String> tier4 = List.of(
                            nsysCli.toString(), "start", "--session=" + sessionName,
                            "--sample=none", "--cpuctxsw=none", "--backtrace=none",
                            "--force-overwrite=true", "-o", activeOutputPrefix.toString());

                    List<List<String>> tiers = List.of(tier1, tier2, tier3, tier4);
                    String[] tierModes = {
                            "GPU Silikon 10kHz (" + (metricsSet != null ? metricsSet : "auto") + ") + CPU " + (isWindowsOs ? "Auto" : "LBR") + " + Vulkan",
                            "GPU Silikon 10kHz (" + (metricsSet != null ? metricsSet : "auto") + ") + Vulkan + NVTX",
                            "CPU Process-Tree + Vulkan + NVTX (GPU sayaç yetkisi kapalı)",
                            "Vulkan + NVTX + GPU Pass (Donanım sayaç yetkisi kapalı)"
                    };

                    try {
                        Files.deleteIfExists(logFile);
                        Files.writeString(logFile,
                                "[JingZero-Nsys] session=" + sessionName + " gpu=" + gpuName + " metricsSet=" + metricsSet + System.lineSeparator(),
                                StandardCharsets.UTF_8,
                                java.nio.file.StandardOpenOption.CREATE,
                                java.nio.file.StandardOpenOption.APPEND);
                    } catch (Throwable ignored) {
                    }

                    int startedTier = -1;
                    int lastCode = -1;
                    for (int t = 0; t < tiers.size() && captureRunning.get(); t++) {
                        try {
                            Files.writeString(logFile,
                                    "=== Tier " + (t + 1) + "/" + tiers.size() + ": " + tierModes[t] + " ===" + System.lineSeparator()
                                            + "CMD: " + String.join(" ", tiers.get(t)) + System.lineSeparator(),
                                    StandardCharsets.UTF_8,
                                    java.nio.file.StandardOpenOption.CREATE,
                                    java.nio.file.StandardOpenOption.APPEND);
                        } catch (Throwable ignored) {
                        }
                        try {
                            Process p = new ProcessBuilder(tiers.get(t))
                                    .redirectErrorStream(true)
                                    .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()))
                                    .start();
                            boolean done = p.waitFor(15, TimeUnit.SECONDS);
                            lastCode = done ? p.exitValue() : -1;
                            try {
                                Files.writeString(logFile,
                                        "EXIT=" + lastCode + System.lineSeparator(),
                                        StandardCharsets.UTF_8,
                                        java.nio.file.StandardOpenOption.CREATE,
                                        java.nio.file.StandardOpenOption.APPEND);
                            } catch (Throwable ignored) {
                            }
                            if (lastCode == 0) {
                                startedTier = t;
                                break;
                            }
                            LOGGER.warn("[NVTX] nsys start tier {} ({}) exited with code {} (check {})",
                                    t + 1, tierModes[t], lastCode, logFile);
                        } catch (Throwable ex) {
                            LOGGER.warn("[NVTX] nsys start tier {} failed: {}", t + 1, ex.getMessage());
                        }
                    }

                    if (startedTier >= 0) {
                        this.activeNsysSession = sessionName;
                        LOGGER.info("[NVTX] Nsight Systems session '{}' recording [tier={}] -> {}.nsys-rep",
                                sessionName, tierModes[startedTier], activeOutputPrefix);
                        if (startedTier >= 2) {
                            feedback.accept(JzProfilerCliFormatter.started("NVTX / Nsight Systems",
                                    JzProfilerCliFormatter.kv("Oturum", "\u00a7b", sessionName)
                                            + " \u00a78\u2502 " + JzProfilerCliFormatter.kv("Mod", "\u00a7e", tierModes[startedTier]),
                                    "\u00a7e10kHz GPU Silikon sayaçları için NVIDIA Denetim Masası > Geliştirici > GPU Performans Sayaçlarına İzin Ver açın.",
                                    JzProfilerCliFormatter.kv("Çıktı", "\u00a7e", activeOutputPrefix.getFileName() + ".nsys-rep"),
                                    JzProfilerCliFormatter.kv("Durdur", "\u00a7a", "/jz profiler nvtx stop")));
                        } else {
                            feedback.accept(JzProfilerCliFormatter.started("NVTX / Nsight Systems (Donanım)",
                                    JzProfilerCliFormatter.kv("Oturum", "\u00a7b", sessionName)
                                            + " \u00a78\u2502 " + JzProfilerCliFormatter.kv("Mod", "\u00a7a", tierModes[startedTier]),
                                    JzProfilerCliFormatter.kv("Çıktı", "\u00a7e", activeOutputPrefix.getFileName() + ".nsys-rep"),
                                    JzProfilerCliFormatter.kv("Durdur", "\u00a7a", "/jz profiler nvtx stop")));
                        }
                    } else {
                        feedback.accept(JzProfilerCliFormatter.warning("NSYS BAŞLATILAMADI (NVTX AKTİF)",
                                JzProfilerCliFormatter.kv("Çıkış Kodu", "\u00a7e", Integer.toString(lastCode)),
                                JzProfilerCliFormatter.kv("Log", "\u00a77", JzProfilerCliFormatter.shortenPath(logFile)),
                                "\u00a77NVTX işaretleyicileri ve JSON timeline kaydı devam ediyor."));
                    }
                } else {
                    feedback.accept(JzProfilerCliFormatter.started("NVTX + Perfetto JSON",
                            JzProfilerCliFormatter.kv("Çıktı", "\u00a7e", activeOutputPrefix.getFileName() + "_timeline.json"),
                            "\u00a7eAktif 'nsys launch' oturumu bulunamadı.",
                            "\u00a77Tam .nsys-rep için: \u00a7f./gradlew runClientNsys"));
                }
            }, "JZ-Nsys-Starter");
            starter.setDaemon(true);
            this.activeStarterThread = starter;
            starter.start();
        } else {
            feedback.accept(JzProfilerCliFormatter.started("NVTX + Perfetto JSON",
                    JzProfilerCliFormatter.kv("Çıktı", "\u00a7e", activeOutputPrefix.getFileName() + "_timeline.json"),
                    "\u00a77nsys.exe bulunamadı; yalnızca JSON + GPU Pass raporu yazılacak."));
        }
        return true;
    }

    /**
     * Stops the NVTX capture session and finalizes {@code .nsys-rep} if an interactive {@code nsys} session is active.
     */
    public synchronized boolean stopCapture(Consumer<String> feedback, Runnable onComplete) {
        if (!captureRunning.compareAndSet(true, false)) {
            feedback.accept(JzProfilerCliFormatter.warning("AKTİF NVTX KAYDI YOK",
                    "\u00a77Başlatmak için: \u00a7f/jz profiler nvtx start"));
            return false;
        }

        // 1. End cross-thread NVTX capture range immediately
        long rangeId = this.activeCaptureRangeId;
        this.activeCaptureRangeId = 0L;
        if (nativeReady && rangeId != 0L) {
            try {
                MemorySegment dom = domainHandles[ProfilerDomain.JZ_CAPTURE.ordinal()];
                if (dom != null && dom.address() != 0L) {
                    Nvtx.nvtxDomainRangeEnd(dom, rangeId);
                } else {
                    Nvtx.nvtxRangeEnd(rangeId);
                }
            } catch (Throwable ignored) {
            }
        }

        final Thread starterToJoin = this.activeStarterThread;
        final Path nsysCli = this.activeNsysCli;
        final Path outPrefix = this.activeOutputPrefix;
        this.activeStarterThread = null;

        Thread stopper = new Thread(() -> {
            try {
                if (starterToJoin != null) {
                    try {
                        starterToJoin.join(10_000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
                String sessionName = this.activeNsysSession;
                this.activeNsysSession = null;
                if (sessionName != null && nsysCli != null) {
                    feedback.accept(JzProfilerCliFormatter.stopping("Nsight Systems",
                            JzProfilerCliFormatter.kv("Oturum", "\u00a7b", sessionName)));
                    Process p = new ProcessBuilder(
                            nsysCli.toString(),
                            "stop",
                            "--session=" + sessionName
                    ).redirectErrorStream(true).start();
                    byte[] stopOut = p.getInputStream().readAllBytes();
                    boolean stopDone = p.waitFor(45, TimeUnit.SECONDS);
                    int stopCode = stopDone ? p.exitValue() : -1;
                    if (stopCode != 0) {
                        LOGGER.warn("[NVTX] nsys stop --session={} exited with code {}: {}",
                                sessionName, stopCode, new String(stopOut, StandardCharsets.UTF_8).trim());
                    }
                    feedback.accept(JzProfilerCliFormatter.saved("Nsight Systems",
                            JzProfilerCliFormatter.kv("Rapor", "\u00a7e", outPrefix.getFileName() + ".nsys-rep"),
                            JzProfilerCliFormatter.kv("Dizin", "\u00a77", JzProfilerCliFormatter.shortenPath(outPrefix.getParent()))));
                }
                if (outPrefix != null && outPrefix.getParent() != null) {
                    Path gpuReport = outPrefix.getParent().resolve(outPrefix.getFileName() + "_gpu_passes.txt");
                    if (net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.getInstance().writeReport(gpuReport)) {
                        feedback.accept(JzProfilerCliFormatter.saved("GPU Pass Raporu",
                                JzProfilerCliFormatter.kv("Dosya", "\u00a7d", String.valueOf(gpuReport.getFileName()))));
                    }
                }
                if (onComplete != null) {
                    onComplete.run();
                }
            } catch (Throwable t) {
                LOGGER.error("[NVTX] Error stopping capture", t);
                feedback.accept(JzProfilerCliFormatter.error("NVTX DURDURMA HATASI",
                        JzProfilerCliFormatter.kv("Hata", "\u00a7c", String.valueOf(t.getMessage()))));
            }
        }, "JZ-Nsys-Stopper");
        stopper.setDaemon(true);
        stopper.start();
        return true;
    }

    public void shutdownSync() {
        if (!captureRunning.compareAndSet(true, false)) {
            return;
        }
        long rangeId = this.activeCaptureRangeId;
        this.activeCaptureRangeId = 0L;
        if (nativeReady && rangeId != 0L) {
            try {
                MemorySegment dom = domainHandles[ProfilerDomain.JZ_CAPTURE.ordinal()];
                if (dom != null && dom.address() != 0L) {
                    Nvtx.nvtxDomainRangeEnd(dom, rangeId);
                } else {
                    Nvtx.nvtxRangeEnd(rangeId);
                }
            } catch (Throwable ignored) {
            }
        }
        String sessionName = this.activeNsysSession;
        Path nsysCli = this.activeNsysCli;
        this.activeNsysSession = null;
        if (sessionName != null && nsysCli != null) {
            try {
                new ProcessBuilder(nsysCli.toString(), "stop", "--session=" + sessionName)
                        .redirectErrorStream(true).start().waitFor(15, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
            }
        }
    }
}
