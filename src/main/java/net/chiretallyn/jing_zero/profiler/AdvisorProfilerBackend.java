package net.chiretallyn.jing_zero.profiler;

import net.chiretallyn.advisor.Advisor;
import net.chiretallyn.advisor.AdvisorLoader;
import net.chiretallyn.advisor.advisor_h;
import net.chiretallyn.advisor.types.__itt_id;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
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
 * Complete Intel Advisor backend combining:
 * <ul>
 *   <li>In-process Intel Advisor Annotations &amp; ITT API (domains, tasks, frames, markers,
 *       parallelism model sites &amp; tasks {@code __itt_model_site_beginA}/{@code __itt_model_task_beginA},
 *       thread naming, collection pause/resume) via Panama FFM.</li>
 *   <li>Live CLI attach/stop session management invoking {@code advisor.exe} / {@code advisor}
 *       ({@code --collect=survey --target-pid=<pid> --project-dir=<dir>}) to generate real
 *       {@code .advixeproj} captures openable directly in Intel Advisor GUI and CLI.</li>
 * </ul>
 */
public final class AdvisorProfilerBackend {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler-Advisor");

    private final Arena arena = Arena.ofShared();
    private final MemorySegment[] domainHandles = new MemorySegment[ProfilerDomain.VALUES.length];
    private final ConcurrentHashMap<String, MemorySegment> stringHandles = new ConcurrentHashMap<>(256);
    private final ConcurrentHashMap<String, MemorySegment> cStringCache = new ConcurrentHashMap<>(128);
    private final AtomicBoolean captureRunning = new AtomicBoolean(false);
    private final AtomicBoolean finalizing = new AtomicBoolean(false);
    private volatile MemorySegment nullIttId = MemorySegment.NULL;
    private volatile boolean initialized = false;
    private volatile boolean nativeReady = false;
    private volatile Path activeProjectDir = null;
    private volatile Path activeCliPath = null;
    private volatile Process activeCollectorProcess = null;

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
        if (!AdvisorLoader.isEnabled()) {
            LOGGER.info("[Advisor] Native ITT/Annotation bindings disabled (launch with -Djz.profile=true to enable).");
            return false;
        }
        try {
            AdvisorLoader.load();
            if (!AdvisorLoader.isLoaded()) {
                return false;
            }
            this.nullIttId = __itt_id.allocate(arena);
            initDomains();
            this.nativeReady = true;
            int collState = Advisor.__itt_get_collection_state();
            LOGGER.info("[Advisor] ITT + Model Annotations native runtime initialized (path={}, collectionState={}).",
                    AdvisorLoader.getLoadedPath(), collState);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[Advisor] Native runtime unavailable: {}", t.getMessage());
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
                    domainHandles[ord] = advisor_h.__itt_domain_createA(nameSeg);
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

    public Path getActiveProjectDir() {
        return activeProjectDir;
    }

    public void beginTask(ProfilerDomain domain, String name) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        MemorySegment handle = getOrCreateStringHandle(name);
        if (handle == null || handle.address() == 0L) return;
        try {
            Advisor.__itt_task_begin(dom, nullIttId, nullIttId, handle);
        } catch (Throwable ignored) {
        }
    }

    public void endTask(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        try {
            Advisor.__itt_task_end(dom);
        } catch (Throwable ignored) {
        }
    }

    public void beginFrame(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        try {
            Advisor.__itt_frame_begin_v3(dom, MemorySegment.NULL);
        } catch (Throwable ignored) {
        }
    }

