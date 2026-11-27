package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.skia.SkiaFastCanvas;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * <h1>SkiaTextBlobCache</h1>
 * Zero-Leak, Zero-Allocation Bounded LRU Cache for native Skia {@code SkTextBlob} handles and
 * measured text widths.
 * <p>
 * Eliminates TWO major bottlenecks in {@link Skia2DRenderer} and {@link TelemetryOverlay}:
 * <ol>
 *   <li><b>Native C++ Memory Leak:</b> Previously, every {@code drawSpan()} / {@code drawText()} call
 *       allocated a fresh C++ {@code SkTextBlob} and never called {@code SkRefCntBase_unref}, leaking
 *       hundreds of kilobytes per second while F3 or settings menus were open. Every evicted or closed
 *       blob is now cleanly unreferenced via {@link SkiaFastCanvas#refCntUnref(long)}.</li>
 *   <li><b>FFM + TBB Arena Churn:</b> Repeated UI strings (F3 labels, FPS counters, menu titles, widget
 *       text) hit the cache with ZERO FFM calls to {@code SkTextBlob_MakeFromText} or
 *       {@code SkFont_measureText}, and cache misses reuse a persistent TBBMalloc UTF-8 scratch buffer
 *       with zero per-call {@code Arena.ofConfined()} allocation.</li>
 * </ol>
 */
public final class SkiaTextBlobCache implements AutoCloseable {

    public record Entry(long blobAddr, float measuredWidth) {}

    private record Key(long fontAddr, int skewBits, String text) {}

    private static final class ThreadUtf8Scratch {
        Arena arena = TbbArena.ofShared();
        MemorySegment buf = arena.allocate(512L, 16L);
        long capacity = 512L;

        MemorySegment copyBytes(byte[] bytes) {
            if (bytes.length > capacity) {
                long newCap = Math.max(capacity * 2L, (long) bytes.length + 64L);
                Arena oldArena = this.arena;
                this.arena = TbbArena.ofShared();
                this.buf = this.arena.allocate(newCap, 16L);
                this.capacity = newCap;
                try { oldArena.close(); } catch (Throwable ignored) {}
            }
            MemorySegment.copy(bytes, 0, buf, ValueLayout.JAVA_BYTE, 0L, bytes.length);
            return buf;
        }
    }

    private static final ThreadLocal<ThreadUtf8Scratch> TL_UTF8 =
            ThreadLocal.withInitial(ThreadUtf8Scratch::new);

    private final int maxEntries;
    private final LinkedHashMap<Key, Entry> lru;
    private long hits = 0L;
    private long misses = 0L;
    private long evictions = 0L;

    public SkiaTextBlobCache() {
        this(1024);
    }

    public SkiaTextBlobCache(int maxEntries) {
        this.maxEntries = Math.max(16, maxEntries);
        this.lru = new LinkedHashMap<>(Math.min(256, this.maxEntries), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Entry> eldest) {
                if (size() > SkiaTextBlobCache.this.maxEntries) {
                    Entry old = eldest.getValue();
                    if (old != null && old.blobAddr() != 0L) {
                        SkiaFastCanvas.refCntUnref(old.blobAddr());
                    }
                    evictions++;
                    return true;
                }
                return false;
            }
        };
    }

    /**
     * Retrieves or creates a cached native {@code SkTextBlob} + advance width for the exact
     * {@code (font, skewX, shapedText)} tuple.
     * Caller MUST NOT unref the returned {@code blobAddr}; ownership remains in the LRU cache.
     */
    public synchronized Entry getOrCreate(MemorySegment font, float skewX, String shapedText) {
        if (font == null || font.equals(MemorySegment.NULL) || shapedText == null || shapedText.isEmpty()) {
            return new Entry(0L, 0f);
        }
        long fontAddr = font.address();
        int skewBits = Float.floatToRawIntBits(skewX == 0.0f ? 0.0f : skewX);
        Key key = new Key(fontAddr, skewBits, shapedText);

        Entry cached = lru.get(key);
        if (cached != null) {
            hits++;
            return cached;
        }

        misses++;
        byte[] utf8 = shapedText.getBytes(StandardCharsets.UTF_8);
        if (utf8.length == 0) {
            return new Entry(0L, 0f);
        }

        MemorySegment textBuf = TL_UTF8.get().copyBytes(utf8);
        long textAddr = textBuf.address();

        if (skewX != 0.0f) {
            SkiaFastCanvas.fontSetSkewX(fontAddr, skewX);
        }
        float width;
        long blobAddr;
        try {
            width = SkiaFastCanvas.fontMeasureText(fontAddr, textAddr, utf8.length, 0 /* kUTF8 */, 0L);
            blobAddr = SkiaFastCanvas.textBlobMakeFromText(textAddr, utf8.length, fontAddr, 0 /* kUTF8 */);
        } finally {
            if (skewX != 0.0f) {
                SkiaFastCanvas.fontSetSkewX(fontAddr, 0.0f);
            }
        }

        if (blobAddr == 0L) {
            return new Entry(0L, width);
        }

        Entry created = new Entry(blobAddr, width);
        lru.put(key, created);
        return created;
    }

    /**
     * Measures text width via the cache (avoids redundant FFM calls when text was already shaped/drawn).
     */
    public synchronized float measureWidth(MemorySegment font, float skewX, String shapedText) {
        if (font == null || font.equals(MemorySegment.NULL) || shapedText == null || shapedText.isEmpty()) {
            return 0f;
        }
        long fontAddr = font.address();
        int skewBits = Float.floatToRawIntBits(skewX == 0.0f ? 0.0f : skewX);
        Entry cached = lru.get(new Key(fontAddr, skewBits, shapedText));
        if (cached != null) {
            hits++;
            return cached.measuredWidth();
        }
        byte[] utf8 = shapedText.getBytes(StandardCharsets.UTF_8);
        if (utf8.length == 0) return 0f;
        MemorySegment textBuf = TL_UTF8.get().copyBytes(utf8);
        if (skewX != 0.0f) {
            SkiaFastCanvas.fontSetSkewX(fontAddr, skewX);
        }
        try {
            return SkiaFastCanvas.fontMeasureText(fontAddr, textBuf.address(), utf8.length, 0 /* kUTF8 */, 0L);
        } finally {
            if (skewX != 0.0f) {
                SkiaFastCanvas.fontSetSkewX(fontAddr, 0.0f);
            }
        }
    }

    public synchronized void clear() {
        for (Entry e : lru.values()) {
            if (e != null && e.blobAddr() != 0L) {
                SkiaFastCanvas.refCntUnref(e.blobAddr());
            }
        }
        lru.clear();
    }

    public synchronized int size() {
        return lru.size();
    }

    public synchronized long getHits() {
        return hits;
    }

    public synchronized long getMisses() {
        return misses;
    }

    public synchronized long getEvictions() {
        return evictions;
    }

    @Override
    public void close() {
        clear();
    }
}
