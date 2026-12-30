package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * JingZero Pure Bare-Metal Memory Engine (Zero LWJGL, Zero Unsafe Deprecation).
 * <p>
 * Connects Intel oneTBB {@code tbbmalloc} directly to Java 25's deepest memory primitives:
 * <ul>
 *   <li><b>C2 JIT Critical Downcalls ({@link TbbAllocator}):</b> {@code Linker.Option.critical(false)}
 *       primitive {@code long} calls that compile to raw CPU {@code CALL} instructions without
 *       JVM safepoint or thread-state transitions.</li>
 *   <li><b>Deep JVM &amp; Allocator Bytecode Hooks ({@link JvmNativeTbbHook}):</b> Routes
 *       {@code Unsafe}, {@code SegmentFactories}, {@code DirectByteBuffer}, {@code MemoryUtil},
 *       {@code JEmallocAllocator}, and {@code LibSTB} through a unified 64-stripe tagged pointer registry.</li>
 *   <li><b>O(1) Per-Frame Scratch Pool ({@link TbbMemoryPool}):</b> Native {@code tbb_memory_pool_t}
 *       reset at frame boundaries in O(1) via {@code tbb_memory_pool_reset}.</li>
 *   <li><b>Vulkan Host Memory Callbacks ({@link TbbVulkanCallbacks}):</b> Native {@code VkAllocationCallbacks}
 *       struct backed by {@code scalable_aligned_malloc} / {@code scalable_aligned_realloc} / {@code scalable_aligned_free}.</li>
 *   <li><b>Panama {@code JavaNioAccess} + {@link VarHandle} DirectByteBuffer Factory:</b> Constructs
 *       and inspects off-heap {@code DirectByteBuffer} views directly over {@code tbbmalloc} pointers
 *       for Blaze3D ({@code MemoryTracker}, {@code GlUtil}, {@code BufferBuilder}, {@code NativeImage},
 *       {@code Uniform}, {@code TextureUtil}) without touching {@code org.lwjgl} or {@code jemalloc}.</li>
 * </ul>
 */
public final class JZMemoryEngine {

    private static final Logger LOGGER = Logger.getLogger(JZMemoryEngine.class.getName());

    private static final VarHandle VH_BUFFER_ADDRESS;
    private static final ByteOrder NATIVE_ORDER = ByteOrder.nativeOrder();
    private static final AtomicLong FRAME_COUNTER = new AtomicLong();
    public static final int FRAME_RING_SLOTS = 3; // Matches VulkanContext.MAX_FRAMES_IN_FLIGHT

    private static volatile boolean initialized = false;
    private static volatile TbbMemoryPool frameScratchPool;
    private static final TbbMemoryPool[] FRAME_RING_POOLS = new TbbMemoryPool[FRAME_RING_SLOTS];
    // Lock-free per-worker Thread-Local native & on-heap scratch pools (zero cross-thread contention!)
    private static final java.util.Set<TbbMemoryPool> ACTIVE_THREAD_POOLS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.Set<java.lang.foreign.Arena> MANAGED_SCRATCH_ARENAS =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<TbbMemoryPool> THREAD_SCRATCH_POOL = ThreadLocal.withInitial(() -> {
        ensureInitialized();
        if (!TbbAllocator.isAvailable()) return null;
        try {
            TbbMemoryPool pool = TbbMemoryPool.createScalablePool();
            ACTIVE_THREAD_POOLS.add(pool);
            return pool;
        } catch (Throwable ignored) {
            return null;
        }
    });
    private static final ThreadLocal<byte[]> THREAD_SCRATCH_BYTES = ThreadLocal.withInitial(() -> new byte[16384]);
    private static volatile int activeFrameRingSlot = 0;

    /**
     * Creates a managed {@link TbbArena#ofShared()} for long-lived per-thread scratchpads,
     * replacing GC-driven {@code Arena.ofAuto()} with deterministic shutdown lifecycle and
     * zero Shenandoah Reference Processing overhead.
     */
    public static TbbArena createManagedThreadScratchArena() {
        TbbArena a = TbbArena.ofShared();
        MANAGED_SCRATCH_ARENAS.add(a);
        return a;
    }

    public static int getManagedScratchArenaCount() {
        return MANAGED_SCRATCH_ARENAS.size();
    }

	// === JVMTI Agent Native Methods ===
	// These methods call directly into JZNativeJVMManipulator C++ agent.
	// They use TBB scalable allocator for off-heap memory management.

	private static native long allocateOffHeap(long size);
	private static native void freeOffHeap(long pointer);
	private static native void trackDirectBuffer(Object buffer, long size);

