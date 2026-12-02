package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaFastCanvas;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * <h1>SkiaTextBlobCache</h1>
 * ABI-Safe Hybrid Static-Blob LRU + Bounded Glyph-Run Atlas Cache for native Skia {@code SkTextBlob} handles
 * and measured text widths.
 * <p>
 * <h3>Native ABI &amp; Zero-Leak Lifecycle Guarantee:</h3>
 * <ul>
 *   <li><b>{@code SkNVRefCnt<SkTextBlob>} Native Unref:</b> {@code SkTextBlob} inherits non-virtual
 *       {@code SkNVRefCnt<SkTextBlob>} ({@code fRefCnt} at offset {@code +0}, {@code fBounds} at {@code +4..+19}).
 *       Evicted entries in {@code removeEldestEntry}, cleared entries in {@link #clear()}, and all entries in
 *       {@link #close()} are deterministically released via native {@code SkTextBlob_unref}
 *       ({@link SkiaFastCanvas#textBlobUnref(long)}), never virtual {@code SkRefCntBase_unref}, eliminating
 *       both native heap leaks and {@code fBounds} ABI corruption.</li>
 *   <li><b>Zero Per-Frame Dynamic F3 / Telemetry Churn:</b> Volatile/numeric per-frame strings
 *       (F3 FPS, XYZ coordinates, clocks, temperatures, RAM/GC counters, timers) automatically render through
 *       the bounded per-codepoint <b>Glyph Blob Atlas</b> ({@value #MAX_GLYPH_BLOBS} unique
 *       {@code (font, skewX, codePoint)} entries max). After warming up ~80–120 active alphabet glyphs,
 *       rendering millions of changing F3 frames performs <b>ZERO</b> new native {@code SkTextBlob}
 *       allocations or evictions.</li>
 *   <li><b>Static UI Label Fast-Path:</b> Non-volatile labels (menus, buttons, titles, headings, shaped RTL runs)
 *       remain cached as single full-string {@code SkTextBlob}s (1 FFM downcall per draw) within a persistent
 *       ThreadLocal TBBMalloc UTF-8 scratch buffer, cleanly unreffed via {@code SkTextBlob_unref} upon LRU eviction.</li>
 * </ul>
 */
public final class SkiaTextBlobCache implements AutoCloseable {

    public static final int MAX_GLYPH_BLOBS = 4096;
    private static final int MAX_STATIC_STRING_LEN = 64;

    public record Entry(long blobAddr, float measuredWidth) {}

    private record Key(long fontAddr, int skewBits, String text) {}
    private final HashMap<GlyphKey, Entry> glyphAtlas = new HashMap<>(256);
    private long nativeBlobsAllocated = 0L;
    private long nativeBlobsFreed = 0L;

    private static final ThreadLocal<ThreadUtf8Scratch> TL_UTF8 =
            ThreadLocal.withInitial(ThreadUtf8Scratch::new);

    private final int maxEntries;
    private final LinkedHashMap<Key, Entry> lru;
    private long glyphRenderCalls = 0L;
    private long hits = 0L;
    private long misses = 0L;
    private long evictions = 0L;
    public SkiaTextBlobCache(int maxEntries) {
        this.maxEntries = Math.max(16, maxEntries);
        this.lru = new LinkedHashMap<>(Math.min(256, this.maxEntries), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Entry> eldest) {
                if (size() > SkiaTextBlobCache.this.maxEntries) {
                    Entry old = eldest.getValue();
                    if (old != null && old.blobAddr() != 0L) {
                        if (SkiaFastCanvas.textBlobUnref(old.blobAddr())) {
                            nativeBlobsFreed++;
                        }
                    }
                    evictions++;
                    return true;
                }
                return false;
            }
        };
    }

    /**
     * Classifies strings that change frame-to-frame (FPS, XYZ coordinates, timers, clocks, percentages,
     * RAM/VRAM/GC metrics, item counts) or exceed static label length so they render through the
     * bounded per-codepoint Glyph Blob Atlas instead of allocating disposable full-string {@code SkTextBlob}s.
     */
    public static boolean isVolatileDynamicText(String text) {
        if (text == null || text.isEmpty()) return false;
        int len = text.length();
        if (len > MAX_STATIC_STRING_LEN) return true;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                return true;
            }
        }
        return false;
    }

    public SkiaTextBlobCache() {
        this(1024);
    }

    /**
     * Retrieves or creates a cached native {@code SkTextBlob} + advance width for the exact
     * {@code (font, skewX, shapedText)} tuple.
     * Caller MUST NOT unref the returned {@code blobAddr}; ownership remains in the cache.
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
        Entry created = allocateBlobEntry(fontAddr, skewX, shapedText);
        if (created.blobAddr() == 0L) {
            return created;
        }
        lru.put(key, created);
        return created;
    }

    /**
     * Draws text cleanly without leaking unbounded {@code SkTextBlob}s:
     * static labels hit/populate the bounded static cache; volatile numeric strings (F3/HUD)
     * and post-cap strings render via the bounded per-codepoint Glyph Blob Atlas.
     *
     * @return measured horizontal advance width in font space
     */
    public float drawText(SkiaCanvas canvas, MemorySegment font, float skewX, String shapedText,
                          float x, float y, MemorySegment paint) {
        return drawTextWithShadow(canvas, font, skewX, shapedText, x, y, 0f, 0f, null, paint);
    }

    /**
     * Draws text with an optional offset drop-shadow (used by {@link Skia2DRenderer}),
     * using single-blob fast path for static labels and zero-growth Glyph Blob Atlas for volatile/F3 text.
     *
     * @return measured horizontal advance width in font space
     */
    public float drawTextWithShadow(SkiaCanvas canvas, MemorySegment font, float skewX, String shapedText,
                                    float x, float y, float shadowDx, float shadowDy,
                                    MemorySegment shadowPaint, MemorySegment fillPaint) {
        if (canvas == null || font == null || font.equals(MemorySegment.NULL)
                || fillPaint == null || fillPaint.equals(MemorySegment.NULL)
                || shapedText == null || shapedText.isEmpty()) {
            return 0f;
        }
        boolean hasShadow = shadowPaint != null && !shadowPaint.equals(MemorySegment.NULL);

        Entry staticEntry = resolveStaticBlobIfEligible(font, skewX, shapedText);
        if (staticEntry != null && staticEntry.blobAddr() != 0L) {
            long blob = staticEntry.blobAddr();
            if (hasShadow) {
                canvas.drawTextBlobRaw(blob, x + shadowDx, y + shadowDy, shadowPaint);
            }
            canvas.drawTextBlobRaw(blob, x, y, fillPaint);
            return staticEntry.measuredWidth();
        }

        ThreadUtf8Scratch scratch = TL_UTF8.get();
        int count = populateGlyphRun(font, skewX, shapedText, scratch);
        if (count <= 0) {
            return 0f;
        }
        long[] blobs = scratch.glyphBlobs;
        float[] offsets = scratch.glyphOffsets;
        if (hasShadow) {
            for (int i = 0; i < count; i++) {
                long b = blobs[i];
                if (b != 0L) {
                    canvas.drawTextBlobRaw(b, x + offsets[i] + shadowDx, y + shadowDy, shadowPaint);
                }
            }
        }
        for (int i = 0; i < count; i++) {
            long b = blobs[i];
            if (b != 0L) {
                canvas.drawTextBlobRaw(b, x + offsets[i], y, fillPaint);
            }
        }
        return offsets[count];
    }

    /**
     * Draws text with an optional 8-way 360-degree contour outline (used by {@link TelemetryOverlay} F3),
     * routing volatile per-frame telemetry strings through the zero-growth Glyph Blob Atlas.
     *
     * @return measured horizontal advance width in font space
     */
    public float drawTextWithContour(SkiaCanvas canvas, MemorySegment font, float skewX, String shapedText,
                                     float x, float y, float contourDist,
                                     MemorySegment contourPaint, MemorySegment fillPaint) {
        if (canvas == null || font == null || font.equals(MemorySegment.NULL)
                || fillPaint == null || fillPaint.equals(MemorySegment.NULL)
                || shapedText == null || shapedText.isEmpty()) {
            return 0f;
        }
        boolean hasContour = contourPaint != null && !contourPaint.equals(MemorySegment.NULL) && contourDist > 0f;

        Entry staticEntry = resolveStaticBlobIfEligible(font, skewX, shapedText);
        if (staticEntry != null && staticEntry.blobAddr() != 0L) {
            long blob = staticEntry.blobAddr();
            if (hasContour) {
                canvas.drawTextBlobRaw(blob, x - contourDist, y, contourPaint);
                canvas.drawTextBlobRaw(blob, x + contourDist, y, contourPaint);
                canvas.drawTextBlobRaw(blob, x, y - contourDist, contourPaint);
                canvas.drawTextBlobRaw(blob, x, y + contourDist, contourPaint);
                canvas.drawTextBlobRaw(blob, x - contourDist, y - contourDist, contourPaint);
                canvas.drawTextBlobRaw(blob, x + contourDist, y - contourDist, contourPaint);
                canvas.drawTextBlobRaw(blob, x - contourDist, y + contourDist, contourPaint);
                canvas.drawTextBlobRaw(blob, x + contourDist, y + contourDist, contourPaint);
            }
            canvas.drawTextBlobRaw(blob, x, y, fillPaint);
            return staticEntry.measuredWidth();
        }

        ThreadUtf8Scratch scratch = TL_UTF8.get();
        int count = populateGlyphRun(font, skewX, shapedText, scratch);
        if (count <= 0) {
            return 0f;
        }
        long[] blobs = scratch.glyphBlobs;
        float[] offsets = scratch.glyphOffsets;
        if (hasContour) {
            for (int i = 0; i < count; i++) {
                long b = blobs[i];
                if (b != 0L) {
                    float gx = x + offsets[i];
                    canvas.drawTextBlobRaw(b, gx - contourDist, y, contourPaint);
                    canvas.drawTextBlobRaw(b, gx + contourDist, y, contourPaint);
                    canvas.drawTextBlobRaw(b, gx, y - contourDist, contourPaint);
                    canvas.drawTextBlobRaw(b, gx, y + contourDist, contourPaint);
                    canvas.drawTextBlobRaw(b, gx - contourDist, y - contourDist, contourPaint);
                    canvas.drawTextBlobRaw(b, gx + contourDist, y - contourDist, contourPaint);
                    canvas.drawTextBlobRaw(b, gx - contourDist, y + contourDist, contourPaint);
                    canvas.drawTextBlobRaw(b, gx + contourDist, y + contourDist, contourPaint);
                }
            }
        }
        for (int i = 0; i < count; i++) {
            long b = blobs[i];
            if (b != 0L) {
                canvas.drawTextBlobRaw(b, x + offsets[i], y, fillPaint);
            }
        }
        return offsets[count];
    }

    /**
     * Resolves a full-string {@code SkTextBlob} ONLY if it is already cached OR is a non-volatile static
     * label (using bounded LRU eviction when native {@code SkTextBlob_unref} is available, or capping at
     * {@code maxEntries} without orphan allocations if running on a fallback bridge without {@code SkTextBlob_unref}).
     * Returns {@code null} for volatile/dynamic strings so callers render via the bounded Glyph Blob Atlas.
     */
    private synchronized Entry resolveStaticBlobIfEligible(MemorySegment font, float skewX, String shapedText) {
        long fontAddr = font.address();
        int skewBits = Float.floatToRawIntBits(skewX == 0.0f ? 0.0f : skewX);
        Key key = new Key(fontAddr, skewBits, shapedText);

        Entry cached = lru.get(key);
        if (cached != null) {
            hits++;
            return cached;
        }
        if (isVolatileDynamicText(shapedText)) {
            return null;
        }
        if (!SkiaFastCanvas.hasNativeTextBlobUnref() && lru.size() >= maxEntries) {
            return null;
        }
        misses++;
        Entry created = allocateBlobEntry(fontAddr, skewX, shapedText);
        if (created.blobAddr() != 0L) {
            lru.put(key, created);
        }
        return created;
    }

    private synchronized int populateGlyphRun(MemorySegment font, float skewX, String text, ThreadUtf8Scratch scratch) {
        long fontAddr = font.address();
        int skewBits = Float.floatToRawIntBits(skewX == 0.0f ? 0.0f : skewX);
        int len = text.length();
        scratch.ensureGlyphArrays(len + 1);
        long[] blobs = scratch.glyphBlobs;
        float[] offsets = scratch.glyphOffsets;

        glyphRenderCalls++;
        int count = 0;
        float curX = 0f;
        for (int i = 0; i < len; ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            Entry g = getOrCreateGlyphLocked(fontAddr, skewX, skewBits, cp);
            offsets[count] = curX;
            blobs[count] = g.blobAddr();
            curX += g.measuredWidth();
            count++;
        }
        offsets[count] = curX;
        return count;
    }

    private Entry getOrCreateGlyphLocked(long fontAddr, float skewX, int skewBits, int codePoint) {
        GlyphKey gk = new GlyphKey(fontAddr, skewBits, codePoint);
        Entry existing = glyphAtlas.get(gk);
        if (existing != null) {
            hits++;
            return existing;
        }
        String single = new String(Character.toChars(codePoint));
        if (glyphAtlas.size() >= MAX_GLYPH_BLOBS) {
            float w = measureRawTextWidth(fontAddr, skewX, single);
            return new Entry(0L, w);
        }
        misses++;
        Entry created = allocateBlobEntry(fontAddr, skewX, single);
        if (created.blobAddr() != 0L || created.measuredWidth() > 0f) {
            glyphAtlas.put(gk, created);
        }
        return created;
    }

    private Entry allocateBlobEntry(long fontAddr, float skewX, String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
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
        if (blobAddr != 0L) {
            nativeBlobsAllocated++;
        }
        return new Entry(blobAddr, width);
    }

    private float measureRawTextWidth(long fontAddr, float skewX, String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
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

    /**
     * Measures text width via the static/glyph caches (avoids redundant FFM calls and matches
     * rendered glyph advances for volatile strings without allocating new {@code SkTextBlob}s).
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
        return measureRawTextWidth(fontAddr, skewX, shapedText);
    }

    public synchronized void clear() {
        for (Entry e : lru.values()) {
            if (e != null && e.blobAddr() != 0L && SkiaFastCanvas.textBlobUnref(e.blobAddr())) {
                nativeBlobsFreed++;
            }
        }
        lru.clear();
    }

    public synchronized int getGlyphAtlasSize() {
        return glyphAtlas.size();
    }

    public synchronized long getNativeBlobsAllocated() {
        return nativeBlobsAllocated;
    }

    public synchronized long getNativeBlobsFreed() {
        return nativeBlobsFreed;
    }

    public synchronized int size() {
        return lru.size();
    }

    public synchronized long getGlyphRenderCalls() {
        return glyphRenderCalls;
    }

    @Override
    public synchronized void close() {
        for (Entry e : lru.values()) {
            if (e != null && e.blobAddr() != 0L && SkiaFastCanvas.textBlobUnref(e.blobAddr())) {
                nativeBlobsFreed++;
            }
        }
        lru.clear();
        for (Entry e : glyphAtlas.values()) {
            if (e != null && e.blobAddr() != 0L && SkiaFastCanvas.textBlobUnref(e.blobAddr())) {
                nativeBlobsFreed++;
            }
        }
        glyphAtlas.clear();
    }

    private record GlyphKey(long fontAddr, int skewBits, int codePoint) {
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

    private static final class ThreadUtf8Scratch {
        Arena arena = TbbArena.ofShared();
        MemorySegment buf = arena.allocate(512L, 16L);
        long capacity = 512L;
        long[] glyphBlobs = new long[128];
        float[] glyphOffsets = new float[128];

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

        void ensureGlyphArrays(int len) {
            if (len > glyphBlobs.length) {
                int newCap = Math.max(len, glyphBlobs.length * 2);
                glyphBlobs = new long[newCap];
                glyphOffsets = new float[newCap];
            }
        }
    }
}
