package net.chiretallyn.jing_zero.memory.dod;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.LongAdder;

/**
 * <h1>PrimitiveSlabPool</h1>
 * Thread-local on-heap primitive array slab pool ({@code byte[]}, {@code int[]}, {@code float[]}, {@code long[]})
 * designed for Generational Shenandoah GC + Data-Oriented Design (DOD).
 * <p>
 * Keeps short- and medium-lived CPU scratch buffers on the Generational Shenandoah heap as flat
 * zero-reference leaf arrays, cutting off-heap {@code tbbmalloc} / {@code Arena.ofConfined()} churn
 * and eliminating even Young Gen allocation pressure in tight per-tick / per-frame hot loops.
 * <p>
 * Bounded per-thread pool depth prevents unbounded heap retention; buffers larger than
 * {@link #MAX_POOLED_BYTES} are allocated directly on-heap and collected cheaply by Young Gen.
 */
public final class PrimitiveSlabPool {

    public static final int MAX_POOLED_BYTES = 2 * 1024 * 1024; // 2 MB cap per pooled primitive slab
    private static final int MAX_PER_BUCKET = 4;
    private static final int MIN_BUCKET_SHIFT = 8;  // 256 bytes
    private static final int MAX_BUCKET_SHIFT = 21; // 2 MB
    private static final int BUCKET_COUNT = (MAX_BUCKET_SHIFT - MIN_BUCKET_SHIFT) + 1;

    private static final LongAdder TOTAL_BORROWS = new LongAdder();
    private static final LongAdder TOTAL_HITS = new LongAdder();
    private static final LongAdder TOTAL_RETURNS = new LongAdder();

    private static final ThreadLocal<ThreadBuckets> TL = ThreadLocal.withInitial(ThreadBuckets::new);

    private PrimitiveSlabPool() {
    }

    public static byte[] borrowBytes(int minLength) {
        TOTAL_BORROWS.increment();
        int len = Math.max(1, minLength);
        int bucket = bucketForBytes(len);
        if (bucket < 0) {
            return new byte[len];
        }
        ArrayDeque<byte[]> q = TL.get().byteBuckets[bucket];
        byte[] hit = q.pollFirst();
        if (hit != null) {
            TOTAL_HITS.increment();
            return hit;
        }
        return new byte[1 << (MIN_BUCKET_SHIFT + bucket)];
    }

    public static void returnBytes(byte[] arr) {
        if (arr == null || arr.length == 0 || arr.length > MAX_POOLED_BYTES) return;
        int bucket = exactBucketForBytes(arr.length);
        if (bucket < 0) return;
        ArrayDeque<byte[]> q = TL.get().byteBuckets[bucket];
        if (q.size() < MAX_PER_BUCKET) {
            q.offerFirst(arr);
            TOTAL_RETURNS.increment();
        }
    }

    public static int[] borrowInts(int minLength) {
        TOTAL_BORROWS.increment();
        int len = Math.max(1, minLength);
        int bucket = bucketForBytes((long) len * Integer.BYTES);
        if (bucket < 0) {
            return new int[len];
        }
        ArrayDeque<int[]> q = TL.get().intBuckets[bucket];
        int[] hit = q.pollFirst();
        if (hit != null) {
            TOTAL_HITS.increment();
            return hit;
        }
        return new int[(1 << (MIN_BUCKET_SHIFT + bucket)) / Integer.BYTES];
    }

    public static void returnInts(int[] arr) {
        if (arr == null || arr.length == 0) return;
        long bytes = (long) arr.length * Integer.BYTES;
        if (bytes > MAX_POOLED_BYTES) return;
        int bucket = exactBucketForBytes(bytes);
        if (bucket < 0) return;
        ArrayDeque<int[]> q = TL.get().intBuckets[bucket];
        if (q.size() < MAX_PER_BUCKET) {
            q.offerFirst(arr);
            TOTAL_RETURNS.increment();
        }
    }

    public static float[] borrowFloats(int minLength) {
        TOTAL_BORROWS.increment();
        int len = Math.max(1, minLength);
        int bucket = bucketForBytes((long) len * Float.BYTES);
        if (bucket < 0) {
            return new float[len];
        }
        ArrayDeque<float[]> q = TL.get().floatBuckets[bucket];
        float[] hit = q.pollFirst();
        if (hit != null) {
            TOTAL_HITS.increment();
            return hit;
        }
        return new float[(1 << (MIN_BUCKET_SHIFT + bucket)) / Float.BYTES];
    }

