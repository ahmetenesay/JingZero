package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * High-performance off-heap and VRAM lifecycle orchestrator bound to OpenJDK 25
 * {@link java.lang.ref.Cleaner} and Generational Shenandoah GC.
 * <p>
 * Eliminates manual Vulkan resource tracking and prevents out-of-VRAM crashes by
 * binding native Vulkan buffers, device memory slabs, textures, and staging pools
 * directly to Java object reachability. When Shenandoah GC sweeps unreachable Java
 * wrappers, cleanable hooks automatically invoke native {@code vkFreeMemory},
 * {@code vkDestroyBuffer}, and {@code vkDestroyImage} downcalls via the Vulkan
 * frames-in-flight deferred destruction ring.
 * <p>
 * 100% Panama FFM, Zero LWJGL, Zero java.awt, Zero com.ibm.icu.
 */
public final class VulkanVramCleaner {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VRAM");

    private static final Cleaner VRAM_CLEANER = Cleaner.create(runnable -> {
        Thread thread = new Thread(runnable, "JZ-ShenandoahVramCleaner");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.setDaemon(true);
        return thread;
    });

    // VRAM Metrics
    private static final AtomicLong TOTAL_ALLOCATED_VRAM = new AtomicLong(0L);
    private static final AtomicInteger ACTIVE_BUFFERS = new AtomicInteger(0);
    private static final AtomicInteger ACTIVE_IMAGES = new AtomicInteger(0);

    // Off-Heap Metrics
    private static final AtomicLong TOTAL_OFFHEAP_BYTES = new AtomicLong(0L);
    private static final AtomicInteger ACTIVE_OFFHEAP_ALLOCATIONS = new AtomicInteger(0);