    static {
        VarHandle addrVh = null;
        try {
            MethodHandles.Lookup privateLookup = MethodHandles.privateLookupIn(Buffer.class, MethodHandles.lookup());
            addrVh = privateLookup.findVarHandle(Buffer.class, "address", long.class);
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[JingMemoryEngine] Buffer.address VarHandle fallback to MemorySegment.ofBuffer", t);
        }
        VH_BUFFER_ADDRESS = addrVh;
    }

    private JZMemoryEngine() {}

    /**
     * Initializes the JingZero Intel oneTBB memory engine.
     * Safe to call early from Mixins or from {@link net.chiretallyn.jing_zero.JingZero}.
     */
    public static synchronized boolean init() {
        if (initialized) {
            return true;
        }
        try {
            TbbLoader.load();
            if (!TbbAllocator.isAvailable()) {
                LOGGER.warning("[JingMemoryEngine] Intel oneTBB tbbmalloc is not available.");
                return false;
            }
            boolean jvmHooked = JvmNativeTbbHook.install();
            if (frameScratchPool == null) {
                try {
                    for (int s = 0; s < FRAME_RING_SLOTS; s++) {
                        FRAME_RING_POOLS[s] = TbbMemoryPool.createScalablePool();
                    }
                    frameScratchPool = FRAME_RING_POOLS[0];
                    activeFrameRingSlot = 0;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[JingMemoryEngine] FrameRing TbbMemoryPool creation skipped", t);
                }
            }
            initialized = true;
            LOGGER.info("[JingMemoryEngine] Intel oneTBB tbbmalloc engine online (C2 Critical Downcalls="
                    + TbbAllocator.isCriticalActive()
                    + ", Deep JVM Hook=" + jvmHooked
                    + ", FramePool=" + (frameScratchPool != null)
                    + ", CacheLine=" + TbbAllocator.getCacheLineSize() + "B"
                    + ", VarHandle DirectAddress=" + (VH_BUFFER_ADDRESS != null) + ").");
            return true;
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[JingMemoryEngine] Failed initializing tbbmalloc engine", t);
            return false;
        }
    }

    private static void ensureInitialized() {
        if (!initialized) {
            init();
        }
    }

    public static boolean isInitialized() {
        return initialized && TbbAllocator.isAvailable();
    }

    // =========================================================================
    // Per-Frame O(1) TbbMemoryPool & Cache Lifecycle
    // =========================================================================

    /**
     * Returns the active slot's frame-scoped {@link TbbMemoryPool} from the 3-slot {@code FrameRing}.
     * Allocations are bulk-reclaimed in O(1) via {@code tbb_memory_pool_reset} when the slot retires
     * on {@link #onFrameEnd()} (zero per-allocation {@code free()} loops).
     */
    public static TbbMemoryPool framePool() {
        ensureInitialized();
        TbbMemoryPool p = FRAME_RING_POOLS[activeFrameRingSlot];
        return (p != null && p.isAlive()) ? p : frameScratchPool;
    }

    /**
     * Returns a specific slot ({@code 0 .. FRAME_RING_SLOTS - 1}) of the 3-slot GPU/C-ABI Frame Ring.
     */
    public static TbbMemoryPool frameRingSlot(int slot) {
        ensureInitialized();
        int idx = Math.floorMod(slot, FRAME_RING_SLOTS);
        TbbMemoryPool p = FRAME_RING_POOLS[idx];
        return (p != null && p.isAlive()) ? p : frameScratchPool;
    }

    public static int getActiveFrameRingSlot() {
        return activeFrameRingSlot;
    }

    /**
     * Returns the calling worker thread's lock-free {@link TbbMemoryPool} scratch allocator
     * (eliminates cross-thread contention on the render thread's {@link #framePool()}).
     */
    public static TbbMemoryPool threadScratchPool() {
        return THREAD_SCRATCH_POOL.get();
    }

    /**
     * Resets the calling thread's native scratch pool in O(1) without releasing OS slabs.
     */
    public static void resetThreadScratch() {
        TbbMemoryPool pool = THREAD_SCRATCH_POOL.get();
        if (pool != null && pool.isAlive()) {
            pool.reset();
        }
    }

    /**
     * Returns a reusable on-heap {@code byte[]} scratch buffer owned by the calling thread
     * (Generational Shenandoah leaf array — zero off-heap pressure for pure CPU serialization/staging).
     */
    public static byte[] threadScratchBytes(int minLength) {
        byte[] buf = THREAD_SCRATCH_BYTES.get();
        if (buf.length < minLength) {
            int nextLen = Math.max(minLength, buf.length * 2);
            buf = new byte[nextLen];
            THREAD_SCRATCH_BYTES.set(buf);
        }
        return buf;
    }

