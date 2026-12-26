package net.chiretallyn.jing_zero.profiler;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Lock-free in-memory span/mark/counter recorder that exports standard Perfetto / Chrome Trace
 * Event JSON ({@code *_timeline.json}) plus a compact human- and CLI-readable hotspot table
 * ({@code *_summary.txt}).
 * <p>
 * Used alongside Intel VTune, Intel Advisor, and NVIDIA Nsight Systems captures so every
 * {@code /jz profiler <tool> start/stop} session ALWAYS yields an inspectable timeline + hotspot
 * summary even if external hardware sampling privileges or {@code nsys launch} injection were absent.
 */
public final class TraceTimelineRecorder {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Profiler");
    /**
     * Maximum stored spans per recording session (pre-allocated ring cap to bound memory).
     */
    private static final int MAX_EVENTS = 524_288;

    private static final byte KIND_COMPLETE = 1;
    private static final byte KIND_INSTANT = 2;
    private static final byte KIND_COUNTER = 3;

    private final AtomicBoolean recording = new AtomicBoolean(false);
    private final AtomicInteger writeCursor = new AtomicInteger(0);
    private final AtomicLong droppedEvents = new AtomicLong(0L);
    private final ConcurrentHashMap<Long, String> threadNames = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SpanAggregate> aggregates = new ConcurrentHashMap<>();
    private volatile long sessionStartNanos = 0L;
    private volatile long sessionPid = ProcessHandle.current().pid();
    // Parallel primitive arrays allocated lazily when a capture starts and released after flush.
    private volatile byte[] kinds;
    private volatile byte[] domainIds;
    private volatile String[] names;
    private volatile long[] threadIds;
    private volatile long[] startRelNanos;
    private volatile long[] durOrValBits;

    private static String formatMicros(double us) {
        return String.format(Locale.ROOT, "%.3f", us);
    }

