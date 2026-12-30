package net.chiretallyn.jing_zero.internal.memory;

import net.chiretallyn.jing_zero.core.jvm.JvmTopologyArgAdvisor;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.memory.TbbAllocator;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbMemoryPool;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.memory.dod.PrimitiveSlabPool;
import net.chiretallyn.jing_zero.memory.dod.SoAStore;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Automated verification suite for the On-Heap (Generational Shenandoah DOD/SoA) &amp;
 * Off-Heap (TBB Slab / 3-Slot FrameRing / -Djz.mem.*) Heap Balance architecture.
 */
public final class HeapBalanceVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean cond, String detail) {
        if (cond) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.err.println("[FAIL] " + name + " :: " + detail);
        }
    }

    static void main(String[] args) throws Exception {
        System.out.println("=== JingZero HeapBalanceVerificationTest ===");
        JZMemoryEngine.init();

        testZeroOfAutoUsageInSource();
        testTbbSlabArena10kFramesZeroLeak();
        testFrameRing3Slot10kFramesAndThreadScratch();
        testSoAStoreCrudAndNoTombstoneDegradation();
        testPrimitiveSlabPoolBorrowReturnHits();
        testJvmTopologyDualHeapFlagsAndBackpressure();

        System.out.println("=== Summary: " + passed + " Passed | " + failed + " Failed ===");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testZeroOfAutoUsageInSource() throws Exception {
        Path root = Path.of("src", "main", "java", "net", "chiretallyn", "jing_zero");
        check("Source root exists", Files.isDirectory(root), "Missing " + root.toAbsolutePath());
        Pattern callPattern = Pattern.compile("\\b(?:Arena|TbbArena)\\.ofAuto\\s*\\(");
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
                if (p.getFileName().toString().equals("TbbArena.java")) {
                    continue; // Deprecated definition itself
                }
                List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
                boolean inBlockComment = false;
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    String trimmed = line.trim();
                    if (inBlockComment) {
                        int end = trimmed.indexOf("*/");
                        if (end >= 0) {
                            inBlockComment = false;
                            trimmed = trimmed.substring(end + 2);
                        } else {
                            continue;
                        }
                    }
                    if (trimmed.startsWith("//") || trimmed.startsWith("*")) {
                        continue;
                    }
                    int blkStart = trimmed.indexOf("/*");
                    if (blkStart >= 0) {
                        int blkEnd = trimmed.indexOf("*/", blkStart + 2);
                        if (blkEnd < 0) {
                            inBlockComment = true;
                            trimmed = trimmed.substring(0, blkStart);
                        } else {
                            trimmed = trimmed.substring(0, blkStart) + trimmed.substring(blkEnd + 2);
                        }
                    }
                    int lineComment = trimmed.indexOf("//");
                    if (lineComment >= 0) {
                        trimmed = trimmed.substring(0, lineComment);
                    }
                    if (callPattern.matcher(trimmed).find()) {
                        offenders.add(p + ":" + (i + 1) + " -> " + trimmed);
                    }
                }
            }
        }
        check("Zero Arena.ofAuto()/TbbArena.ofAuto() calls in engine sources",
                offenders.isEmpty(), "Found offenders: " + offenders);
    }

    private static void testTbbSlabArena10kFramesZeroLeak() {
        long baselineSlabBytes = TbbArena.TbbSlabArena.getActiveSlabBytes();
        boolean alignmentOk = true;
        boolean zeroedOk = true;
        boolean oversizedOk = true;
        boolean useAfterCloseThrown = false;

        for (int f = 0; f < 10_000; f++) {
            try (TbbArena.TbbSlabArena slab = TbbArena.ofSlabConfined(16L * 1024L)) {
                MemorySegment a = slab.allocate(64, 16);
                MemorySegment b = slab.allocate(128, 64);
                MemorySegment c = slab.allocateUninitialized(512, 32);
                if ((a.address() & 15L) != 0L || (b.address() & 63L) != 0L || (c.address() & 31L) != 0L) {
                    alignmentOk = false;
                }
                if (a.get(ValueLayout.JAVA_LONG, 0L) != 0L || b.get(ValueLayout.JAVA_LONG, 120L) != 0L) {
                    zeroedOk = false;
                }
                a.set(ValueLayout.JAVA_INT, 0L, f);
                if ((f % 1000) == 0) {
                    // Exercise oversized single allocation > slab size
                    MemorySegment big = slab.allocate(32L * 1024L, 64L);
                    big.set(ValueLayout.JAVA_LONG, 32L * 1024L - 8L, 0xCAFEBABEL);
                    if (big.get(ValueLayout.JAVA_LONG, 32L * 1024L - 8L) != 0xCAFEBABEL) {
                        oversizedOk = false;
                    }
                }
                if (f == 0) {
                    MemorySegment escaped = a;
                    slab.close();
                    try {
                        escaped.get(ValueLayout.JAVA_INT, 0L);
                    } catch (IllegalStateException expected) {
                        useAfterCloseThrown = true;
                    }
                }
            }
        }
        long afterSlabBytes = TbbArena.TbbSlabArena.getActiveSlabBytes();
        check("TbbSlabArena 10k-frame alignment (16/32/64B)", alignmentOk, "Misaligned slice");
        check("TbbSlabArena allocate() zero-initializes memory", zeroedOk, "Non-zero bytes in allocate()");
        check("TbbSlabArena handles oversized allocations", oversizedOk, "Oversized slab write mismatch");
        check("TbbSlabArena enforces use-after-close safety", useAfterCloseThrown, "No IllegalStateException on closed segment");
        check("TbbSlabArena 10k-frame net active slab leak == 0 bytes",
                afterSlabBytes == baselineSlabBytes,
                "baseline=" + baselineSlabBytes + ", after=" + afterSlabBytes);
    }

    private static void testFrameRing3Slot10kFramesAndThreadScratch() {
        check("FrameRing has 3 slots", JZMemoryEngine.FRAME_RING_SLOTS == 3, "slots=" + JZMemoryEngine.FRAME_RING_SLOTS);
        boolean distinctSlots = true;
        TbbMemoryPool s0 = JZMemoryEngine.frameRingSlot(0);
        TbbMemoryPool s1 = JZMemoryEngine.frameRingSlot(1);
        TbbMemoryPool s2 = JZMemoryEngine.frameRingSlot(2);
        if (TbbAllocator.isAvailable() && s0 != null && s1 != null && s2 != null) {
            distinctSlots = (s0 != s1 && s1 != s2 && s0 != s2);
        }
        check("FrameRing slots 0/1/2 are distinct TbbMemoryPools", distinctSlots, "Slots collided");

        boolean ringStressOk = true;
        for (int f = 0; f < 10_000; f++) {
            int beforeSlot = JZMemoryEngine.getActiveFrameRingSlot();
            TbbMemoryPool fp = JZMemoryEngine.framePool();
            if (fp != null && fp.isAlive()) {
                MemorySegment seg = fp.allocate(256L, 16L);
                seg.set(ValueLayout.JAVA_INT, 0L, f);
                if (seg.get(ValueLayout.JAVA_INT, 0L) != f) {
                    ringStressOk = false;
                }
            }
            byte[] scratch = JZMemoryEngine.threadScratchBytes(1024);
            scratch[0] = (byte) f;
            TbbMemoryPool tp = JZMemoryEngine.threadScratchPool();
            if (tp != null && tp.isAlive()) {
                MemorySegment tseg = tp.allocate(128L, 16L);
                tseg.set(ValueLayout.JAVA_LONG, 0L, (long) f * 31L);
                JZMemoryEngine.resetThreadScratch();
            }
            JZMemoryEngine.onFrameEnd();
            int expectedNext = (beforeSlot + 1) % JZMemoryEngine.FRAME_RING_SLOTS;
            if (JZMemoryEngine.getActiveFrameRingSlot() != expectedNext) {
                ringStressOk = false;
            }
        }
        check("FrameRing + ThreadScratch 10k-frame rotation stress", ringStressOk, "Rotation or allocation mismatch");
    }

    private static void testSoAStoreCrudAndNoTombstoneDegradation() {
        SoAStore store = new SoAStore(32);
        check("SoAStore starts empty", store.isEmpty() && store.size() == 0, "size=" + store.size());

        boolean sentinelRejected = false;
        try {
            store.put(Long.MIN_VALUE, 0f, 0f, 0f, 0f, 0f, 0, 0);
        } catch (IllegalArgumentException expected) {
            sentinelRejected = true;
        }
        check("SoAStore rejects reserved EMPTY_KEY sentinel", sentinelRejected, "Did not throw IAE");

        final int count = 10_000;
        for (int i = 0; i < count; i++) {
            long key = ((long) (i - 5000) << 20) ^ (i * 0x9E3779B9L);
            if (key == Long.MIN_VALUE) key = 1L;
            store.put(key, i * 1.5f, i * -0.5f, i * 2.0f, 0.25f, 0.75f, i & 7, i & 0xFF);
        }
        check("SoAStore inserted 10,000 entries", store.size() == count, "size=" + store.size());

        // Delete every even entry (5,000 backward-shift + swap-remove ops)
        int removed = 0;
        for (int i = 0; i < count; i += 2) {
            long key = ((long) (i - 5000) << 20) ^ (i * 0x9E3779B9L);
            if (key == Long.MIN_VALUE) key = 1L;
            if (store.remove(key)) removed++;
        }
        check("SoAStore removed 5,000 even entries", removed == count / 2 && store.size() == count / 2,
                "removed=" + removed + ", size=" + store.size());

        // Verify all odd entries still map cleanly to their exact values
        boolean oddValid = true;
        float[] px = store.posXArray();
        float[] py = store.posYArray();
        int[] mat = store.materialOrIdArray();
        for (int i = 1; i < count; i += 2) {
            long key = ((long) (i - 5000) << 20) ^ (i * 0x9E3779B9L);
            if (key == Long.MIN_VALUE) key = 1L;
            int slot = store.findSlot(key);
            if (slot < 0 || px[slot] != i * 1.5f || py[slot] != i * -0.5f || mat[slot] != (i & 0xFF)) {
                oddValid = false;
                break;
            }
        }
        check("SoAStore swap-remove + backward-shift preserved all 5,000 remaining odd entries",
                oddValid, "Corrupted slot after swap-remove");

        // Re-insert removed keys to verify zero tombstone table lockup
        for (int i = 0; i < count; i += 2) {
            long key = ((long) (i - 5000) << 20) ^ (i * 0x9E3779B9L);
            if (key == Long.MIN_VALUE) key = 1L;
            store.put(key, i * 3.0f, 1.0f, 2.0f, 0f, 0f, 1, 99);
        }
        check("SoAStore re-insert after 5,000 deletes succeeds cleanly", store.size() == count, "size=" + store.size());
        store.clear();
        check("SoAStore clear() resets size to 0", store.isEmpty() && store.findSlot(1L) == -1, "size=" + store.size());
    }

    private static void testPrimitiveSlabPoolBorrowReturnHits() {
        long hitsBefore = PrimitiveSlabPool.getTotalHits();
        byte[] b1 = PrimitiveSlabPool.borrowBytes(4096);
        check("PrimitiveSlabPool byte[] length >= requested", b1.length >= 4096, "len=" + b1.length);
        PrimitiveSlabPool.returnBytes(b1);
        byte[] b2 = PrimitiveSlabPool.borrowBytes(4096);
        check("PrimitiveSlabPool byte[] reuses returned slab", b2 == b1, "Expected pooled instance");
        PrimitiveSlabPool.returnBytes(b2);

        float[] f1 = PrimitiveSlabPool.borrowFloats(1024);
        PrimitiveSlabPool.returnFloats(f1);
        float[] f2 = PrimitiveSlabPool.borrowFloats(1024);
        check("PrimitiveSlabPool float[] reuses returned slab", f2 == f1, "Expected pooled float[]");
        PrimitiveSlabPool.returnFloats(f2);

        int[] i1 = PrimitiveSlabPool.borrowInts(512);
        PrimitiveSlabPool.returnInts(i1);
        int[] i2 = PrimitiveSlabPool.borrowInts(512);
        check("PrimitiveSlabPool int[] reuses returned slab", i2 == i1, "Expected pooled int[]");
        PrimitiveSlabPool.returnInts(i2);

        long[] l1 = PrimitiveSlabPool.borrowLongs(256);
        PrimitiveSlabPool.returnLongs(l1);
        long[] l2 = PrimitiveSlabPool.borrowLongs(256);
        check("PrimitiveSlabPool long[] reuses returned slab", l2 == l1, "Expected pooled long[]");
        PrimitiveSlabPool.returnLongs(l2);

        byte[] huge = PrimitiveSlabPool.borrowBytes(PrimitiveSlabPool.MAX_POOLED_BYTES + 1024);
        check("PrimitiveSlabPool oversized array bypasses pooling cleanly",
                huge.length == PrimitiveSlabPool.MAX_POOLED_BYTES + 1024, "len=" + huge.length);
        PrimitiveSlabPool.returnBytes(huge); // Must be safely ignored
        check("PrimitiveSlabPool hit counter incremented", PrimitiveSlabPool.getTotalHits() >= hitsBefore + 4,
                "hits=" + PrimitiveSlabPool.getTotalHits());
        PrimitiveSlabPool.clearCurrentThread();
    }

    private static void testJvmTopologyDualHeapFlagsAndBackpressure() {
        List<String> flags = JvmTopologyArgAdvisor
                .synthesizeProfile(JvmTopologyArgAdvisor.probeLiveHardware())
                .argumentTokens();
        String joined = String.join(" ", flags);
        check("JvmTopologyArgAdvisor emits -XX:MaxDirectMemorySize",
                joined.contains("-XX:MaxDirectMemorySize="), joined);
        check("JvmTopologyArgAdvisor emits -XX:ShenandoahRegionSize",
                joined.contains("-XX:ShenandoahRegionSize="), joined);
        check("JvmTopologyArgAdvisor emits -Djz.mem.tbbSoftLimitMb",
                joined.contains("-Djz.mem.tbbSoftLimitMb="), joined);
        check("JvmTopologyArgAdvisor emits -Djz.mem.tbbHugeThresholdKb",
                joined.contains("-Djz.mem.tbbHugeThresholdKb="), joined);
        check("JvmTopologyArgAdvisor emits -Djz.mem.vmaBudgetMb",
                joined.contains("-Djz.mem.vmaBudgetMb="), joined);
        check("JvmTopologyArgAdvisor emits -Djz.mem.vramPreTouch",
                joined.contains("-Djz.mem.vramPreTouch="), joined);

        AtomicInteger hookCalls = new AtomicInteger(0);
        VulkanVramCleaner.registerBackpressureEvictionHook("heap-balance-test", hookCalls::incrementAndGet);
        VulkanVramCleaner.triggerAdaptiveBackpressure("HeapBalanceVerificationTest");
        check("VulkanVramCleaner adaptive backpressure invokes eviction hooks",
                hookCalls.get() >= 1, "hookCalls=" + hookCalls.get());
    }
}