    /**
     * Invoked at the end of each frame to rotate the 3-slot {@code FrameRing} and reset the
     * retired slot's {@link TbbMemoryPool} in O(1) without releasing underlying OS slabs.
     */
    public static void onFrameEnd() {
        int nextSlot = (activeFrameRingSlot + 1) % FRAME_RING_SLOTS;
        TbbMemoryPool retiring = FRAME_RING_POOLS[nextSlot];
        if (retiring != null && retiring.isAlive()) {
            retiring.reset();
            frameScratchPool = retiring;
        } else {
            TbbMemoryPool pool = frameScratchPool;
            if (pool != null && pool.isAlive()) {
                pool.reset();
            }
        }
        activeFrameRingSlot = nextSlot;
        long frame = FRAME_COUNTER.incrementAndGet();
        if ((frame & 4095L) == 0L) {
            TbbAllocator.cleanThreadBuffers();
        }
    }

    /**
     * Explicitly trims {@code tbbmalloc} internal caches and recycles all FrameRing &amp; worker thread pools
     * (e.g. on world unload, level disconnect, or adaptive off-heap backpressure).
     */
    public static void trimCaches(boolean allThreads) {
        for (int s = 0; s < FRAME_RING_SLOTS; s++) {
            TbbMemoryPool p = FRAME_RING_POOLS[s];
            if (p != null && p.isAlive()) {
                p.recycle();
            }
        }
        for (TbbMemoryPool tp : ACTIVE_THREAD_POOLS) {
            if (tp != null && tp.isAlive()) {
                tp.recycle();
            }
        }
        if (allThreads) {
            TbbAllocator.cleanAllBuffers();
        } else {
            TbbAllocator.cleanThreadBuffers();
        }
    }

    // =========================================================================
    // Raw Pointer Operations (100% Tracked in JvmNativeTbbHook)
    // =========================================================================