    private static void writeJsonEscaped(BufferedWriter w, String s) throws IOException {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> w.write("\\\"");
                case '\\' -> w.write("\\\\");
                case '\n' -> w.write("\\n");
                case '\r' -> w.write("\\r");
                case '\t' -> w.write("\\t");
                default -> {
                    if (c < 0x20) {
                        w.write(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        w.write(c);
                    }
                }
            }
        }
    }

    public boolean isRecording() {
        return recording.get();
    }

    public void registerThreadName(long threadId, String name) {
        if (name != null && !name.isBlank()) {
            threadNames.put(threadId, name);
        }
    }

    public synchronized boolean start() {
        if (recording.get()) {
            return false;
        }
        this.kinds = new byte[MAX_EVENTS];
        this.domainIds = new byte[MAX_EVENTS];
        this.names = new String[MAX_EVENTS];
        this.threadIds = new long[MAX_EVENTS];
        this.startRelNanos = new long[MAX_EVENTS];
        this.durOrValBits = new long[MAX_EVENTS];
        this.writeCursor.set(0);
        this.droppedEvents.set(0L);
        this.aggregates.clear();
        this.sessionStartNanos = System.nanoTime();
        this.sessionPid = ProcessHandle.current().pid();
        this.recording.set(true);
        return true;
    }

    public void recordSpan(ProfilerDomain domain, String name, long startNanos, long endNanos) {
        if (!recording.get() || startNanos == 0L) return;
        long durNs = Math.max(0L, endNanos - startNanos);
        long relStartNs = Math.max(0L, startNanos - sessionStartNanos);
        Thread t = Thread.currentThread();
        long tid = t.threadId();
        threadNames.putIfAbsent(tid, t.getName());

        String aggKey = domain.domainName() + "::" + name;
        aggregates.computeIfAbsent(aggKey, k -> new SpanAggregate(domain, name)).record(durNs);

        int idx = writeCursor.getAndIncrement();
        if (idx >= 0 && idx < MAX_EVENTS) {
            byte[] kArr = this.kinds;
            byte[] dArr = this.domainIds;
            String[] nArr = this.names;
            long[] tArr = this.threadIds;
            long[] sArr = this.startRelNanos;
            long[] vArr = this.durOrValBits;
            if (kArr != null && dArr != null && nArr != null && tArr != null && sArr != null && vArr != null) {
                kArr[idx] = KIND_COMPLETE;
                dArr[idx] = (byte) domain.ordinal();
                nArr[idx] = name;
                tArr[idx] = tid;
                sArr[idx] = relStartNs;
                vArr[idx] = durNs;
            }
        } else {
            droppedEvents.incrementAndGet();
        }
    }

    public void recordMark(ProfilerDomain domain, String name) {
        if (!recording.get()) return;
        long relNs = Math.max(0L, System.nanoTime() - sessionStartNanos);
        Thread t = Thread.currentThread();
        long tid = t.threadId();
        threadNames.putIfAbsent(tid, t.getName());

        int idx = writeCursor.getAndIncrement();
        if (idx >= 0 && idx < MAX_EVENTS) {
            byte[] kArr = this.kinds;
            byte[] dArr = this.domainIds;
            String[] nArr = this.names;
            long[] tArr = this.threadIds;
            long[] sArr = this.startRelNanos;
            long[] vArr = this.durOrValBits;
            if (kArr != null && dArr != null && nArr != null && tArr != null && sArr != null && vArr != null) {
                kArr[idx] = KIND_INSTANT;
                dArr[idx] = (byte) domain.ordinal();
                nArr[idx] = name;
                tArr[idx] = tid;
                sArr[idx] = relNs;
                vArr[idx] = 0L;
            }
        } else {
            droppedEvents.incrementAndGet();
        }
    }

    public void recordCounter(ProfilerDomain domain, String name, double value) {
        if (!recording.get()) return;
        long relNs = Math.max(0L, System.nanoTime() - sessionStartNanos);
        long tid = Thread.currentThread().threadId();

        int idx = writeCursor.getAndIncrement();
        if (idx >= 0 && idx < MAX_EVENTS) {
            byte[] kArr = this.kinds;
            byte[] dArr = this.domainIds;
            String[] nArr = this.names;
            long[] tArr = this.threadIds;
            long[] sArr = this.startRelNanos;
            long[] vArr = this.durOrValBits;
            if (kArr != null && dArr != null && nArr != null && tArr != null && sArr != null && vArr != null) {
                kArr[idx] = KIND_COUNTER;
                dArr[idx] = (byte) domain.ordinal();
                nArr[idx] = name;
                tArr[idx] = tid;
                sArr[idx] = relNs;
                vArr[idx] = Double.doubleToRawLongBits(value);
            }
        } else {
            droppedEvents.incrementAndGet();
        }
    }

    /**
     * Stops recording and writes {@code timelineJsonPath} + {@code summaryTxtPath}.
     */
    public synchronized FlushResult stopAndFlush(Path timelineJsonPath, Path summaryTxtPath) throws IOException {
        if (!recording.compareAndSet(true, false)) {
            return new FlushResult(0, 0L, 0.0, timelineJsonPath, summaryTxtPath);
        }
        long elapsedNanos = Math.max(1L, System.nanoTime() - sessionStartNanos);
        int count = Math.min(MAX_EVENTS, Math.max(0, writeCursor.get()));
        long dropped = droppedEvents.get();

        byte[] kArr = this.kinds;
        byte[] dArr = this.domainIds;
        String[] nArr = this.names;
        long[] tArr = this.threadIds;
        long[] sArr = this.startRelNanos;
        long[] vArr = this.durOrValBits;
        List<SpanAggregate> snapshotAggs = new ArrayList<>(aggregates.values());
        Map<Long, String> snapshotThreads = Map.copyOf(threadNames);

        // Release backing arrays immediately once snapshotted locally
        this.kinds = null;
        this.domainIds = null;
        this.names = null;
        this.threadIds = null;
        this.startRelNanos = null;
        this.durOrValBits = null;
        this.aggregates.clear();

        if (timelineJsonPath.getParent() != null) {
            Files.createDirectories(timelineJsonPath.getParent());
        }
        if (summaryTxtPath.getParent() != null) {
            Files.createDirectories(summaryTxtPath.getParent());
        }

        // 1. Write Perfetto / Chrome Trace Event JSON
        try (BufferedWriter w = Files.newBufferedWriter(timelineJsonPath, StandardCharsets.UTF_8)) {
            w.write("{\"displayTimeUnit\":\"ms\",\"traceEvents\":[\n");
            boolean first = true;
            for (var entry : snapshotThreads.entrySet()) {
                if (!first) w.write(",\n");
                first = false;
                w.write("{\"name\":\"thread_name\",\"ph\":\"M\",\"pid\":");
                w.write(Long.toString(sessionPid));
                w.write(",\"tid\":");
                w.write(Long.toString(entry.getKey()));
                w.write(",\"args\":{\"name\":\"");
                writeJsonEscaped(w, entry.getValue());
                w.write("\"}}");
            }
            if (kArr != null && dArr != null && nArr != null && tArr != null && sArr != null && vArr != null) {
                for (int i = 0; i < count; i++) {
                    byte kind = kArr[i];
                    if (kind == 0) continue;
                    String evName = nArr[i];
                    if (evName == null) continue;
                    int domOrd = dArr[i] & 0xFF;
                    ProfilerDomain dom = domOrd < ProfilerDomain.VALUES.length
                            ? ProfilerDomain.VALUES[domOrd] : ProfilerDomain.JZ_VULKAN;
                    double tsUs = sArr[i] * 0.001;
                    if (!first) w.write(",\n");
                    first = false;
                    if (kind == KIND_COMPLETE) {
                        double durUs = vArr[i] * 0.001;
                        w.write("{\"name\":\"");
                        writeJsonEscaped(w, evName);
                        w.write("\",\"cat\":\"");
                        writeJsonEscaped(w, dom.domainName());
                        w.write("\",\"ph\":\"X\",\"pid\":");
                        w.write(Long.toString(sessionPid));
                        w.write(",\"tid\":");
                        w.write(Long.toString(tArr[i]));
                        w.write(",\"ts\":");
                        w.write(formatMicros(tsUs));
                        w.write(",\"dur\":");
                        w.write(formatMicros(durUs));
                        w.write("}");
                    } else if (kind == KIND_INSTANT) {
                        w.write("{\"name\":\"");
                        writeJsonEscaped(w, evName);
                        w.write("\",\"cat\":\"");
                        writeJsonEscaped(w, dom.domainName());
                        w.write("\",\"ph\":\"i\",\"s\":\"t\",\"pid\":");
                        w.write(Long.toString(sessionPid));
                        w.write(",\"tid\":");
                        w.write(Long.toString(tArr[i]));
                        w.write(",\"ts\":");
                        w.write(formatMicros(tsUs));
                        w.write("}");
                    } else if (kind == KIND_COUNTER) {
                        double val = Double.longBitsToDouble(vArr[i]);
                        w.write("{\"name\":\"");
                        writeJsonEscaped(w, evName);
                        w.write("\",\"cat\":\"");
                        writeJsonEscaped(w, dom.domainName());
                        w.write("\",\"ph\":\"C\",\"pid\":");
                        w.write(Long.toString(sessionPid));
                        w.write(",\"ts\":");
                        w.write(formatMicros(tsUs));
                        w.write(",\"args\":{\"value\":");
                        w.write(Double.isFinite(val) ? String.format(Locale.ROOT, "%.4f", val) : "0.0");
                        w.write("}}");
                    }
                }
            }
            w.write("\n]}\n");
        }

        // 2. Write aggregated hotspot summary table sorted by total inclusive CPU time descending
        snapshotAggs.sort(Comparator.comparingLong(SpanAggregate::totalNanos).reversed());
        double durationSec = elapsedNanos * 1e-9;
        try (BufferedWriter sw = Files.newBufferedWriter(summaryTxtPath, StandardCharsets.UTF_8)) {
            sw.write(String.format(Locale.ROOT,
                    "JingZero Profiler Timeline Summary | duration=%.2fs | recordedEvents=%d | droppedEvents=%d%n",
                    durationSec, count, dropped));
            sw.write(String.format(Locale.ROOT,
                    "%-24s %-36s %10s %12s %10s %10s%n",
                    "DOMAIN", "TASK", "CALLS", "TOTAL_MS", "AVG_MS", "MAX_MS"));
            sw.write("----------------------------------------------------------------------------------------------------------\n");
            for (SpanAggregate agg : snapshotAggs) {
                long calls = agg.calls.sum();
                if (calls <= 0L) continue;
                double totalMs = agg.totalNanos.sum() * 1e-6;
                double avgMs = totalMs / calls;
                double maxMs = agg.maxNanos.get() * 1e-6;
                sw.write(String.format(Locale.ROOT,
                        "%-24s %-36s %10d %12.3f %10.4f %10.3f%n",
                        agg.domain.domainName(), agg.taskName, calls, totalMs, avgMs, maxMs));
            }
        }

        LOGGER.info("[TraceTimelineRecorder] Flushed {} events ({} dropped, {}s) -> {}",
                count, dropped, String.format(Locale.ROOT, "%.2f", durationSec), timelineJsonPath.toAbsolutePath());
        return new FlushResult(count, dropped, durationSec, timelineJsonPath, summaryTxtPath);
    }

    private static final class SpanAggregate {
        final ProfilerDomain domain;
        final String taskName;
        final LongAdder calls = new LongAdder();
        final LongAdder totalNanos = new LongAdder();
        final AtomicLong maxNanos = new AtomicLong(0L);

        SpanAggregate(ProfilerDomain domain, String taskName) {
            this.domain = domain;
            this.taskName = taskName;
        }

        void record(long durNs) {
            calls.increment();
            totalNanos.add(durNs);
            long cur = maxNanos.get();
            while (durNs > cur && !maxNanos.compareAndSet(cur, durNs)) {
                cur = maxNanos.get();
            }
        }

        long totalNanos() {
            return totalNanos.sum();
        }
    }

    public record FlushResult(
            int recordedEvents,
            long droppedEvents,
            double durationSeconds,
            Path timelineJsonPath,
            Path summaryTxtPath
    ) {
    }
}