    // Adaptive Emergency Pressure Thresholds (Option 2 Fallback: >90% heap or >3.5 GB off-heap or >2.5 GB VRAM)
    private static final long VRAM_PRESSURE_THRESHOLD_BYTES = (long) (2.5 * 1024 * 1024 * 1024); // 2.5 GB
    private static final long OFFHEAP_PRESSURE_THRESHOLD_BYTES = (long) (3.5 * 1024 * 1024 * 1024); // 3.5 GB
    private static volatile long lastGcSuggestionTime = 0L;
    private static final VarHandle VH_LAST_GC_TIME;
    static {
        try {
            VH_LAST_GC_TIME = MethodHandles.lookup().findStaticVarHandle(VulkanVramCleaner.class, "lastGcSuggestionTime", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    // Active off-heap Cleaner cleanup actions mapped by native address
    private static final java.util.concurrent.ConcurrentHashMap<Long, OffHeapCleanupAction> ACTIVE_OFFHEAP_ACTIONS = new java.util.concurrent.ConcurrentHashMap<>();

    // =========================================================================
    // On-Heap Ghost Carrier Classes
    // =========================================================================

    /**
     * On-heap carrier wrapping native Vulkan VkBuffer and VkDeviceMemory handles.
     * When collected by Shenandoah GC, handles are freed via the frames-in-flight deferred destruction ring.
     */
    public static final class VulkanBufferCarrier implements AutoCloseable {
        private static final VarHandle VH_CLOSED;
        static {
            try {
                VH_CLOSED = MethodHandles.lookup().findVarHandle(VulkanBufferCarrier.class, "closed", int.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private final MemorySegment device;
        private final long bufferHandle;
        private final long memoryHandle;
        private final long sizeBytes;
        private volatile int closed = 0;
        private volatile Cleaner.Cleanable cleanable;

        VulkanBufferCarrier(MemorySegment device, long bufferHandle, long memoryHandle, long sizeBytes) {
            this.device = device;
            this.bufferHandle = bufferHandle;
            this.memoryHandle = memoryHandle;
            this.sizeBytes = sizeBytes;
        }

        void setCleanable(Cleaner.Cleanable cleanable) {
            this.cleanable = cleanable;
        }

        public MemorySegment device() { return device; }
        public long bufferHandle() { return bufferHandle; }
        public long memoryHandle() { return memoryHandle; }
        public MemorySegment buffer() { return MemorySegment.ofAddress(bufferHandle); }
        public MemorySegment memory() { return MemorySegment.ofAddress(memoryHandle); }
        public long sizeBytes() { return sizeBytes; }

        public void copyFrom(MemorySegment src, long bytes) {
            if (isClosed() || device == null || device.equals(MemorySegment.NULL) || memoryHandle == 0L || bytes <= 0L) return;
            long copyLen = Math.min(bytes, sizeBytes);
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment ppData = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkMapMemory(device, MemorySegment.ofAddress(memoryHandle), 0L, copyLen, 0, ppData);
                if (res == Vulkan.VK_SUCCESS()) {
                    long mappedAddr = ppData.get(ValueLayout.JAVA_LONG, 0);
                    MemorySegment mappedSeg = MemorySegment.ofAddress(mappedAddr).reinterpret(copyLen);
                    MemorySegment.copy(src, 0L, mappedSeg, 0L, copyLen);
                    Vulkan.vkUnmapMemory(device, MemorySegment.ofAddress(memoryHandle));
                }
            }
        }

        public boolean isClosed() { return ((int) VH_CLOSED.getAcquire(this)) != 0; }

        @Override
        public void close() {
            if (VH_CLOSED.compareAndSet(this, 0, 1)) {
                VarHandle.releaseFence();
                Cleaner.Cleanable c = this.cleanable;
                if (c != null) {
                    c.clean();
                }
            }
        }
    }

    /**
     * On-heap carrier wrapping native Vulkan VkImage, VkImageView, and VkDeviceMemory handles.
     */
    public static final class VulkanImageCarrier implements AutoCloseable {
        private static final VarHandle VH_CLOSED;
        static {
            try {
                VH_CLOSED = MethodHandles.lookup().findVarHandle(VulkanImageCarrier.class, "closed", int.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private final MemorySegment device;
        private final long imageHandle;
        private final long imageViewHandle;
        private final long memoryHandle;
        private final long sizeBytes;
        private volatile int closed = 0;
        private volatile Cleaner.Cleanable cleanable;

        VulkanImageCarrier(MemorySegment device, long imageHandle, long imageViewHandle, long memoryHandle, long sizeBytes) {
            this.device = device;
            this.imageHandle = imageHandle;
            this.imageViewHandle = imageViewHandle;
            this.memoryHandle = memoryHandle;
            this.sizeBytes = sizeBytes;
        }

        void setCleanable(Cleaner.Cleanable cleanable) {
            this.cleanable = cleanable;
        }

        public MemorySegment device() { return device; }
        public long imageHandle() { return imageHandle; }
        public long imageViewHandle() { return imageViewHandle; }
        public long memoryHandle() { return memoryHandle; }
        public MemorySegment image() { return MemorySegment.ofAddress(imageHandle); }
        public MemorySegment imageView() { return MemorySegment.ofAddress(imageViewHandle); }
        public long sizeBytes() { return sizeBytes; }
        public boolean isClosed() { return ((int) VH_CLOSED.getAcquire(this)) != 0; }

        @Override
        public void close() {
            if (VH_CLOSED.compareAndSet(this, 0, 1)) {
                VarHandle.releaseFence();
                Cleaner.Cleanable c = this.cleanable;
                if (c != null) {
                    c.clean();
                }
            }
        }
    }

    /**
     * On-heap carrier wrapping a generic off-heap native memory allocation.
     */
    public static final class OffHeapCarrier implements AutoCloseable {
        private static final VarHandle VH_CLOSED;
        static {
            try {
                VH_CLOSED = MethodHandles.lookup().findVarHandle(OffHeapCarrier.class, "closed", int.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private final long address;
        private final long sizeBytes;
        private final MemorySegment segment;
        private volatile int closed = 0;
        private volatile Cleaner.Cleanable cleanable;

        OffHeapCarrier(long address, long sizeBytes) {
            this.address = address;
            this.sizeBytes = sizeBytes;
            this.segment = address != 0L ? MemorySegment.ofAddress(address).reinterpret(sizeBytes) : MemorySegment.NULL;
        }

        void setCleanable(Cleaner.Cleanable cleanable) {
            this.cleanable = cleanable;
        }

        public long address() { return address; }
        public long sizeBytes() { return sizeBytes; }
        public MemorySegment segment() { return segment; }

        public ByteBuffer asByteBuffer() {
            return JZMemoryEngine.wrapAddressAsByteBuffer(address, (int) Math.min(sizeBytes, Integer.MAX_VALUE));
        }

        public void copyFrom(MemorySegment src, long bytes) {
            if (isClosed() || address == 0L || src == null || bytes <= 0L) return;
            long copyLen = Math.min(bytes, sizeBytes);
            MemorySegment.copy(src, 0L, segment, 0L, copyLen);
        }

        public boolean isClosed() { return ((int) VH_CLOSED.getAcquire(this)) != 0; }

        @Override
        public void close() {
            if (VH_CLOSED.compareAndSet(this, 0, 1)) {
                VarHandle.releaseFence();
                Cleaner.Cleanable c = this.cleanable;
                if (c != null) {
                    c.clean();
                }
            }
        }
    }

    private VulkanVramCleaner() {}

    /**
     * Creates an on-heap Ghost Carrier for a Vulkan Buffer and Device Memory.
     */
    public static VulkanBufferCarrier createBufferCarrier(MemorySegment device, long bufferHandle, long memoryHandle, long sizeBytes) {
        return createSuballocatedBufferCarrier(device, bufferHandle, memoryHandle, sizeBytes, null);
    }

    /**
     * Creates a Ghost Carrier for a sub-allocated Vulkan Buffer inside a shared slab.
     * When {@code slabReleaseAction} is non-null, freeing destroys only {@code VkBuffer}
     * and invokes {@code slabReleaseAction} instead of calling {@code vkFreeMemory}.
     */
    public static VulkanBufferCarrier createSuballocatedBufferCarrier(
            MemorySegment device,
            long bufferHandle,
            long memoryHandle,
            long sizeBytes,
            Runnable slabReleaseAction) {
        VulkanBufferCarrier carrier = new VulkanBufferCarrier(device, bufferHandle, memoryHandle, sizeBytes);
        Cleaner.Cleanable cleanable = registerBuffer(carrier, device, bufferHandle, memoryHandle, sizeBytes, slabReleaseAction);
        carrier.setCleanable(cleanable);
        return carrier;
    }

    /**
     * Creates an on-heap Ghost Carrier for a Vulkan Image, ImageView, and Device Memory.
     */
    public static VulkanImageCarrier createImageCarrier(MemorySegment device, long imageHandle, long imageViewHandle, long memoryHandle, long sizeBytes) {
        VulkanImageCarrier carrier = new VulkanImageCarrier(device, imageHandle, imageViewHandle, memoryHandle, sizeBytes);
        Cleaner.Cleanable cleanable = registerImage(carrier, device, imageHandle, imageViewHandle, memoryHandle, sizeBytes);
        carrier.setCleanable(cleanable);
        return carrier;
    }

    /**
     * Creates an on-heap Ghost Carrier for an off-heap native memory block.
     */
    public static OffHeapCarrier allocateOffHeapCarrier(long sizeBytes) {
        long ptr = JZMemoryEngine.mallocRaw(sizeBytes);
        OffHeapCarrier carrier = new OffHeapCarrier(ptr, sizeBytes);
        Cleaner.Cleanable cleanable = registerOffHeap(carrier, ptr, sizeBytes);
        carrier.setCleanable(cleanable);
        return carrier;
    }

    /**
     * Allocates an off-heap {@link MemorySegment} automatically bound to Shenandoah GC {@link Cleaner}.
     */
    public static MemorySegment allocateAutoSegment(long sizeBytes) {
        long ptr = JZMemoryEngine.mallocRaw(sizeBytes);
        MemorySegment seg = MemorySegment.ofAddress(ptr).reinterpret(sizeBytes);
        registerOffHeap(seg, ptr, sizeBytes);
        return seg;
    }

    /**
     * Allocates an off-heap zeroed {@link ByteBuffer} automatically bound to Shenandoah GC {@link Cleaner}.
     */
    public static ByteBuffer allocateAutoByteBuffer(int capacity) {
        long ptr = JZMemoryEngine.callocRaw(1L, Math.max(capacity, 1));
        ByteBuffer buf = JZMemoryEngine.wrapAddressAsByteBuffer(ptr, capacity);
        registerOffHeap(buf, ptr, capacity);
        return buf;
    }

    /**
     * Binds a Vulkan Buffer and its backing Device Memory to the lifecycle of {@code owner}.
     * When {@code owner} is collected by Shenandoah GC, the VRAM and buffer handles are freed
     * through the frame deferred destruction ring.
     */
    public static Cleaner.Cleanable registerBuffer(
            Object owner,
            MemorySegment device,
            long bufferHandle,
            long memoryHandle,
            long sizeBytes) {
        return registerBuffer(owner, device, bufferHandle, memoryHandle, sizeBytes, null);
    }

    public static Cleaner.Cleanable registerBuffer(
            Object owner,
            MemorySegment device,
            long bufferHandle,
            long memoryHandle,
            long sizeBytes,
            Runnable slabReleaseAction) {

        if (owner == null || (bufferHandle == 0L && memoryHandle == 0L)) {
            return () -> {};
        }

        if (slabReleaseAction == null) {
            TOTAL_ALLOCATED_VRAM.addAndGet(sizeBytes);
            checkVramPressure();
        }
        ACTIVE_BUFFERS.incrementAndGet();

        long devAddr = device != null ? device.address() : 0L;
        MemorySegment callbacks = TbbVulkanCallbacks.callbacksSegment();
        long cbAddr = callbacks != null ? callbacks.address() : 0L;

        return VRAM_CLEANER.register(owner, new BufferCleanupAction(devAddr, bufferHandle, memoryHandle, sizeBytes, cbAddr, slabReleaseAction));
    }

    /**
     * Binds a Vulkan Image, ImageView, and Device Memory to the lifecycle of {@code owner}.
     */
    public static Cleaner.Cleanable registerImage(
            Object owner,
            MemorySegment device,
            long imageHandle,
            long imageViewHandle,
            long memoryHandle,
            long sizeBytes) {

        if (owner == null || imageHandle == 0L) {
            return () -> {};
        }

        TOTAL_ALLOCATED_VRAM.addAndGet(sizeBytes);
        ACTIVE_IMAGES.incrementAndGet();
        checkVramPressure();

        long devAddr = device != null ? device.address() : 0L;
        MemorySegment callbacks = TbbVulkanCallbacks.callbacksSegment();
        long cbAddr = callbacks != null ? callbacks.address() : 0L;

        return VRAM_CLEANER.register(owner, new ImageCleanupAction(devAddr, imageHandle, imageViewHandle, memoryHandle, sizeBytes, cbAddr));
    }

    /**
     * Binds a generic native off-heap pointer allocated with {@code tbbmalloc} to {@code owner}.
     * When {@code owner} is swept by Shenandoah GC, {@code scalable_free} is invoked.
     */
    public static Cleaner.Cleanable registerOffHeap(Object owner, long nativeAddress, long sizeBytes) {
        if (owner == null || nativeAddress == 0L) {
            return () -> {};
        }

        TOTAL_OFFHEAP_BYTES.addAndGet(sizeBytes);
        ACTIVE_OFFHEAP_ALLOCATIONS.incrementAndGet();
        checkOffHeapPressure();

        OffHeapCleanupAction action = new OffHeapCleanupAction(nativeAddress, sizeBytes);
        ACTIVE_OFFHEAP_ACTIONS.put(nativeAddress, action);
        return VRAM_CLEANER.register(owner, action);
    }

    /**
     * Explicitly frees an off-heap native address, immediately triggering its Cleaner action
     * to safely deregister it from Shenandoah GC and update atomic tracking.
     *
     * @return true if an active Cleaner registration was found and cleaned; false otherwise
     */
    public static boolean freeOffHeap(long nativeAddress) {
        if (nativeAddress == 0L) return true;
        OffHeapCleanupAction action = ACTIVE_OFFHEAP_ACTIONS.remove(nativeAddress);
        if (action != null) {
            action.run();
            return true;
        }
        return false;
    }

    /**
     * Invalidates an existing off-heap Cleaner registration during reallocation so the old
     * address won't be freed when the previous wrapper object is garbage collected.
     */
    public static void deregisterForRealloc(long oldAddress, long oldSizeBytes) {
        if (oldAddress == 0L) return;
        OffHeapCleanupAction action = ACTIVE_OFFHEAP_ACTIONS.remove(oldAddress);
        if (action != null) {
            action.invalidate();
            TOTAL_OFFHEAP_BYTES.addAndGet(-action.sizeBytes());
            ACTIVE_OFFHEAP_ALLOCATIONS.decrementAndGet();
        }
    }

    /**
     * Binds a SkiaSurface C++ handle and backing Arena to {@code owner}.
     */
    public static Cleaner.Cleanable registerSurface(Object owner, MemorySegment surfaceHandle, Arena arena, long sizeBytes) {
        if (owner == null) return () -> {};

        TOTAL_OFFHEAP_BYTES.addAndGet(sizeBytes);
        ACTIVE_OFFHEAP_ALLOCATIONS.incrementAndGet();
        checkOffHeapPressure();

        long sHandle = (surfaceHandle != null && !surfaceHandle.equals(MemorySegment.NULL)) ? surfaceHandle.address() : 0L;

        return VRAM_CLEANER.register(owner, new SurfaceCleanupAction(sHandle, arena, sizeBytes));
    }

    public static void onVramAllocated(long bytes) {
        if (bytes > 0L) {
            TOTAL_ALLOCATED_VRAM.addAndGet(bytes);
            checkVramPressure();
        }
    }

    public static void onVramFreed(long bytes) {
        if (bytes > 0L) {
            TOTAL_ALLOCATED_VRAM.addAndGet(-bytes);
        }
    }

    public static void onOffHeapAllocated(long bytes) {
        if (bytes > 0L) {
            TOTAL_OFFHEAP_BYTES.addAndGet(bytes);
            checkOffHeapPressure();
        }
    }

    public static void onOffHeapFreed(long bytes) {
        if (bytes > 0L) {
            TOTAL_OFFHEAP_BYTES.addAndGet(-bytes);
        }
    }

    public static void checkVramPressure() {
        long current = TOTAL_ALLOCATED_VRAM.get();
        long usedHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long maxHeap = Runtime.getRuntime().maxMemory();
        boolean heapPressure = maxHeap > 0 && usedHeap > (long) (maxHeap * 0.90);
        if (heapPressure) {
            triggerEmergencyGc("Critical Heap usage (>90%)", usedHeap, (long) (maxHeap * 0.90));
        } else if (current > VRAM_PRESSURE_THRESHOLD_BYTES) {
            triggerEmergencyGc("Critical VRAM usage", current, VRAM_PRESSURE_THRESHOLD_BYTES);
        }
    }

    public static void checkOffHeapPressure() {
        long current = TOTAL_OFFHEAP_BYTES.get();
        long usedHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long maxHeap = Runtime.getRuntime().maxMemory();
        boolean heapPressure = maxHeap > 0 && usedHeap > (long) (maxHeap * 0.90);
        if (heapPressure) {
            triggerEmergencyGc("Critical Heap usage (>90%)", usedHeap, (long) (maxHeap * 0.90));
        } else if (current > OFFHEAP_PRESSURE_THRESHOLD_BYTES) {
            triggerEmergencyGc("Critical off-heap usage", current, OFFHEAP_PRESSURE_THRESHOLD_BYTES);
        }
    }

    private static void triggerEmergencyGc(String reason, long currentBytes, long threshold) {
        long now = System.currentTimeMillis();
        // Option 1 (Primary): Generational Shenandoah sweeps on-heap ghost carriers naturally during young-gen cycles.
        // Option 2 (Fallback): Explicit GC is invoked only as an emergency brake under extreme pressure (>90% heap, >3.5 GB off-heap, >2.5 GB VRAM)
        // throttled to at most once per 30 seconds under -XX:+ExplicitGCInvokesConcurrent.
        long last = (long) VH_LAST_GC_TIME.getOpaque();
        if (now - last > 30_000L) {
            if (VH_LAST_GC_TIME.compareAndSet(last, now)) {
                LOGGER.warn("[VulkanVramCleaner] {} detected ({} MB > {} MB). Emergency GC invoked...",
                        reason, currentBytes / (1024 * 1024), threshold / (1024 * 1024));
                System.gc();
                JZMemoryEngine.trimCaches(true);
            }
        }
    }

    public static long getTotalAllocatedVramBytes() {
        return TOTAL_ALLOCATED_VRAM.get();
    }

    public static long getTotalVramBytes() {
        return TOTAL_ALLOCATED_VRAM.get();
    }

    public static int getActiveBufferCount() {
        return ACTIVE_BUFFERS.get();
    }

    public static int getActiveImageCount() {
        return ACTIVE_IMAGES.get();
    }

    public static long getTotalOffHeapBytes() {
        return TOTAL_OFFHEAP_BYTES.get();
    }

    public static int getActiveOffHeapCount() {
        return ACTIVE_OFFHEAP_ALLOCATIONS.get();
    }

    public static int getActiveOffHeapAllocations() {
        return ACTIVE_OFFHEAP_ALLOCATIONS.get();
    }

    public static Cleaner getCleaner() {
        return VRAM_CLEANER;
    }

    // =========================================================================
    // Static Cleanup Thunks with Frame Deferred Ring Execution
    // =========================================================================

    private record BufferCleanupAction(
            long deviceAddr,
            long bufferHandle,
            long memoryHandle,
            long sizeBytes,
            long callbacksAddr,
            Runnable slabReleaseAction
    ) implements Runnable {
        @Override
        public void run() {
            Runnable nativeDestroy = () -> {
                try {
                    MemorySegment devSeg = deviceAddr != 0L ? MemorySegment.ofAddress(deviceAddr) : MemorySegment.NULL;
                    MemorySegment cbSeg = callbacksAddr != 0L ? MemorySegment.ofAddress(callbacksAddr) : MemorySegment.NULL;

                    if (deviceAddr != 0L && bufferHandle != 0L) {
                        Vulkan.vkDestroyBuffer(devSeg, MemorySegment.ofAddress(bufferHandle), cbSeg);
                    }
                    if (slabReleaseAction != null) {
                        slabReleaseAction.run();
                    } else if (deviceAddr != 0L && memoryHandle != 0L) {
                        Vulkan.vkFreeMemory(devSeg, MemorySegment.ofAddress(memoryHandle), cbSeg);
                    }
                } catch (Throwable t) {
                    NativeAPIEventHandler.warn(NativeAPIEventHandler.NativeAPI.VULKAN,
                            "Automatic buffer cleanup error: " + t.getMessage());
                } finally {
                    if (slabReleaseAction == null) {
                        TOTAL_ALLOCATED_VRAM.addAndGet(-sizeBytes);
                    }
                    ACTIVE_BUFFERS.decrementAndGet();
                }
            };

            try {
                VulkanContext ctx = VulkanContext.getInstance();
                if (ctx.isInitialized()) {
                    ctx.enqueueDeferredDestruction(nativeDestroy);
                } else {
                    nativeDestroy.run();
                }
            } catch (Throwable ignored) {
                nativeDestroy.run();
            }
        }
    }

    private record ImageCleanupAction(
            long deviceAddr,
            long imageHandle,
            long imageViewHandle,
            long memoryHandle,
            long sizeBytes,
            long callbacksAddr
    ) implements Runnable {
        @Override
        public void run() {
            Runnable nativeDestroy = () -> {
                try {
                    MemorySegment devSeg = deviceAddr != 0L ? MemorySegment.ofAddress(deviceAddr) : MemorySegment.NULL;
                    MemorySegment cbSeg = callbacksAddr != 0L ? MemorySegment.ofAddress(callbacksAddr) : MemorySegment.NULL;

                    if (deviceAddr != 0L && imageViewHandle != 0L) {
                        Vulkan.vkDestroyImageView(devSeg, MemorySegment.ofAddress(imageViewHandle), cbSeg);
                    }
                    if (deviceAddr != 0L && imageHandle != 0L) {
                        Vulkan.vkDestroyImage(devSeg, MemorySegment.ofAddress(imageHandle), cbSeg);
                    }
                    if (deviceAddr != 0L && memoryHandle != 0L) {
                        Vulkan.vkFreeMemory(devSeg, MemorySegment.ofAddress(memoryHandle), cbSeg);
                    }
                } catch (Throwable t) {
                    NativeAPIEventHandler.warn(NativeAPIEventHandler.NativeAPI.VULKAN,
                            "Automatic image cleanup error: " + t.getMessage());
                } finally {
                    TOTAL_ALLOCATED_VRAM.addAndGet(-sizeBytes);
                    ACTIVE_IMAGES.decrementAndGet();
                }
            };

            try {
                VulkanContext ctx = VulkanContext.getInstance();
                if (ctx.isInitialized()) {
                    ctx.enqueueDeferredDestruction(nativeDestroy);
                } else {
                    nativeDestroy.run();
                }
            } catch (Throwable ignored) {
                nativeDestroy.run();
            }
        }
    }

    private static final class OffHeapCleanupAction implements Runnable {
        private static final VarHandle VH_NATIVE_ADDRESS;
        static {
            try {
                VH_NATIVE_ADDRESS = MethodHandles.lookup().findVarHandle(OffHeapCleanupAction.class, "nativeAddress", long.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private volatile long nativeAddress;
        private final long sizeBytes;

        OffHeapCleanupAction(long nativeAddress, long sizeBytes) {
            this.nativeAddress = nativeAddress;
            this.sizeBytes = sizeBytes;
        }

        void invalidate() {
            VH_NATIVE_ADDRESS.setOpaque(this, 0L);
            VarHandle.releaseFence();
        }

        long sizeBytes() {
            return sizeBytes;
        }

        @Override
        public void run() {
            long addr = (long) VH_NATIVE_ADDRESS.getAndSet(this, 0L);
            if (addr != 0L) {
                VarHandle.fullFence();
                ACTIVE_OFFHEAP_ACTIONS.remove(addr, this);
                try {
                    JZMemoryEngine.freeAddress(addr);
                } catch (Throwable t) {
                    LOGGER.warn("[VulkanVramCleaner] Error releasing off-heap native address 0x{}: {}",
                            Long.toHexString(addr), t.getMessage());
                } finally {
                    TOTAL_OFFHEAP_BYTES.addAndGet(-sizeBytes);
                    ACTIVE_OFFHEAP_ALLOCATIONS.decrementAndGet();
                }
            }
        }
    }

    private record SurfaceCleanupAction(long surfaceHandleAddr, Arena arena, long sizeBytes) implements Runnable {
        @Override
        public void run() {
            try {
                if (surfaceHandleAddr != 0L) {
                    net.chiretallyn.skia.Skia.SkRefCntBase_unref(MemorySegment.ofAddress(surfaceHandleAddr));
                }
                if (arena != null) {
                    arena.close();
                }
            } catch (Throwable t) {
                LOGGER.warn("[VulkanVramCleaner] Error releasing SkiaSurface: {}", t.getMessage());
            } finally {
                TOTAL_OFFHEAP_BYTES.addAndGet(-sizeBytes);
                ACTIVE_OFFHEAP_ALLOCATIONS.decrementAndGet();
            }
        }
    }
}
