package net.chiretallyn.jing_zero.profiler;

import net.chiretallyn.vtune.VTune;
import net.chiretallyn.vtune.VtuneLoader;
import net.chiretallyn.vtune.types.__itt_id;
import net.chiretallyn.vtune.vtune_h;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Complete Intel VTune Profiler backend combining:
 * <ul>
 *   <li>In-process Intel ITT API (domains, string handles, tasks, frames, markers, counters,
 *       thread naming, collection pause/resume, JIT profiling status) via Panama FFM.</li>
 *   <li>Live CLI attach/stop session management invoking {@code vtune.exe} / {@code vtune}
 *       ({@code -collect hotspots -knob sampling-mode=sw -target-pid=<pid> -r <dir>}) to generate
 *       real {@code .vtune} captures openable directly in Intel VTune Profiler GUI and CLI.</li>
 * </ul>
 */
public final class VtuneProfilerBackend {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler-VTune");

    private final Arena arena = Arena.ofShared();
    private final MemorySegment[] domainHandles = new MemorySegment[ProfilerDomain.VALUES.length];
    private final ConcurrentHashMap<String, MemorySegment> stringHandles = new ConcurrentHashMap<>(256);
    @SuppressWarnings("unchecked")
    private final ConcurrentHashMap<String, CounterSlot>[] counterSlotsByDomain =
            new ConcurrentHashMap[ProfilerDomain.VALUES.length];
    private final AtomicBoolean captureRunning = new AtomicBoolean(false);
    private final AtomicBoolean finalizing = new AtomicBoolean(false);
    private volatile MemorySegment nullIttId = MemorySegment.NULL;
    private volatile boolean initialized = false;
    private volatile boolean nativeReady = false;
    private volatile Path activeResultDir = null;
    private volatile Path activeCliPath = null;
    private volatile Process activeCollectorProcess = null;

    public VtuneProfilerBackend() {
        for (int i = 0; i < counterSlotsByDomain.length; i++) {
            counterSlotsByDomain[i] = new ConcurrentHashMap<>(16);
        }
    }

    private static String readTailSafe(Path file, int maxChars) {
        try {
            if (!Files.isRegularFile(file)) return "";
            String text = Files.readString(file, StandardCharsets.UTF_8).trim();
            return text.length() <= maxChars ? text : text.substring(text.length() - maxChars);
        } catch (IOException ignored) {
            return "";
        }
    }

