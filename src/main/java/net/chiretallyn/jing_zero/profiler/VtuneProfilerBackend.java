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

    private static boolean isElevatedWindowsAdmin() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (!os.contains("win")) {
            return true;
        }
        try {
            Process p = new ProcessBuilder("fltmc").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasFatalCliError(Path logFile, long fromByteOffset) {
        try {
            if (logFile == null || !Files.isRegularFile(logFile)) return false;
            long len = Files.size(logFile);
            if (len <= fromByteOffset) return false;
            byte[] all = Files.readAllBytes(logFile);
            int start = (int) Math.max(0L, Math.min(fromByteOffset, all.length));
            String delta = new String(all, start, all.length - start, StandardCharsets.UTF_8);
            return delta.contains("vtune: Error:")
                    || delta.contains("Insufficient privileges")
                    || delta.contains("Administrator privileges");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isSepDriverRunning() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (!os.contains("win")) {
            return true;
        }
        String[] services = {"sepdrv5", "sepdrv"};
        for (String svc : services) {
            try {
                Process p = new ProcessBuilder("sc", "query", svc).redirectErrorStream(true).start();
                byte[] outBytes = p.getInputStream().readAllBytes();
                if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    String out = new String(outBytes, StandardCharsets.UTF_8).toUpperCase(java.util.Locale.ROOT);
                    if (out.contains("RUNNING")) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static void appendLogLine(Path logFile, String line) {
        try {
            Files.writeString(
                    logFile,
                    line + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Throwable ignored) {
        }
    }

    private static void deleteDirQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /**
     * Starts a maximum-detail Intel VTune CLI capture attached to this JVM PID with a 3-tier
     * hardware PMU &mu;Ops escalation ladder:
     * <ol>
     *   <li>{@code uarch-exploration} (0.5 ms hardware PMU &mu;Ops pipeline slots, Frontend/Backend/Memory/Core/Retiring + DRAM bandwidth)</li>
     *   <li>{@code hotspots (hw)} (0.5 ms hardware PMU sampling + full call stacks)</li>
     *   <li>{@code hotspots (sw)} (fallback if Windows non-Admin blocks Intel SEP driver)</li>
     * </ol>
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
        final Path cli = cliOpt.get();
        final long pid = ProcessHandle.current().pid();
        this.activeCliPath = cli;
        this.activeResultDir = resultDir.toAbsolutePath().normalize();
        final Path targetDir = this.activeResultDir;
        final Path logFile = targetDir.getParent().resolve(targetDir.getFileName() + "_cli.log");

        try {
            if (targetDir.getParent() != null) {
                Files.createDirectories(targetDir.getParent());
            }
            resumeCollection();

            Thread starter = new Thread(() -> {
                boolean sepRunning = isSepDriverRunning();
                boolean elevatedAdmin = isElevatedWindowsAdmin();
                java.util.ArrayList<List<String>> tiers = new java.util.ArrayList<>(4);
                java.util.ArrayList<String> tierLabels = new java.util.ArrayList<>(4);
                java.util.ArrayList<Boolean> tierIsSw = new java.util.ArrayList<>(4);

                if (elevatedAdmin && sepRunning) {
                    // Tier 1: Full Hardware PMU µOps Microarchitecture Exploration + SEP DRAM Bandwidth (0.5ms)
                    tiers.add(List.of(
                            cli.toString(),
                            "-collect", "uarch-exploration",
                            "-knob", "sampling-interval=0.5",
                            "-knob", "collect-frontend-bound=true",
                            "-knob", "collect-bad-speculation=true",
                            "-knob", "collect-memory-bound=true",
                            "-knob", "collect-core-bound=true",
                            "-knob", "collect-retiring=true",
                            "-knob", "collect-memory-bandwidth=true",
                            "-knob", "pmu-collection-mode=detailed",
                            "-no-follow-child",
                            "-no-summary",
                            "-target-pid", Long.toString(pid),
                            "-r", targetDir.toString()
                    ));
                    tierLabels.add("uarch-exploration (\u00b5Ops PMU + DRAM BW 0.5ms)");
                    tierIsSw.add(false);
                }

                if (elevatedAdmin) {
                    // Tier 2: Hardware PMU µOps Microarchitecture Exploration without SEP memory-bandwidth knob (VBS-safe)
                    tiers.add(List.of(
                            cli.toString(),
                            "-collect", "uarch-exploration",
                            "-knob", "sampling-interval=0.5",
                            "-knob", "collect-frontend-bound=true",
                            "-knob", "collect-bad-speculation=true",
                            "-knob", "collect-memory-bound=true",
                            "-knob", "collect-core-bound=true",
                            "-knob", "collect-retiring=true",
                            "-knob", "collect-memory-bandwidth=false",
                            "-knob", "pmu-collection-mode=detailed",
                            "-no-follow-child",
                            "-no-summary",
                            "-target-pid", Long.toString(pid),
                            "-r", targetDir.toString()
                    ));
                    tierLabels.add("uarch-exploration (\u00b5Ops PMU 0.5ms)");
                    tierIsSw.add(false);

                    // Tier 3: Hardware PMU Hotspots + Full Call Stacks (0.5ms)
                    tiers.add(List.of(
                            cli.toString(),
                            "-collect", "hotspots",
                            "-knob", "sampling-mode=hw",
                            "-knob", "sampling-interval=0.5",
                            "-knob", "enable-stack-collection=true",
                            "-no-follow-child",
                            "-no-summary",
                            "-target-pid", Long.toString(pid),
                            "-r", targetDir.toString()
                    ));
                    tierLabels.add("hotspots (HW PMU 0.5ms + stacks)");
                    tierIsSw.add(false);
                }

                // Tier 4: Software Hotspots fallback (works reliably without Windows Admin / SEP driver;
                // note: VTune 2025.8 forbids -knob sampling-interval with sampling-mode=sw!)
                tiers.add(List.of(
                        cli.toString(),
                        "-collect", "hotspots",
                        "-knob", "sampling-mode=sw",
                        "-no-follow-child",
                        "-no-summary",
                        "-target-pid", Long.toString(pid),
                        "-r", targetDir.toString()
                ));
                tierLabels.add("hotspots (SW fallback)");
                tierIsSw.add(true);

                try {
                    Files.deleteIfExists(logFile);
                } catch (Throwable ignored) {
                }
                appendLogLine(logFile, "[JingZero-VTune] PID=" + pid
                        + " elevatedAdmin=" + elevatedAdmin
                        + " sepDriverRunning=" + sepRunning);
                if (!elevatedAdmin) {
                    appendLogLine(logFile, "[JingZero-VTune] Skipping HW PMU uarch-exploration tiers (requires Administrator elevation on Windows); using reliable SW Hotspots tier.");
                }

                Process launched = null;
                int chosenTier = -1;
                for (int t = 0; t < tiers.size() && captureRunning.get(); t++) {
                    deleteDirQuietly(targetDir);
                    appendLogLine(logFile, "=== Tier " + (t + 1) + "/" + tiers.size() + ": " + tierLabels.get(t) + " ===");
                    appendLogLine(logFile, "CMD: " + String.join(" ", tiers.get(t)));
                    long tierLogStart = 0L;
                    try {
                        tierLogStart = Files.isRegularFile(logFile) ? Files.size(logFile) : 0L;
                    } catch (Throwable ignored) {
                    }
                    try {
                        ProcessBuilder pb = new ProcessBuilder(tiers.get(t));
                        pb.redirectErrorStream(true);
                        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
                        Process proc = pb.start();
                        this.activeCollectorProcess = proc;

                        // Strictly wait up to 25s for real runtool.<pid>.ipc attach readiness OR early failure!
                        // Never accept an unattached process at deadline (fixes 22s PMU init -> "VTUNE BEKLENMEDEN KAPANDI").
                        long readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
                        boolean ipcReady = false;
                        boolean exitedEarly = false;
                        boolean fatalLogErr = false;
                        while (captureRunning.get() && System.nanoTime() < readyDeadline) {
                            if (!proc.isAlive()) {
                                exitedEarly = true;
                                break;
                            }
                            if (hasRuntoolIpc(targetDir)) {
                                // Brief 750ms settle to catch post-IPC permission failures before confirming start
                                exitedEarly = proc.waitFor(750, TimeUnit.MILLISECONDS);
                                ipcReady = !exitedEarly && proc.isAlive();
                                break;
                            }
                            if (hasFatalCliError(logFile, tierLogStart)) {
                                fatalLogErr = true;
                                proc.waitFor(2, TimeUnit.SECONDS);
                                break;
                            }
                            Thread.sleep(250);
                        }
                        if (ipcReady && !exitedEarly && proc.isAlive()) {
                            launched = proc;
                            chosenTier = t;
                            appendLogLine(logFile, "STATUS: ATTACHED (ipcReady=true)");
                            break;
                        }
                        if (!proc.isAlive()) {
                            int code = proc.exitValue();
                            String tail = readTailSafe(logFile, 280);
                            appendLogLine(logFile, "STATUS: FAILED exitCode=" + code);
                            LOGGER.warn("[VTune] Tier {} ({}) exited before attach (code={}): {}",
                                    t + 1, tierLabels.get(t), code, tail);
                        } else {
                            terminateProcessTree(proc);
                            appendLogLine(logFile, fatalLogErr
                                    ? "STATUS: FAILED (fatal CLI error detected in log)"
                                    : (captureRunning.get()
                                    ? "STATUS: FAILED (attach IPC timeout 25s without runtool.ipc)"
                                    : "STATUS: ABORTED (capture cancelled)"));
                            LOGGER.warn("[VTune] Tier {} ({}) did not attach (fatalErr={}, ipcReady={}); escalating.",
                                    t + 1, tierLabels.get(t), fatalLogErr, ipcReady);
                        }
                    } catch (Throwable ex) {
                        appendLogLine(logFile, "STATUS: EXCEPTION " + ex.getMessage());
                        LOGGER.warn("[VTune] Tier {} launch error: {}", t + 1, ex.getMessage());
                    }
                }

                if (launched == null || chosenTier < 0) {
                    if (captureRunning.compareAndSet(true, false)) {
                        this.activeCollectorProcess = null;
                        feedback.accept(JzProfilerCliFormatter.error("VTUNE BAŞLATILAMADI",
                                JzProfilerCliFormatter.kv("Log", "\u00a7e", JzProfilerCliFormatter.shortenPath(logFile))));
                    }
                    return;
                }

                LOGGER.info("[VTune] Started CLI capture [{}]: {} (log={})",
                        tierLabels.get(chosenTier), String.join(" ", tiers.get(chosenTier)), logFile);
                if (Boolean.TRUE.equals(tierIsSw.get(chosenTier))) {
                    feedback.accept(JzProfilerCliFormatter.started("VTune Hotspots (SW)",
                            JzProfilerCliFormatter.kv("PID", "\u00a7f", Long.toString(pid))
                                    + " \u00a78\u2502 " + JzProfilerCliFormatter.kv("Mod", "\u00a7e", tierLabels.get(chosenTier)),
                            "\u00a7eDonanım \u00b5Ops PMU için Intel SEP sürücüsü/Yönetici izni gerekir; SW moda geçildi.",
                            JzProfilerCliFormatter.kv("Hedef", "\u00a7e", JzProfilerCliFormatter.shortenPath(targetDir)),
                            JzProfilerCliFormatter.kv("Durdur", "\u00a7a", "/jz profiler vtune stop")));
                } else {
                    feedback.accept(JzProfilerCliFormatter.started("VTune Donanım \u00b5Ops",
                            JzProfilerCliFormatter.kv("PID", "\u00a7f", Long.toString(pid))
                                    + " \u00a78\u2502 " + JzProfilerCliFormatter.kv("Mod", "\u00a7a", tierLabels.get(chosenTier)),
                            JzProfilerCliFormatter.kv("Hedef", "\u00a7e", JzProfilerCliFormatter.shortenPath(targetDir)),
                            JzProfilerCliFormatter.kv("Durdur", "\u00a7a", "/jz profiler vtune stop")));
                }

                final Process watched = launched;
                try {
                    int exit = watched.waitFor();
                    if (captureRunning.get() && activeCollectorProcess == watched && exit != 0) {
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
            }, "JZ-VTune-Starter");
            starter.setDaemon(true);
            starter.start();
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