    public static void returnFloats(float[] arr) {
        if (arr == null || arr.length == 0) return;
        long bytes = (long) arr.length * Float.BYTES;
        if (bytes > MAX_POOLED_BYTES) return;
        int bucket = exactBucketForBytes(bytes);
        if (bucket < 0) return;
        ArrayDeque<float[]> q = TL.get().floatBuckets[bucket];
        if (q.size() < MAX_PER_BUCKET) {
            q.offerFirst(arr);
            TOTAL_RETURNS.increment();
        }
    }

    public static long[] borrowLongs(int minLength) {
        TOTAL_BORROWS.increment();
        int len = Math.max(1, minLength);
        int bucket = bucketForBytes((long) len * Long.BYTES);
        if (bucket < 0) {
            return new long[len];
        }
        ArrayDeque<long[]> q = TL.get().longBuckets[bucket];
        long[] hit = q.pollFirst();
        if (hit != null) {
            TOTAL_HITS.increment();
            return hit;
        }
        return new long[(1 << (MIN_BUCKET_SHIFT + bucket)) / Long.BYTES];
    }

    public static void returnLongs(long[] arr) {
        if (arr == null || arr.length == 0) return;
        long bytes = (long) arr.length * Long.BYTES;
        if (bytes > MAX_POOLED_BYTES) return;
        int bucket = exactBucketForBytes(bytes);
        if (bucket < 0) return;
        ArrayDeque<long[]> q = TL.get().longBuckets[bucket];
        if (q.size() < MAX_PER_BUCKET) {
            q.offerFirst(arr);
            TOTAL_RETURNS.increment();
        }
    }

    /**
     * Clears the current thread's cached slabs immediately (invoked on adaptive backpressure or world unload).
     */
    public static void clearCurrentThread() {
        TL.remove();
    }

    public static long getTotalBorrows() {
        return TOTAL_BORROWS.sum();
    }

    public static long getTotalHits() {
        return TOTAL_HITS.sum();
    }

    public static long getTotalReturns() {
        return TOTAL_RETURNS.sum();
    }

    private static int bucketForBytes(long bytes) {
        if (bytes <= 0L || bytes > MAX_POOLED_BYTES) return -1;
        int shift = 64 - Long.numberOfLeadingZeros(Math.max(1L, bytes - 1L));
        if (shift < MIN_BUCKET_SHIFT) shift = MIN_BUCKET_SHIFT;
        if (shift > MAX_BUCKET_SHIFT) return -1;
        return shift - MIN_BUCKET_SHIFT;
    }

    private static int exactBucketForBytes(long bytes) {
        if (bytes < (1L << MIN_BUCKET_SHIFT) || bytes > MAX_POOLED_BYTES || (bytes & (bytes - 1L)) != 0L) {
            return -1;
        }
        int shift = Long.numberOfTrailingZeros(bytes);
        return (shift >= MIN_BUCKET_SHIFT && shift <= MAX_BUCKET_SHIFT) ? (shift - MIN_BUCKET_SHIFT) : -1;
    }

    @SuppressWarnings("unchecked")
    private static final class ThreadBuckets {
        final ArrayDeque<byte[]>[] byteBuckets = new ArrayDeque[BUCKET_COUNT];
        final ArrayDeque<int[]>[] intBuckets = new ArrayDeque[BUCKET_COUNT];
        final ArrayDeque<float[]>[] floatBuckets = new ArrayDeque[BUCKET_COUNT];
        final ArrayDeque<long[]>[] longBuckets = new ArrayDeque[BUCKET_COUNT];

        ThreadBuckets() {
            for (int i = 0; i < BUCKET_COUNT; i++) {
                byteBuckets[i] = new ArrayDeque<>(MAX_PER_BUCKET);
                intBuckets[i] = new ArrayDeque<>(MAX_PER_BUCKET);
                floatBuckets[i] = new ArrayDeque<>(MAX_PER_BUCKET);
                longBuckets[i] = new ArrayDeque<>(MAX_PER_BUCKET);
            }
        }
    }
}