    public synchronized boolean init() {
        if (initialized) {
            return nativeReady;
        }
        initialized = true;
        if (!VtuneLoader.isEnabled()) {
            LOGGER.info("[VTune] Native ITT bindings disabled (launch with -Djz.profile=true to enable).");
            return false;
        }
        try {
            VtuneLoader.load();
            if (!VtuneLoader.isLoaded()) {
                return false;
            }
            this.nullIttId = __itt_id.allocate(arena);
            initDomains();
            this.nativeReady = true;
            int collState = VTune.__itt_get_collection_state();
            int jitState = VTune.iJIT_IsProfilingActive();
            LOGGER.info("[VTune] ITT + JIT native runtime initialized (path={}, collectionState={}, jitActive={}).",
                    VtuneLoader.getLoadedPath(), collState, jitState);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VTune] Native ITT runtime unavailable: {}", t.getMessage());
            this.nativeReady = false;
            return false;
        }
    }

    private void initDomains() {
        for (ProfilerDomain dom : ProfilerDomain.VALUES) {
            int ord = dom.ordinal();
            if (domainHandles[ord] == null || domainHandles[ord].address() == 0L) {
                try {
                    MemorySegment nameSeg = arena.allocateFrom(dom.domainName());
                    domainHandles[ord] = vtune_h.__itt_domain_createA(nameSeg);
                } catch (Throwable ignored) {
                    domainHandles[ord] = MemorySegment.NULL;
                }
            }
        }
    }

    public boolean isNativeReady() {
        return nativeReady;
    }

    public boolean isCaptureRunning() {
        return captureRunning.get();
    }

    public Path getActiveResultDir() {
        return activeResultDir;
    }

    public boolean isCollectorAttached() {
        if (!nativeReady) return false;
        try {
            int state = VTune.__itt_get_collection_state();
            return state == VTune.__itt_collection_init_successful()
                    || state == VTune.__itt_collection_collector_exists()
                    || VTune.iJIT_IsProfilingActive() != VTune.iJIT_NOTHING_RUNNING();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void beginTask(ProfilerDomain domain, String name) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        MemorySegment handle = getOrCreateStringHandle(name);
        if (handle == null || handle.address() == 0L) return;
        try {
            VTune.__itt_task_begin(dom, nullIttId, nullIttId, handle);
        } catch (Throwable ignored) {
        }
    }

    public void endTask(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        try {
            VTune.__itt_task_end(dom);
        } catch (Throwable ignored) {
        }
    }

    public void beginFrame(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        try {
            VTune.__itt_frame_begin_v3(dom, MemorySegment.NULL);
        } catch (Throwable ignored) {
        }
    }

    public void endFrame(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        try {
            VTune.__itt_frame_end_v3(dom, MemorySegment.NULL);
        } catch (Throwable ignored) {
        }
    }

    public void mark(ProfilerDomain domain, String name) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        MemorySegment handle = getOrCreateStringHandle(name);
        if (handle == null || handle.address() == 0L) return;
        try {
            VTune.__itt_marker(dom, nullIttId, handle, VTune.__itt_marker_scope_thread());
        } catch (Throwable ignored) {
        }
    }

    public void setCounter(ProfilerDomain domain, String name, double value) {
        if (!nativeReady || domain == null || name == null) return;
        CounterSlot slot = counterSlotsByDomain[domain.ordinal()].computeIfAbsent(name, k -> {
            try {
                MemorySegment cName = arena.allocateFrom(k);
                MemorySegment cDom = arena.allocateFrom(domain.domainName());
                MemorySegment handle = VTune.__itt_counter_create_typedA(cName, cDom, VTune.__itt_metadata_double());
                MemorySegment valSeg = arena.allocate(ValueLayout.JAVA_DOUBLE);
                return new CounterSlot(handle, valSeg);
            } catch (Throwable ignored) {
                return new CounterSlot(MemorySegment.NULL, MemorySegment.NULL);
            }
        });
        if (slot.handle.address() == 0L || slot.valueSeg.address() == 0L) return;
        synchronized (slot) {
            try {
                slot.valueSeg.set(ValueLayout.JAVA_DOUBLE, 0L, value);
                VTune.__itt_counter_set_value(slot.handle, slot.valueSeg);
            } catch (Throwable ignored) {
            }
        }
    }

    public void nameCurrentThread(String threadName) {
        if (!nativeReady || threadName == null || threadName.isBlank()) return;
        try (Arena tmp = Arena.ofConfined()) {
            VTune.__itt_thread_set_nameA(tmp.allocateFrom(threadName));
        } catch (Throwable ignored) {
        }
    }

    public void resumeCollection() {
        if (!nativeReady) return;
        try {
            initDomains();
            VTune.__itt_resume();
        } catch (Throwable ignored) {
        }
    }

    public void pauseCollection() {
        if (!nativeReady) return;
        try {
            VTune.__itt_pause();
        } catch (Throwable ignored) {
        }
    }

    private MemorySegment getOrCreateStringHandle(String name) {
        return stringHandles.computeIfAbsent(name, key -> {
            try {
                MemorySegment seg = arena.allocateFrom(key);
                return VTune.__itt_string_handle_createA(seg);
            } catch (Throwable ignored) {
                return MemorySegment.NULL;
            }
        });
    }

    private static boolean hasRuntoolIpc(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return false;
        try (var stream = Files.list(dir)) {
            return stream.anyMatch(p -> {
                String fn = p.getFileName().toString();
                return fn.startsWith("runtool.") && fn.endsWith(".ipc");
            });
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void terminateProcessTree(Process proc) {
        if (proc == null) return;
        try {
            proc.descendants().forEach(ProcessHandle::destroy);
            proc.destroy();
            if (!proc.waitFor(10, TimeUnit.SECONDS)) {
                proc.descendants().forEach(ProcessHandle::destroyForcibly);
                proc.destroyForcibly();
                proc.waitFor(5, TimeUnit.SECONDS);
            }
        } catch (Throwable ignored) {
        }
    }

    public boolean isCollectorBusy() {
        Process p = this.activeCollectorProcess;
        return captureRunning.get() || finalizing.get() || (p != null && p.isAlive());
    }

    /**
     * Starts a real Intel VTune CLI hotspots capture attached to this JVM PID.
     */
    public synchronized boolean startCapture(Path resultDir, Consumer<String> feedback) {
        if (finalizing.get()) {
            feedback.accept(JzProfilerCliFormatter.warning("VTUNE MEŞGUL",
                    "\u00a7eÖnceki kayıt hâlâ sonlandırılıyor.",
                    JzProfilerCliFormatter.kv("Hedef", "\u00a7f", JzProfilerCliFormatter.shortenPath(activeResultDir))));
            return false;
        }
        if (!captureRunning.compareAndSet(false, true)) {
            feedback.accept(JzProfilerCliFormatter.warning("VTUNE ZATEN KAYITTA",
                    JzProfilerCliFormatter.kv("Hedef", "\u00a7f", JzProfilerCliFormatter.shortenPath(activeResultDir))));
            return false;
        }
        Optional<Path> cliOpt = ProfilerTool.resolveVtuneCli();
        if (cliOpt.isEmpty()) {
            captureRunning.set(false);
            feedback.accept(JzProfilerCliFormatter.error("VTUNE CLI BULUNAMADI",
                    "\u00a77Beklenen: \u00a7f...\\oneAPI\\vtune\\latest\\bin64\\vtune.exe",
                    "\u00a77veya JVM bayrağı: \u00a7b-Djz.profiler.vtune=<yol>"));
            return false;
        }
        Path cli = cliOpt.get();
        long pid = ProcessHandle.current().pid();
        this.activeCliPath = cli;
        this.activeResultDir = resultDir.toAbsolutePath().normalize();
        Path logFile = activeResultDir.getParent().resolve(activeResultDir.getFileName() + "_cli.log");

        try {
            if (activeResultDir.getParent() != null) {
                Files.createDirectories(activeResultDir.getParent());
            }
            resumeCollection();

            List<String> cmd = List.of(
                    cli.toString(),
                    "-collect", "hotspots",
                    "-knob", "sampling-mode=sw",
                    "-no-follow-child",
                    "-no-summary",
                    "-target-pid", Long.toString(pid),
                    "-r", activeResultDir.toString()
            );
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.redirectOutput(logFile.toFile());
            Process proc = pb.start();
            this.activeCollectorProcess = proc;

            LOGGER.info("[VTune] Started CLI capture: {} (log={})", String.join(" ", cmd), logFile);
            feedback.accept(JzProfilerCliFormatter.started("VTune Hotspots",
                    JzProfilerCliFormatter.kv("PID", "\u00a7f", Long.toString(pid))
                            + " \u00a78\u2502 " + JzProfilerCliFormatter.kv("Mod", "\u00a7b", "hotspots (sw)"),
                    JzProfilerCliFormatter.kv("Hedef", "\u00a7e", JzProfilerCliFormatter.shortenPath(activeResultDir)),
                    JzProfilerCliFormatter.kv("Durdur", "\u00a7a", "/jz profiler vtune stop")));

            // Monitor early unexpected crash of vtune.exe asynchronously without blocking game thread
            Thread watcher = new Thread(() -> {
                try {
                    int exit = proc.waitFor();
                    if (captureRunning.get() && activeCollectorProcess == proc && exit != 0) {
                        String tail = readTailSafe(logFile, 400);
                        LOGGER.warn("[VTune] Collector exited early (code={}): {}", exit, tail);
                        captureRunning.set(false);
                        feedback.accept(JzProfilerCliFormatter.error("VTUNE BEKLENMEDEN KAPANDI",
                                JzProfilerCliFormatter.kv("Çıkış Kodu", "\u00a7c", Integer.toString(exit)),
                                JzProfilerCliFormatter.kv("Log", "\u00a7e", JzProfilerCliFormatter.shortenPath(logFile))));
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "JZ-VTune-Watcher");
            watcher.setDaemon(true);
            watcher.start();
            return true;
        } catch (Throwable t) {
            captureRunning.set(false);
            this.activeCollectorProcess = null;
            LOGGER.error("[VTune] Failed starting CLI capture", t);
            feedback.accept(JzProfilerCliFormatter.error("VTUNE BAŞLATMA HATASI",
                    JzProfilerCliFormatter.kv("Hata", "\u00a7c", String.valueOf(t.getMessage()))));
            return false;
        }
    }

    /**
     * Gracefully stops the running Intel VTune CLI capture and finalizes the {@code .vtune} report.
     */
    public synchronized boolean stopCapture(Consumer<String> feedback, Runnable onComplete) {
        if (!captureRunning.compareAndSet(true, false)) {
            feedback.accept(JzProfilerCliFormatter.warning("AKTİF VTUNE KAYDI YOK",
                    "\u00a77Başlatmak için: \u00a7f/jz profiler vtune start"));
            return false;
        }
        finalizing.set(true);
        pauseCollection();
        final Path cli = this.activeCliPath;
        final Path resultDir = this.activeResultDir;
        final Process collector = this.activeCollectorProcess;
        this.activeCollectorProcess = null;

        feedback.accept(JzProfilerCliFormatter.stopping("VTune",
                "\u00a77.vtune arşivi arka planda sonlandırılıyor..."));

        Thread stopper = new Thread(() -> {
            try {
                boolean cleanExit = true;
                int collectorExit = 0;
                if (cli != null && resultDir != null && collector != null && collector.isAlive()) {
                    // Wait for amplxe-runss cold-start IPC socket (runtool.<pid>.ipc) before sending stop
                    long ipcDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                    while (collector.isAlive() && !hasRuntoolIpc(resultDir) && System.nanoTime() < ipcDeadline) {
                        Thread.sleep(250);
                    }
                    if (collector.isAlive() && hasRuntoolIpc(resultDir)) {
                        // Brief settle so Pin/MRTE attach finishes before detach RPC arrives
                        Thread.sleep(600);
                    }

                    // Send stop command with retry if collector is still initializing RPC handler
                    for (int attempt = 1; attempt <= 5 && collector.isAlive(); attempt++) {
                        Process stopProc = new ProcessBuilder(
                                cli.toString(),
                                "-command", "stop",
                                "-r", resultDir.toString()
                        ).redirectErrorStream(true).start();
                        byte[] stopOut = stopProc.getInputStream().readAllBytes();
                        boolean stopDone = stopProc.waitFor(20, TimeUnit.SECONDS);
                        int stopCode = stopDone ? stopProc.exitValue() : -1;
                        if (stopCode == 0) {
                            break;
                        }
                        LOGGER.warn("[VTune] -command stop attempt {}/5 exited with code {}: {}",
                                attempt, stopCode, new String(stopOut, StandardCharsets.UTF_8).trim());
                        if (collector.isAlive()) {
                            Thread.sleep(2000);
                        }
                    }

                    boolean exited = collector.waitFor(180, TimeUnit.SECONDS);
                    if (!exited) {
                        cleanExit = false;
                        LOGGER.warn("[VTune] Collector finalization exceeded 180s; terminating process tree.");
                        terminateProcessTree(collector);
                    } else {
                        collectorExit = collector.exitValue();
                    }
                }
                if (onComplete != null) {
                    onComplete.run();
                }
                Path vtunePath = resultDir != null
                        ? resultDir.resolve(resultDir.getFileName() + ".vtune")
                        : null;
                boolean hasResult = vtunePath != null && Files.isRegularFile(vtunePath);
                if (cleanExit && hasResult) {
                    LOGGER.info("[VTune] Capture finalized (exit={}) -> {}", collectorExit, vtunePath);
                    feedback.accept(JzProfilerCliFormatter.saved("VTune",
                            JzProfilerCliFormatter.kv("Dosya", "\u00a7e", String.valueOf(vtunePath.getFileName())),
                            JzProfilerCliFormatter.kv("Dizin", "\u00a77", JzProfilerCliFormatter.shortenPath(resultDir)),
                            JzProfilerCliFormatter.kv("CLI", "\u00a7b", "vtune -report hotspots -r " + resultDir.getFileName())));
                } else {
                    LOGGER.warn("[VTune] Capture finished with warnings (cleanExit={}, exit={}, hasResult={}) -> {}",
                            cleanExit, collectorExit, hasResult, resultDir);
                    feedback.accept(JzProfilerCliFormatter.warning("VTUNE UYARILARLA TAMAMLANDI",
                            JzProfilerCliFormatter.kv("Durum", "\u00a7e", "cleanExit=" + cleanExit + ", exit=" + collectorExit),
                            JzProfilerCliFormatter.kv("Dizin", "\u00a77", JzProfilerCliFormatter.shortenPath(resultDir))));
                }
            } catch (Throwable t) {
                LOGGER.error("[VTune] Error stopping capture", t);
                feedback.accept(JzProfilerCliFormatter.error("VTUNE DURDURMA HATASI",
                        JzProfilerCliFormatter.kv("Hata", "\u00a7c", String.valueOf(t.getMessage()))));
            } finally {
                finalizing.set(false);
            }
        }, "JZ-VTune-Stopper");
        stopper.setDaemon(true);
        stopper.start();
        return true;
    }

    public void shutdownSync() {
        if (!captureRunning.compareAndSet(true, false)) {
            return;
        }
        pauseCollection();
        Path cli = this.activeCliPath;
        Path resultDir = this.activeResultDir;
        Process collector = this.activeCollectorProcess;
        this.activeCollectorProcess = null;
        try {
            if (cli != null && resultDir != null && collector != null && collector.isAlive()) {
                new ProcessBuilder(cli.toString(), "-command", "stop", "-r", resultDir.toString())
                        .redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS);
                if (!collector.waitFor(15, TimeUnit.SECONDS)) {
                    terminateProcessTree(collector);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            finalizing.set(false);
        }
    }

    private record CounterSlot(MemorySegment handle, MemorySegment valueSeg) {
    }
}