    public void endFrame(ProfilerDomain domain) {
        if (!nativeReady) return;
        MemorySegment dom = domainHandles[domain.ordinal()];
        if (dom == null || dom.address() == 0L) return;
        try {
            Advisor.__itt_frame_end_v3(dom, MemorySegment.NULL);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Marks the entry of a parallel execution site (e.g. TBB parallel chunk/entity loop)
     * for Intel Advisor Survey / Suitability / Dependencies analysis.
     */
    public void beginSite(String siteName) {
        if (!nativeReady || siteName == null) return;
        MemorySegment cStr = getOrCreateCString(siteName);
        if (cStr.address() == 0L) return;
        try {
            Advisor.__itt_model_site_beginA(cStr);
        } catch (Throwable ignored) {
        }
    }

    public void endSite() {
        if (!nativeReady) return;
        try {
            Advisor.__itt_model_site_end_2();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Marks a parallel unit of work inside an Advisor site.
     */
    public void beginModelTask(String taskName) {
        if (!nativeReady || taskName == null) return;
        MemorySegment cStr = getOrCreateCString(taskName);
        if (cStr.address() == 0L) return;
        try {
            Advisor.__itt_model_task_beginA(cStr);
        } catch (Throwable ignored) {
        }
    }

    public void endModelTask() {
        if (!nativeReady) return;
        try {
            Advisor.__itt_model_task_end_2();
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
            Advisor.__itt_marker(dom, nullIttId, handle, Advisor.__itt_marker_scope_thread());
        } catch (Throwable ignored) {
        }
    }

    public void nameCurrentThread(String threadName) {
        if (!nativeReady || threadName == null || threadName.isBlank()) return;
        try (Arena tmp = Arena.ofConfined()) {
            Advisor.__itt_thread_set_nameA(tmp.allocateFrom(threadName));
        } catch (Throwable ignored) {
        }
    }

    public void resumeCollection() {
        if (!nativeReady) return;
        try {
            initDomains();
            Advisor.__itt_resume();
        } catch (Throwable ignored) {
        }
    }

    public void pauseCollection() {
        if (!nativeReady) return;
        try {
            Advisor.__itt_pause();
        } catch (Throwable ignored) {
        }
    }

    private MemorySegment getOrCreateStringHandle(String name) {
        return stringHandles.computeIfAbsent(name, key -> {
            try {
                MemorySegment seg = arena.allocateFrom(key);
                return Advisor.__itt_string_handle_createA(seg);
            } catch (Throwable ignored) {
                return MemorySegment.NULL;
            }
        });
    }

    private MemorySegment getOrCreateCString(String text) {
        return cStringCache.computeIfAbsent(text, key -> {
            try {
                return arena.allocateFrom(key);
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

    /**
     * Resolves the active Intel Advisor collection result subdirectory (typically {@code <projectDir>/e000/hs000})
     * required by {@code advisor --command=stop -r <resultDir>}.
     */
    public static Path resolveActiveResultDir(Path projectDir) {
        if (projectDir == null) return null;
        try {
            if (Files.isDirectory(projectDir)) {
                try (var walk = Files.walk(projectDir, 3)) {
                    Optional<Path> ipcDir = walk
                            .filter(Files::isRegularFile)
                            .filter(p -> {
                                String fn = p.getFileName().toString();
                                return fn.equals("MasterCollectionFlag.dflgadvixe")
                                        || (fn.startsWith("runtool.") && fn.endsWith(".ipc"))
                                        || fn.endsWith(".advixe");
                            })
                            .map(Path::getParent)
                            .filter(Files::isDirectory)
                            .findFirst();
                    if (ipcDir.isPresent()) {
                        return ipcDir.get().toAbsolutePath().normalize();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return projectDir.resolve("e000").resolve("hs000").toAbsolutePath().normalize();
    }

    public boolean isCollectorBusy() {
        Process p = this.activeCollectorProcess;
        return captureRunning.get() || finalizing.get() || (p != null && p.isAlive());
    }

    /**
     * Starts a real Intel Advisor Survey capture attached to this JVM PID.
     */
    public synchronized boolean startCapture(Path projectDir, Consumer<String> feedback) {
        if (finalizing.get()) {
            feedback.accept("[JingZero-Profiler] Intel Advisor is still finalizing the previous capture -> " + activeProjectDir + "; please wait.");
            return false;
        }
        if (!captureRunning.compareAndSet(false, true)) {
            feedback.accept("[JingZero-Profiler] Advisor capture is already running -> " + activeProjectDir);
            return false;
        }
        Optional<Path> cliOpt = ProfilerTool.resolveAdvisorCli();
        if (cliOpt.isEmpty()) {
            captureRunning.set(false);
            feedback.accept("[JingZero-Profiler] Intel Advisor CLI (advisor.exe) not found! "
                    + "Expected under C:\\Program Files (x86)\\Intel\\oneAPI\\advisor\\latest\\bin64\\advisor.exe "
                    + "or -Djz.profiler.advisor=<path>.");
            return false;
        }
        Path cli = cliOpt.get();
        long pid = ProcessHandle.current().pid();
        this.activeCliPath = cli;
        this.activeProjectDir = projectDir.toAbsolutePath().normalize();
        Path logFile = activeProjectDir.getParent().resolve(activeProjectDir.getFileName() + "_cli.log");

        try {
            if (activeProjectDir.getParent() != null) {
                Files.createDirectories(activeProjectDir.getParent());
            }
            resumeCollection();

            List<String> cmd = List.of(
                    cli.toString(),
                    "--collect=survey",
                    "--strategy=trace:notrace",
                    "--target-pid=" + pid,
                    "--project-dir=" + activeProjectDir
            );
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            pb.redirectOutput(logFile.toFile());
            Process proc = pb.start();
            this.activeCollectorProcess = proc;

            LOGGER.info("[Advisor] Started CLI survey capture: {} (log={})", String.join(" ", cmd), logFile);
            feedback.accept("[JingZero-Profiler] Intel Advisor Survey STARTED (PID=" + pid + ") -> "
                    + activeProjectDir + " | Run '/jz profiler advisor stop' when finished.");

            Thread watcher = new Thread(() -> {
                try {
                    int exit = proc.waitFor();
                    if (captureRunning.get() && activeCollectorProcess == proc && exit != 0) {
                        String tail = readTailSafe(logFile, 400);
                        LOGGER.warn("[Advisor] Collector exited early (code={}): {}", exit, tail);
                        captureRunning.set(false);
                        feedback.accept("[JingZero-Profiler] Intel Advisor exited unexpectedly (code="
                                + exit + "). Check log: " + logFile);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "JZ-Advisor-Watcher");
            watcher.setDaemon(true);
            watcher.start();
            return true;
        } catch (Throwable t) {
            captureRunning.set(false);
            this.activeCollectorProcess = null;
            LOGGER.error("[Advisor] Failed starting CLI capture", t);
            feedback.accept("[JingZero-Profiler] Failed to start Advisor: " + t.getMessage());
            return false;
        }
    }

    /**
     * Gracefully stops the running Intel Advisor Survey capture and finalizes the project.
     */
    public synchronized boolean stopCapture(Consumer<String> feedback, Runnable onComplete) {
        if (!captureRunning.compareAndSet(true, false)) {
            feedback.accept("[JingZero-Profiler] No active Advisor capture to stop.");
            return false;
        }
        finalizing.set(true);
        pauseCollection();
        final Path cli = this.activeCliPath;
        final Path projectDir = this.activeProjectDir;
        final Process collector = this.activeCollectorProcess;
        this.activeCollectorProcess = null;

        feedback.accept("[JingZero-Profiler] Stopping Intel Advisor Survey & finalizing project (background)...");

        Thread stopper = new Thread(() -> {
            try {
                boolean cleanExit = true;
                int collectorExit = 0;
                if (cli != null && projectDir != null && collector != null && collector.isAlive()) {
                    // Wait for advixe-runss cold-start IPC socket (runtool.<pid>.ipc) before sending stop
                    long ipcDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                    Path activeResDir = resolveActiveResultDir(projectDir);
                    while (collector.isAlive() && !hasRuntoolIpc(activeResDir) && System.nanoTime() < ipcDeadline) {
                        Thread.sleep(250);
                        activeResDir = resolveActiveResultDir(projectDir);
                    }
                    if (collector.isAlive() && hasRuntoolIpc(activeResDir)) {
                        Thread.sleep(600);
                    }

                    for (int attempt = 1; attempt <= 5 && collector.isAlive(); attempt++) {
                        activeResDir = resolveActiveResultDir(projectDir);
                        Process stopProc = new ProcessBuilder(
                                cli.toString(),
                                "--command=stop",
                                "-r", activeResDir.toString()
                        ).redirectErrorStream(true).start();
                        byte[] stopOut = stopProc.getInputStream().readAllBytes();
                        boolean stopDone = stopProc.waitFor(20, TimeUnit.SECONDS);
                        int stopCode = stopDone ? stopProc.exitValue() : -1;
                        if (stopCode == 0) {
                            break;
                        }
                        LOGGER.warn("[Advisor] --command=stop -r {} attempt {}/5 exited with code {}: {}",
                                activeResDir, attempt, stopCode, new String(stopOut, StandardCharsets.UTF_8).trim());
                        if (collector.isAlive()) {
                            Thread.sleep(2000);
                        }
                    }

                    boolean exited = collector.waitFor(180, TimeUnit.SECONDS);
                    if (!exited) {
                        cleanExit = false;
                        LOGGER.warn("[Advisor] Collector finalization exceeded 180s; terminating process tree.");
                        terminateProcessTree(collector);
                    } else {
                        collectorExit = collector.exitValue();
                    }
                }
                if (onComplete != null) {
                    onComplete.run();
                }
                Path projFile = projectDir != null
                        ? projectDir.resolve(projectDir.getFileName() + ".advixeproj")
                        : null;
                boolean hasResult = projFile != null && Files.isRegularFile(projFile);
                if (cleanExit && hasResult) {
                    LOGGER.info("[Advisor] Survey capture finalized (exit={}) -> {}", collectorExit, projectDir);
                    feedback.accept("[JingZero-Profiler] Intel Advisor capture SAVED -> " + projectDir
                            + " (open " + projectDir.getFileName() + ".advixeproj in Intel Advisor GUI or run 'advisor --report=survey --project-dir="
                            + projectDir + "')");
                } else {
                    LOGGER.warn("[Advisor] Survey capture finished with warnings (cleanExit={}, exit={}, hasResult={}) -> {}",
                            cleanExit, collectorExit, hasResult, projectDir);
                    feedback.accept("[JingZero-Profiler] Intel Advisor capture finished with warnings (cleanExit=" + cleanExit
                            + ", exit=" + collectorExit + ") -> " + projectDir);
                }
            } catch (Throwable t) {
                LOGGER.error("[Advisor] Error stopping capture", t);
                feedback.accept("[JingZero-Profiler] Advisor stop error: " + t.getMessage());
            } finally {
                finalizing.set(false);
            }
        }, "JZ-Advisor-Stopper");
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
        Path projectDir = this.activeProjectDir;
        Process collector = this.activeCollectorProcess;
        this.activeCollectorProcess = null;
        try {
            if (cli != null && projectDir != null && collector != null && collector.isAlive()) {
                Path activeResDir = resolveActiveResultDir(projectDir);
                new ProcessBuilder(cli.toString(), "--command=stop", "-r", activeResDir.toString())
                        .redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS);
                if (!collector.waitFor(20, TimeUnit.SECONDS)) {
                    terminateProcessTree(collector);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            finalizing.set(false);
        }
    }
}
