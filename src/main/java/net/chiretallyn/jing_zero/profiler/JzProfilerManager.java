package net.chiretallyn.jing_zero.profiler;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * <h1>JzProfilerManager</h1>
 * Unified, low-overhead profiling coordinator integrating:
 * <ul>
 *   <li><b>Intel VTune Profiler</b> (ITT tasks, frames, markers, counters, thread naming, CLI {@code .vtune} capture)</li>
 *   <li><b>Intel Advisor</b> (ITT tasks, frames, model sites/tasks, thread naming, CLI {@code .advixeproj} survey capture)</li>
 *   <li><b>NVIDIA NVTX v3 / Nsight Systems</b> (colored domains, registered strings, push/pop ranges, markers,
 *       cross-thread {@code JZ_CAPTURE_SESSION@JZ_CAPTURE} trigger, interactive {@code nsys} {@code .nsys-rep} capture)</li>
 *   <li><b>Companion Perfetto / Chrome-Trace JSON &amp; Hotspot Summary</b> (always produced per capture session)</li>
 * </ul>
 * <p>
 * When no native profiler backend is enabled via JVM flags (e.g. {@code -Djz.profile=true}) and no
 * capture session is active, {@link #begin(ProfilerDomain, String)} and
 * {@link #end(ProfilerDomain, long, String)} short-circuit on a single volatile check with near-zero cost.
 */
public final class JzProfilerManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler");
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final ProfilerTool[] ALL_TOOLS = ProfilerTool.values();
    private static final JzProfilerManager INSTANCE = new JzProfilerManager();

    private final VtuneProfilerBackend vtune = new VtuneProfilerBackend();
    private final AdvisorProfilerBackend advisor = new AdvisorProfilerBackend();
    private final NvtxProfilerBackend nvtx = new NvtxProfilerBackend();

    private final TraceTimelineRecorder[] timelineRecorders = new TraceTimelineRecorder[ALL_TOOLS.length];
    private final EnumMap<ProfilerTool, Path> activePrefixes = new EnumMap<>(ProfilerTool.class);

    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final AtomicBoolean shutdownHookInstalled = new AtomicBoolean(false);

    private volatile boolean anyNativeReady = false;
    private volatile boolean anyTimelineRecording = false;

    private JzProfilerManager() {
        for (int i = 0; i < ALL_TOOLS.length; i++) {
            timelineRecorders[i] = new TraceTimelineRecorder();
        }
    }

    public static JzProfilerManager getInstance() {
        return INSTANCE;
    }

    /**
     * Initializes enabled native profiling runtimes (VTune, Advisor, NVTX) strictly respecting
     * JVM system properties ({@code -Djz.profile=true}, {@code -Djz.vtune=...}, etc.).
     * Safe to invoke multiple times.
     */
    public void init() {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        boolean vOk = vtune.init();
        boolean aOk = advisor.init();
        boolean nOk = nvtx.init();
        this.anyNativeReady = vOk || aOk || nOk;

        nameCurrentThread(Thread.currentThread().getName());
        installShutdownHook();

        LOGGER.info("[JzProfiler] Initialized | native(vtune={}, advisor={}, nvtx={}) | CLI(vtune={}, advisor={}, nsys={}, ncu={}) | outDir={}",
                vOk, aOk, nOk,
                ProfilerTool.resolveVtuneCli().map(Path::toString).orElse("NOT_FOUND"),
                ProfilerTool.resolveAdvisorCli().map(Path::toString).orElse("NOT_FOUND"),
                ProfilerTool.resolveNsysCli().map(Path::toString).orElse("NOT_FOUND"),
                ProfilerTool.resolveNcuCli().map(Path::toString).orElse("NOT_FOUND"),
                getOutputDirectory());
    }

    private void installShutdownHook() {
        if (!shutdownHookInstalled.compareAndSet(false, true)) {
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdownAllSessionsSync, "JZ-Profiler-Shutdown"));
    }

    public Path getOutputDirectory() {
        String custom = System.getProperty("jz.profiler.out");
        if (custom != null && !custom.isBlank()) {
            return Path.of(custom.trim()).toAbsolutePath().normalize();
        }
        return Path.of("profiler").toAbsolutePath().normalize();
    }

    public VtuneProfilerBackend vtune() {
        return vtune;
    }

    public AdvisorProfilerBackend advisor() {
        return advisor;
    }

    public NvtxProfilerBackend nvtx() {
        return nvtx;
    }

    public boolean isAnyNativeReady() {
        return anyNativeReady;
    }

    public boolean isAnyTimelineRecording() {
        return anyTimelineRecording;
    }

    // =========================================================================
    // HOT-PATH INSTRUMENTATION API (Zero heap allocations)
    // =========================================================================

    /**
     * Begins a profiled task/range across VTune ITT, Advisor ITT, NVTX v3, and any active
     * Perfetto timeline capture.
     *
     * @return start timestamp in nanoseconds (only sampled when timeline recording is active; {@code 0L} otherwise)
     */
    public long begin(ProfilerDomain domain, String taskName) {
        boolean nativeOn = this.anyNativeReady;
        boolean traceOn = this.anyTimelineRecording;
        if (!nativeOn && !traceOn) {
            return 0L;
        }
        if (nativeOn) {
            vtune.beginTask(domain, taskName);
            advisor.beginTask(domain, taskName);
            nvtx.beginRange(domain, taskName);
        }
        return traceOn ? System.nanoTime() : 0L;
    }

    /**
     * Ends a profiled task/range previously started with {@link #begin(ProfilerDomain, String)}.
     */
    public void end(ProfilerDomain domain, long startNanos, String taskName) {
        boolean nativeOn = this.anyNativeReady;
        boolean traceOn = this.anyTimelineRecording;
        if (!nativeOn && !traceOn) {
            return;
        }
        if (traceOn && startNanos != 0L) {
            long endNs = System.nanoTime();
            recordSpanToActiveTimelines(domain, taskName, startNanos, endNs);
        }
        if (nativeOn) {
            nvtx.endRange(domain);
            advisor.endTask(domain);
            vtune.endTask(domain);
        }
    }

    /**
     * Marks frame start in Intel VTune, Intel Advisor, and NVIDIA NVTX.
     */
    public void beginFrame(ProfilerDomain domain) {
        if (this.anyNativeReady) {
            vtune.beginFrame(domain);
            advisor.beginFrame(domain);
            nvtx.mark(domain, "FrameBegin");
        }
        if (this.anyTimelineRecording) {
            recordMarkToActiveTimelines(domain, "FrameBegin");
        }
    }

    /**
     * Marks frame end in Intel VTune, Intel Advisor, and NVIDIA NVTX.
     */
    public void endFrame(ProfilerDomain domain) {
        if (this.anyTimelineRecording) {
            recordMarkToActiveTimelines(domain, "FrameEnd");
        }
        if (this.anyNativeReady) {
            nvtx.mark(domain, "FrameEnd");
            advisor.endFrame(domain);
            vtune.endFrame(domain);
        }
    }

    /**
     * Marks a parallel execution site for Intel Advisor Survey / Suitability / Dependencies analysis.
     */
    public void beginSite(String siteName) {
        if (this.anyNativeReady) {
            advisor.beginSite(siteName);
        }
    }

    public void endSite() {
        if (this.anyNativeReady) {
            advisor.endSite();
        }
    }

    /**
     * Marks an individual parallel task inside an Intel Advisor site.
     */
    public void beginModelTask(String taskName) {
        if (this.anyNativeReady) {
            advisor.beginModelTask(taskName);
        }
    }

    public void endModelTask() {
        if (this.anyNativeReady) {
            advisor.endModelTask();
        }
    }

    /**
     * Emits an instantaneous marker event across VTune, Advisor, NVTX, and active timeline captures.
     */
    public void mark(ProfilerDomain domain, String name) {
        if (this.anyNativeReady) {
            vtune.mark(domain, name);
            advisor.mark(domain, name);
            nvtx.mark(domain, name);
        }
        if (this.anyTimelineRecording) {
            recordMarkToActiveTimelines(domain, name);
        }
    }

    /**
     * Publishes a scalar telemetry counter (e.g. FPS, frameMs, tickMs, drawCalls, tlasInstances).
     */
    public void setCounter(ProfilerDomain domain, String name, double value) {
        if (this.anyNativeReady) {
            vtune.setCounter(domain, name, value);
        }
        if (this.anyTimelineRecording) {
            recordCounterToActiveTimelines(domain, name, value);
        }
    }

    /**
     * Names the current OS/JVM thread in VTune, Advisor, NVTX, and Perfetto JSON traces.
     */
    public void nameCurrentThread(String threadName) {
        if (threadName == null || threadName.isBlank()) return;
        long tid = Thread.currentThread().threadId();
        for (int i = 0; i < timelineRecorders.length; i++) {
            timelineRecorders[i].registerThreadName(tid, threadName);
        }
        if (this.anyNativeReady) {
            vtune.nameCurrentThread(threadName);
            advisor.nameCurrentThread(threadName);
            nvtx.nameCurrentThread(threadName);
        }
    }

    // =========================================================================
    // SESSION CONTROL (/jz profiler <vtune|advisor|nvtx> <start|stop>)
    // =========================================================================

    public synchronized boolean startSession(ProfilerTool tool, Consumer<String> feedback) {
        Consumer<String> safeFeedback = (feedback != null) ? feedback : msg -> LOGGER.info("{}", msg);
        if (tool == null) {
            safeFeedback.accept(JzProfilerCliFormatter.error("BİLİNMEYEN PROFILER",
                    JzProfilerCliFormatter.kv("Kullanım", "\u00a7f", "/jz profiler <vtune|advisor|nvtx> <start|stop>")));
            return false;
        }
        init();

        Path outDir = getOutputDirectory();
        try {
            Files.createDirectories(outDir);
        } catch (Throwable t) {
            safeFeedback.accept(JzProfilerCliFormatter.error("ÇIKTI DİZİNİ OLUŞTURULAMADI",
                    JzProfilerCliFormatter.kv("Dizin", "\u00a7e", String.valueOf(outDir)),
                    JzProfilerCliFormatter.kv("Hata", "\u00a7c", String.valueOf(t.getMessage()))));
            return false;
        }

        String ts = LocalDateTime.now().format(TS_FMT);
        Path prefix = outDir.resolve(tool.cliName() + "_" + ts);
        TraceTimelineRecorder recorder = timelineRecorders[tool.ordinal()];

        // Intel VTune and Intel Advisor both inject TPSS/Pin into the JVM PID and deadlock if attached concurrently.
        if (tool == ProfilerTool.VTUNE && advisor.isCollectorBusy()) {
            safeFeedback.accept(JzProfilerCliFormatter.warning("VTUNE BAŞLATILAMADI (ÇAKIŞMA)",
                    "\u00a7eIntel Advisor hâlâ kayıt/sonlandırma aşamasında.",
                    "\u00a77Pin/TPSS toplayıcıları aynı PID'e eşzamanlı bağlanamaz; önce Advisor'ın bitmesini bekleyin."));
            return false;
        }
        if (tool == ProfilerTool.ADVISOR && vtune.isCollectorBusy()) {
            safeFeedback.accept(JzProfilerCliFormatter.warning("ADVISOR BAŞLATILAMADI (ÇAKIŞMA)",
                    "\u00a7eIntel VTune hâlâ kayıt/sonlandırma aşamasında.",
                    "\u00a77Pin/TPSS toplayıcıları aynı PID'e eşzamanlı bağlanamaz; önce VTune'un bitmesini bekleyin."));
            return false;
        }

        boolean started = switch (tool) {
            case VTUNE -> vtune.startCapture(prefix, safeFeedback);
            case ADVISOR -> advisor.startCapture(prefix, safeFeedback);
            case NVTX -> nvtx.startCapture(prefix, safeFeedback);
        };

        if (started) {
            activePrefixes.put(tool, prefix);
            recorder.start();
            refreshTimelineFlag();
            mark(ProfilerDomain.JZ_CAPTURE, "StartSession:" + tool.cliName());
        }
        return started;
    }

    public synchronized boolean stopSession(ProfilerTool tool, Consumer<String> feedback) {
        Consumer<String> safeFeedback = (feedback != null) ? feedback : msg -> LOGGER.info("{}", msg);
        if (tool == null) {
            safeFeedback.accept(JzProfilerCliFormatter.error("BİLİNMEYEN PROFILER",
                    JzProfilerCliFormatter.kv("Kullanım", "\u00a7f", "/jz profiler <vtune|advisor|nvtx> stop")));
            return false;
        }
        mark(ProfilerDomain.JZ_CAPTURE, "StopSession:" + tool.cliName());

        Path prefix = activePrefixes.remove(tool);
        TraceTimelineRecorder recorder = timelineRecorders[tool.ordinal()];
        // Freeze & flush companion timeline immediately so post-stop ticks don't bleed into the recording
        boolean hadTimeline = recorder.isRecording();
        if (hadTimeline) {
            Thread flusher = new Thread(() -> flushCompanionTimeline(tool, recorder, prefix, safeFeedback),
                    "JZ-Timeline-Flush-" + tool.cliName());
            flusher.setDaemon(true);
            flusher.start();
        }

        boolean stopped = switch (tool) {
            case VTUNE -> vtune.stopCapture(safeFeedback, null);
            case ADVISOR -> advisor.stopCapture(safeFeedback, null);
            case NVTX -> nvtx.stopCapture(safeFeedback, null);
        };

        return stopped || hadTimeline;
    }

    public boolean isSessionRunning(ProfilerTool tool) {
        if (tool == null) return false;
        return switch (tool) {
            case VTUNE -> vtune.isCaptureRunning();
            case ADVISOR -> advisor.isCaptureRunning();
            case NVTX -> nvtx.isCaptureRunning();
        };
    }

    public String getStatusSummary() {
        Optional<Path> vCli = ProfilerTool.resolveVtuneCli();
        Optional<Path> aCli = ProfilerTool.resolveAdvisorCli();
        Optional<Path> nCli = ProfilerTool.resolveNsysCli();
        Optional<Path> ncuCli = ProfilerTool.resolveNcuCli();
        return JzProfilerCliFormatter.formatStatusCard(
                ProcessHandle.current().pid(),
                getOutputDirectory(),
                vtune.isNativeReady(), vCli.isPresent(), vtune.isCaptureRunning(), vtune.isCollectorBusy(),
                advisor.isNativeReady(), aCli.isPresent(), advisor.isCaptureRunning(), advisor.isCollectorBusy(),
                nvtx.isNativeReady(), nCli.isPresent(), nvtx.isCaptureRunning(),
                ncuCli.isPresent()
        );
    }

    private void flushCompanionTimeline(ProfilerTool tool, TraceTimelineRecorder recorder,
                                        Path prefix, Consumer<String> feedback) {
        try {
            if (!recorder.isRecording()) return;
            Path base = (prefix != null) ? prefix : getOutputDirectory().resolve(tool.cliName() + "_timeline");
            Path jsonPath = base.getParent().resolve(base.getFileName() + "_timeline.json");
            Path summaryPath = base.getParent().resolve(base.getFileName() + "_summary.txt");
            TraceTimelineRecorder.FlushResult res = recorder.stopAndFlush(jsonPath, summaryPath);
            refreshTimelineFlag();
            feedback.accept(JzProfilerCliFormatter.saved(tool.displayName() + " TIMELINE",
                    JzProfilerCliFormatter.kv("Olay / Süre", "\u00a7b",
                            String.format("%d span \u00a78\u2502 \u00a7f%.1f s", res.recordedEvents(), res.durationSeconds())),
                    JzProfilerCliFormatter.kv("JSON", "\u00a7e", String.valueOf(res.timelineJsonPath().getFileName())),
                    JzProfilerCliFormatter.kv("Özet", "\u00a7e", String.valueOf(res.summaryTxtPath().getFileName()))));
        } catch (Throwable t) {
            refreshTimelineFlag();
            LOGGER.warn("[JzProfiler] Failed flushing companion timeline for {}: {}", tool, t.getMessage());
        }
    }

    private void shutdownAllSessionsSync() {
        try {
            for (int i = 0; i < ALL_TOOLS.length; i++) {
                ProfilerTool tool = ALL_TOOLS[i];
                TraceTimelineRecorder rec = timelineRecorders[i];
                Path prefix = activePrefixes.remove(tool);
                if (rec != null && rec.isRecording()) {
                    Path base = (prefix != null) ? prefix : getOutputDirectory().resolve(tool.cliName() + "_shutdown");
                    try {
                        rec.stopAndFlush(
                                base.getParent().resolve(base.getFileName() + "_timeline.json"),
                                base.getParent().resolve(base.getFileName() + "_summary.txt"));
                    } catch (Throwable ignored) {
                    }
                }
            }
            refreshTimelineFlag();
            vtune.shutdownSync();
            advisor.shutdownSync();
            nvtx.shutdownSync();
        } catch (Throwable ignored) {
        }
    }

    private void refreshTimelineFlag() {
        boolean any = false;
        for (int i = 0; i < timelineRecorders.length; i++) {
            if (timelineRecorders[i].isRecording()) {
                any = true;
                break;
            }
        }
        this.anyTimelineRecording = any;
    }

    private void recordSpanToActiveTimelines(ProfilerDomain domain, String name, long startNs, long endNs) {
        for (int i = 0; i < timelineRecorders.length; i++) {
            TraceTimelineRecorder rec = timelineRecorders[i];
            if (rec.isRecording()) {
                rec.recordSpan(domain, name, startNs, endNs);
            }
        }
    }

    private void recordMarkToActiveTimelines(ProfilerDomain domain, String name) {
        for (int i = 0; i < timelineRecorders.length; i++) {
            TraceTimelineRecorder rec = timelineRecorders[i];
            if (rec.isRecording()) {
                rec.recordMark(domain, name);
            }
        }
    }

    private void recordCounterToActiveTimelines(ProfilerDomain domain, String name, double value) {
        for (int i = 0; i < timelineRecorders.length; i++) {
            TraceTimelineRecorder rec = timelineRecorders[i];
            if (rec.isRecording()) {
                rec.recordCounter(domain, name, value);
            }
        }
    }
}