    public static long mallocRaw(long bytes) {
        ensureInitialized();
        long ptr = JvmNativeTbbHook.allocateTracked(bytes);
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_malloc failed for " + bytes + " bytes");
        }
        return ptr;
    }

    public static long callocRaw(long num, long size) {
        ensureInitialized();
        long ptr = JvmNativeTbbHook.callocTracked(num, size);
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_calloc failed for " + (num * size) + " bytes");
        }
        return ptr;
    }

    public static long reallocRaw(long address, long newSize) {
        ensureInitialized();
        long ptr = JvmNativeTbbHook.onLwjglRealloc(address, newSize);
        if (ptr == 0L && newSize > 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_realloc failed for " + newSize + " bytes");
        }
        return ptr;
    }

    public static void freeAddress(long address) {
        if (address != 0L) {
            JvmNativeTbbHook.onCNativeFree(address);
        }
    }

    /**
     * Allocates an off-heap {@link MemorySegment} automatically bound to Shenandoah GC {@link java.lang.ref.Cleaner}.
     * When the returned segment object is collected by the GC, the native memory is freed via {@code scalable_free}.
     */
    public static MemorySegment allocateAutoSegment(long bytes) {
        ensureInitialized();
        long ptr = mallocRaw(bytes);
        MemorySegment seg = MemorySegment.ofAddress(ptr).reinterpret(bytes);
        VulkanVramCleaner.registerOffHeap(seg, ptr, bytes);
        return seg;
    }

    /**
     * Copies {@code bytes} from {@code srcAddress} to {@code dstAddress} using HotSpot C2's
     * vectorized AVX-256/AVX-512 {@link MemorySegment#copy} intrinsic.
     */
    public static void copyMemory(long srcAddress, long dstAddress, long bytes) {
        if (bytes <= 0L || srcAddress == 0L || dstAddress == 0L || srcAddress == dstAddress) {
            return;
        }
        MemorySegment.copy(
                MemorySegment.ofAddress(srcAddress).reinterpret(bytes), 0L,
                MemorySegment.ofAddress(dstAddress).reinterpret(bytes), 0L,
                bytes
        );
    }

    // =========================================================================
    // Bare-Metal Direct Buffer Operations (100% Zero-LWJGL, tbbmalloc-backed)
    // =========================================================================

    /**
     * Allocates an explicit off-heap {@link ByteBuffer} of {@code capacity} bytes directly via
     * Intel oneTBB {@code scalable_malloc} (C2-critical downcall).
     */
    public static ByteBuffer createDirectByteBuffer(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Negative capacity: " + capacity);
        }
        ensureInitialized();
        long ptr = JvmNativeTbbHook.allocateTracked(Math.max(capacity, 1));
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_malloc failed for " + capacity + " bytes");
        }
        ByteBuffer buf = wrapAddressAsByteBuffer(ptr, capacity);
        VulkanVramCleaner.registerOffHeap(buf, ptr, capacity);
        return buf;
    }

    /**
     * Allocates a zero-initialized off-heap {@link ByteBuffer} of {@code capacity} bytes via
     * Intel oneTBB {@code scalable_calloc} (C2-critical downcall).
     */
    public static ByteBuffer createZeroedDirectByteBuffer(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Negative capacity: " + capacity);
        }
        ensureInitialized();
        long ptr = JvmNativeTbbHook.callocTracked(1L, Math.max(capacity, 1));
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_calloc failed for " + capacity + " bytes");
        }
        ByteBuffer buf = wrapAddressAsByteBuffer(ptr, capacity);
        VulkanVramCleaner.registerOffHeap(buf, ptr, capacity);
        return buf;
    }

    /**
     * Allocates a direct {@link IntBuffer} of {@code capacity} ints (4 bytes each) via {@code scalable_malloc}.
     */
    public static IntBuffer createDirectIntBuffer(int capacity) {
        return createDirectByteBuffer(Math.multiplyExact(capacity, Integer.BYTES)).asIntBuffer();
    }

    /**
     * Allocates a direct {@link FloatBuffer} of {@code capacity} floats (4 bytes each) via {@code scalable_malloc}.
     */
    public static FloatBuffer createDirectFloatBuffer(int capacity) {
        return createDirectByteBuffer(Math.multiplyExact(capacity, Float.BYTES)).asFloatBuffer();
    }

    /**
     * Allocates a power-of-two aligned off-heap {@link ByteBuffer} via
     * Intel oneTBB {@code scalable_aligned_malloc}.
     */
    public static ByteBuffer createAlignedDirectByteBuffer(int capacity, long alignment) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Negative capacity: " + capacity);
        }
        ensureInitialized();
        long ptr = JvmNativeTbbHook.alignedAllocTracked(Math.max(capacity, 1), alignment);
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_aligned_malloc failed for " + capacity + " bytes");
        }
        ByteBuffer buf = wrapAddressAsByteBuffer(ptr, capacity);
        VulkanVramCleaner.registerOffHeap(buf, ptr, capacity);
        return buf;
    }

    /**
     * Allocates a 64-byte CPU cache-line aligned off-heap {@link ByteBuffer} via
     * Intel oneTBB {@code tbb_cache_aligned_allocate} to eliminate false sharing across threads.
     */
    public static ByteBuffer createCacheAlignedDirectByteBuffer(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Negative capacity: " + capacity);
        }
        ensureInitialized();
        long ptr = JvmNativeTbbHook.cacheAlignedAllocTracked(Math.max(capacity, 1));
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc tbb_cache_aligned_allocate failed for " + capacity + " bytes");
        }
        ByteBuffer buf = wrapAddressAsByteBuffer(ptr, capacity);
        VulkanVramCleaner.registerOffHeap(buf, ptr, capacity);
        return buf;
    }

    /**
     * Allocates a GC-managed off-heap {@link ByteBuffer} (drop-in replacement for {@link ByteBuffer#allocateDirect(int)})
     * zero-initialized via {@code scalable_calloc} and automatically freed by Shenandoah GC when unreachable.
     */
    public static ByteBuffer allocateAutoDirectByteBuffer(int capacity) {
        if (capacity < 0) {
            throw new IllegalArgumentException("Negative capacity: " + capacity);
        }
        ensureInitialized();
        long ptr = JvmNativeTbbHook.callocTracked(1L, Math.max(capacity, 1));
        if (ptr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_calloc failed for " + capacity + " bytes");
        }
        ByteBuffer buf = wrapAddressAsByteBuffer(ptr, capacity);
        VulkanVramCleaner.registerOffHeap(buf, ptr, capacity);
        return buf;
    }

    /**
     * Binds an existing direct {@link ByteBuffer} to Shenandoah GC Cleaner so its native off-heap
     * memory is safely reclaimed when unreachable.
     */
    public static ByteBuffer asAutoDirectByteBuffer(ByteBuffer buffer) {
        if (buffer == null || !buffer.isDirect()) return buffer;
        long ptr = getBufferAddress(buffer);
        if (ptr != 0L) {
            VulkanVramCleaner.registerOffHeap(buffer, ptr, buffer.capacity());
        }
        return buffer;
    }

    /**
     * Resizes an off-heap {@link ByteBuffer} directly via Intel oneTBB {@code scalable_realloc}
     * (C2-critical downcall). If the old buffer was allocated before {@link JZMemoryEngine} initialization,
     * seamlessly migrates its contents to {@code tbbmalloc}.
     */
    public static ByteBuffer resizeDirectByteBuffer(ByteBuffer buffer, int newCapacity) {
        if (newCapacity < 0) {
            throw new IllegalArgumentException("Negative newCapacity: " + newCapacity);
        }
        ensureInitialized();
        long oldPtr = buffer != null ? getBufferAddress(buffer) : 0L;
        int oldCap = buffer != null ? buffer.capacity() : 0;
        long allocSize = Math.max(newCapacity, 1);

        long newPtr;
        if (oldPtr == 0L) {
            newPtr = JvmNativeTbbHook.allocateTracked(allocSize);
        } else {
            newPtr = JvmNativeTbbHook.reallocTracked(oldPtr, allocSize);
            if (newPtr == 0L) {
                // Foreign pre-init pointer: migrate to tbbmalloc and free original
                newPtr = JvmNativeTbbHook.allocateTracked(allocSize);
                if (newPtr != 0L && oldCap > 0) {
                    long copyBytes = Math.min(oldCap, newCapacity);
                    copyMemory(oldPtr, newPtr, copyBytes);
                    JvmNativeTbbHook.onCNativeFree(oldPtr);
                    VulkanVramCleaner.deregisterForRealloc(oldPtr, oldCap);
                }
            } else {
                VulkanVramCleaner.deregisterForRealloc(oldPtr, oldCap);
            }
        }

        if (newPtr == 0L) {
            throw new OutOfMemoryError("[JingMemoryEngine] tbbmalloc scalable_realloc failed from "
                    + oldCap + " to " + newCapacity + " bytes");
        }
        ByteBuffer newBuf = wrapAddressAsByteBuffer(newPtr, newCapacity);
        VulkanVramCleaner.registerOffHeap(newBuf, newPtr, newCapacity);
        return newBuf;
    }

    /**
     * Zero-copy slices a direct {@link ByteBuffer} at {@code [start, start + length)} using
     * raw pointer arithmetic and Panama {@link MemorySegment#asByteBuffer()}.
     * Replaces {@code MemoryUtil.memSlice(buffer, start, length)} in Blaze3D {@code BufferBuilder}.
     */
    public static ByteBuffer sliceDirectByteBuffer(ByteBuffer buffer, int start, int length) {
        if (buffer == null) {
            throw new NullPointerException("buffer");
        }
        long baseAddr = getBufferAddress(buffer);
        if (baseAddr == 0L) {
            return buffer.slice(start, length).order(NATIVE_ORDER);
        }
        return wrapAddressAsByteBuffer(baseAddr + start, length);
    }

    /**
     * Frees any off-heap {@link Buffer} (standard, aligned, or cache-aligned) via {@link JvmNativeTbbHook}.
     */
    public static void freeDirectByteBuffer(Buffer buffer) {
        if (buffer == null) return;
        long ptr = getBufferAddress(buffer);
        if (ptr != 0L) {
            if (!VulkanVramCleaner.freeOffHeap(ptr)) {
                if (!JvmNativeTbbHook.freeTracked(ptr)) {
                    JvmNativeTbbHook.onCNativeFree(ptr);
                }
            }
        }
    }

    /**
     * Frees an aligned off-heap {@link Buffer} via {@link JvmNativeTbbHook}.
     */
    public static void freeAlignedDirectByteBuffer(Buffer buffer) {
        freeDirectByteBuffer(buffer);
    }

    /**
     * Extracts the raw 64-bit native memory address from any direct {@link Buffer} using C2-intrinsic {@link VarHandle}.
     */
    public static long getBufferAddress(Buffer buffer) {
        if (buffer == null) return 0L;
        if (VH_BUFFER_ADDRESS != null) {
            return (long) VH_BUFFER_ADDRESS.get(buffer);
        }
        return MemorySegment.ofBuffer(buffer).address();
    }

    /**
     * Zero-copy wraps a raw 64-bit native address into a native-order {@link ByteBuffer}
     * via Java 25 Panama {@link MemorySegment#asByteBuffer()} ({@code JavaNioAccess.newDirectByteBuffer}).
     */
    public static ByteBuffer wrapAddressAsByteBuffer(long address, int capacity) {
        return MemorySegment.ofAddress(address).reinterpret(capacity).asByteBuffer().order(NATIVE_ORDER);
    }
}
