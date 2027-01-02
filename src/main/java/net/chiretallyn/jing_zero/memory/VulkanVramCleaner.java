package net.chiretallyn.jing_zero.memory;

import com.sun.management.GarbageCollectionNotificationInfo;
import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.management.NotificationEmitter;
import javax.management.NotificationListener;
import javax.management.openmbean.CompositeData;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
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
        Thread thread = new Thread(() -> {
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForBackground();
            runnable.run();
        }, "JZ-ShenandoahVramCleaner");
        thread.setPriority(Thread.NORM_PRIORITY - 2);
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

    // Dynamic Hardware-Adaptive Aggressive VRAM & Off-Heap Budgets
    // Defaults apply only before Vulkan detects physical DEVICE_LOCAL VRAM (e.g., headless unit tests).
    private static final long DEFAULT_VRAM_PRESSURE_THRESHOLD_BYTES = (long) (2.5 * 1024 * 1024 * 1024); // 2.5 GB fallback
    private static final long DEFAULT_OFFHEAP_PRESSURE_THRESHOLD_BYTES = (long) (3.5 * 1024 * 1024 * 1024); // 3.5 GB fallback
    private static volatile long detectedDedicatedVramBytes = 0L;
    private static volatile long detectedSharedSystemBytes = 0L;
    private static volatile long targetAggressiveVramBudgetBytes = (long) (2.0 * 1024 * 1024 * 1024);
    private static volatile long vramPressureThresholdBytes = DEFAULT_VRAM_PRESSURE_THRESHOLD_BYTES;
    private static volatile long offHeapPressureThresholdBytes = DEFAULT_OFFHEAP_PRESSURE_THRESHOLD_BYTES;
    @SuppressWarnings("FieldMayBeFinal") // Mutated atomically via VH_LAST_GC_TIME VarHandle
    private static volatile long lastGcSuggestionTime = 0L;
    private static final VarHandle VH_LAST_GC_TIME;
    // Active Shenandoah GC Cycle Notification Hook (GarbageCollectionNotificationInfo -> TBBMALLOC_CLEAN_ALL_BUFFERS + pending VRAM/Arena drain)
    private static final ConcurrentLinkedQueue<Runnable> PENDING_GC_CYCLE_CLEANUPS = new ConcurrentLinkedQueue<>();
    private static final AtomicLong GC_CYCLE_COUNT = new AtomicLong(0L);
    private static final AtomicLong SHENANDOAH_GC_CYCLE_COUNT = new AtomicLong(0L);
    private static final AtomicLong TBB_BUFFER_CLEAN_INVOCATIONS = new AtomicLong(0L);
    private static final AtomicLong GC_CYCLE_CLEANUPS_EXECUTED = new AtomicLong(0L);
    private static final AtomicLong LAST_TBB_CLEAN_NS = new AtomicLong(0L);
    private static final long MIN_TBB_CLEAN_INTERVAL_NS = 250_000_000L; // 250 ms throttle for rapid young-gen cycles
    private static volatile boolean gcNotificationListenerInstalled = false;
    private static volatile boolean shenandoahGcDetected = false;

    static {
        try {
            VH_LAST_GC_TIME = MethodHandles.lookup().findStaticVarHandle(VulkanVramCleaner.class, "lastGcSuggestionTime", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
        installGcCycleNotificationHook();
    }

    /**
     * Attaches a {@link GarbageCollectionNotificationInfo} listener to all active JVM
     * {@link GarbageCollectorMXBean} emitters (specifically tracking Generational Shenandoah GC cycles).
     * <p>
     * On each completed GC cycle, triggers {@code TBBMALLOC_CLEAN_ALL_BUFFERS} via
     * {@link JZMemoryEngine#trimCaches(boolean)} and drains any pending off-heap {@link Arena} or
     * deferred VRAM cleanup tasks without blocking GC or render threads.
     */
    private static void installGcCycleNotificationHook() {
        try {
            int attached = 0;
            boolean hasShenandoah = false;
            NotificationListener listener = (notification, handback) -> {
                if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(notification.getType())) {
                    return;
                }
                if (!(notification.getUserData() instanceof CompositeData cd)) {
                    return;
                }
                try {
                    GarbageCollectionNotificationInfo info = GarbageCollectionNotificationInfo.from(cd);
                    onGarbageCollectionCycleCompleted(info.getGcName(), info.getGcAction());
                } catch (Throwable t) {
                    LOGGER.debug("[VulkanVramCleaner] GC notification handling skipped: {}", t.getMessage());
                }
            };
            for (GarbageCollectorMXBean gcBean : ManagementFactory.getGarbageCollectorMXBeans()) {
                String name = gcBean.getName();
                if (name != null && name.toLowerCase(Locale.ROOT).contains("shenandoah")) {
                    hasShenandoah = true;
                }
                if (gcBean instanceof NotificationEmitter emitter) {
                    emitter.addNotificationListener(listener, null, null);
                    attached++;
                }
            }
            shenandoahGcDetected = hasShenandoah;
            gcNotificationListenerInstalled = attached > 0;
            if (gcNotificationListenerInstalled) {
                LOGGER.info("[VulkanVramCleaner] Active GC cycle notification hook installed ({} MXBean emitter(s), Shenandoah={}).",
                        attached, shenandoahGcDetected);
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanVramCleaner] Could not install GarbageCollectionNotificationInfo hook: {}", t.getMessage());
        }
    }

    /**
     * Executed upon each {@link GarbageCollectionNotificationInfo} cycle completion.
     * Flushes pending GC-cycle VRAM/Arena cleanup tasks and invokes {@code TBBMALLOC_CLEAN_ALL_BUFFERS}
     * ({@link TbbAllocator#cleanAllBuffers()}) on old/global/major cycles or when the trim interval elapses.
     */
    static void onGarbageCollectionCycleCompleted(String gcName, String gcAction) {
        GC_CYCLE_COUNT.incrementAndGet();
        String lowerName = gcName != null ? gcName.toLowerCase(Locale.ROOT) : "";
        String lowerAction = gcAction != null ? gcAction.toLowerCase(Locale.ROOT) : "";
        boolean isShenandoah = lowerName.contains("shenandoah");
        if (isShenandoah) {
            SHENANDOAH_GC_CYCLE_COUNT.incrementAndGet();
        }

        // 1. Drain any pending GC-cycle Arena / deferred VRAM cleanup hooks immediately
        drainPendingGcCycleCleanups();

        // 2. Invoke TBBMALLOC_CLEAN_ALL_BUFFERS on major/global/full cycles or at most every 250 ms
        boolean isMajorOrFull = lowerAction.contains("major") || lowerAction.contains("full")
                || lowerName.contains("global") || lowerName.contains("old") || lowerName.contains("cycles");
        long nowNs = System.nanoTime();
        long prevNs = LAST_TBB_CLEAN_NS.get();
        if (isMajorOrFull || (nowNs - prevNs) >= MIN_TBB_CLEAN_INTERVAL_NS) {
            if (LAST_TBB_CLEAN_NS.compareAndSet(prevNs, nowNs)) {
                try {
                    if (JZMemoryEngine.isInitialized() || TbbAllocator.isAvailable()) {
                        TbbAllocator.cleanAllBuffers(); // TBBMALLOC_CLEAN_ALL_BUFFERS
                        TBB_BUFFER_CLEAN_INVOCATIONS.incrementAndGet();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * Enqueues an off-heap {@link Arena} or deferred VRAM cleanup callback to be drained automatically
     * on the next active Shenandoah / JVM GC cycle (and can also be drained explicitly via {@link #drainPendingGcCycleCleanups()}).
     */
    public static void enqueuePendingGcCycleCleanup(Runnable cleanupTask) {
        if (cleanupTask != null) {
            PENDING_GC_CYCLE_CLEANUPS.offer(cleanupTask);
        }
    }

    /**
     * Enqueues a shared/auto off-heap {@link Arena} for automatic closure on the next active GC cycle.
     */
    public static void enqueuePendingArenaCleanup(Arena arena) {
        if (arena != null) {
            enqueuePendingGcCycleCleanup(() -> {
                try {
                    arena.close();
                } catch (Throwable ignored) {
                }
            });
        }
    }

    /**
     * Drains all queued GC-cycle cleanup callbacks safely.
     *
     * @return Number of pending cleanup callbacks executed.
     */
    public static int drainPendingGcCycleCleanups() {
        int count = 0;
        Runnable task;
        while ((task = PENDING_GC_CYCLE_CLEANUPS.poll()) != null) {
            try {
                task.run();
            } catch (Throwable t) {
                LOGGER.debug("[VulkanVramCleaner] Pending GC-cycle cleanup error: {}", t.getMessage());
            }
            GC_CYCLE_CLEANUPS_EXECUTED.incrementAndGet();
            count++;
        }
        return count;
    }

    public static boolean isShenandoahGcListenerInstalled() {
        return gcNotificationListenerInstalled;
    }

    public static boolean isShenandoahGcActive() {
        return shenandoahGcDetected;
    }

    public static long getGcCycleCount() {
        return GC_CYCLE_COUNT.get();
    }

    public static long getShenandoahGcCycleCount() {
        return SHENANDOAH_GC_CYCLE_COUNT.get();
    }

    public static long getTbbBufferCleanInvocations() {
        return TBB_BUFFER_CLEAN_INVOCATIONS.get();
    }

    public static long getGcCycleCleanupsExecuted() {
        return GC_CYCLE_CLEANUPS_EXECUTED.get();
    }

    public static int getPendingGcCycleCleanupCount() {
        return PENDING_GC_CYCLE_CLEANUPS.size();
    }

    // Active Vulkan VkDevice address guard (prevents post-shutdown GC Cleaner use-after-free on destroyed VkDevice)
    private static final AtomicLong ACTIVE_VK_DEVICE_ADDR = new AtomicLong(0L);

    public static void setActiveVulkanDevice(long deviceAddr) {
        ACTIVE_VK_DEVICE_ADDR.set(deviceAddr);
    }

    public static long getActiveVulkanDevice() {
        return ACTIVE_VK_DEVICE_ADDR.get();
    }

    private static void safeSubNonNegative(AtomicLong counter, long delta) {
        if (delta <= 0L) return;
        counter.getAndUpdate(cur -> Math.max(0L, cur - delta));
    }

    private static void safeDecNonNegative(AtomicInteger counter) {
        counter.getAndUpdate(cur -> Math.max(0, cur - 1));
    }

    // Active off-heap Cleaner cleanup actions mapped by native address
    private static final java.util.concurrent.ConcurrentHashMap<Long, OffHeapCleanupAction> ACTIVE_OFFHEAP_ACTIONS = new java.util.concurrent.ConcurrentHashMap<>();

    // =========================================================================
    // On-Heap Ghost Carrier Classes
    // =========================================================================

    /**
     * Creates a Ghost Carrier backed directly by Vulkan Memory Allocator ({@code vmaCreateBuffer}).
     * On cleanup, invokes {@code vmaDestroyAction} (which calls {@code vmaDestroyBuffer}) instead of
     * double-calling {@code vkDestroyBuffer}.
     */
    public static VulkanBufferCarrier createVmaBufferCarrier(
            MemorySegment device,
            long bufferHandle,
            long memoryHandle,
            long sizeBytes,
            Runnable vmaDestroyAction) {
        return createVmaBufferCarrier(device, bufferHandle, memoryHandle, 0L, 0L, sizeBytes, vmaDestroyAction);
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
        @SuppressWarnings("FieldMayBeFinal") // Mutated atomically via VH_CLOSED VarHandle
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
        @SuppressWarnings("FieldMayBeFinal") // Mutated atomically via VH_CLOSED VarHandle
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
        Cleaner.Cleanable cleanable = registerBuffer(carrier, device, bufferHandle, memoryHandle, sizeBytes, slabReleaseAction, false);
        carrier.setCleanable(cleanable);
        return carrier;
    }

    public static VulkanBufferCarrier createVmaBufferCarrier(
            MemorySegment device,
            long bufferHandle,
            long memoryHandle,
            long memoryOffset,
            long mappedAddress,
            long sizeBytes,
            Runnable vmaDestroyAction) {
        VulkanBufferCarrier carrier = new VulkanBufferCarrier(
                device, bufferHandle, memoryHandle, memoryOffset, mappedAddress, mappedAddress != 0L, sizeBytes);
        Cleaner.Cleanable cleanable = registerBuffer(carrier, device, bufferHandle, memoryHandle, sizeBytes, vmaDestroyAction, true);
        carrier.setCleanable(cleanable);
        return carrier;
    }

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
        private final long memoryOffset;
        private final long mappedAddress;
        private final boolean vmaMapped;
        private final long sizeBytes;
        @SuppressWarnings("FieldMayBeFinal") // Mutated atomically via VH_CLOSED VarHandle
        private volatile int closed = 0;
        private volatile Cleaner.Cleanable cleanable;

        VulkanBufferCarrier(MemorySegment device, long bufferHandle, long memoryHandle, long sizeBytes) {
            this(device, bufferHandle, memoryHandle, 0L, 0L, false, sizeBytes);
        }

        VulkanBufferCarrier(MemorySegment device, long bufferHandle, long memoryHandle,
                            long memoryOffset, long mappedAddress, boolean vmaMapped, long sizeBytes) {
            this.device = device;
            this.bufferHandle = bufferHandle;
            this.memoryHandle = memoryHandle;
            this.memoryOffset = memoryOffset;
            this.mappedAddress = mappedAddress;
            this.vmaMapped = vmaMapped;
            this.sizeBytes = sizeBytes;
        }

        void setCleanable(Cleaner.Cleanable cleanable) {
            this.cleanable = cleanable;
        }

        public MemorySegment device() { return device; }
        public long bufferHandle() { return bufferHandle; }
        public long memoryHandle() { return memoryHandle; }

        public long memoryOffset() {
            return memoryOffset;
        }

        public long mappedAddress() {
            return mappedAddress;
        }

        public boolean isVmaMapped() {
            return vmaMapped;
        }
        public MemorySegment buffer() { return MemorySegment.ofAddress(bufferHandle); }
        public MemorySegment memory() { return MemorySegment.ofAddress(memoryHandle); }
        public long sizeBytes() { return sizeBytes; }

        /**
         * Returns a CPU-writable {@link MemorySegment} for this buffer.
         * For VMA-suballocated {@code MAPPED_BIT} buffers, returns VMA's persistent {@code pMappedData}
         * pointer directly (zero {@code vkMapMemory} call and safe for shared VMA memory blocks).
         * Falls back to {@code vkMapMemory} at {@code memoryOffset} for non-VMA carriers.
         */
        public MemorySegment mapPersistent(MemorySegment dev, long bytes, Arena arena) {
            if (isClosed() || bytes <= 0L) return MemorySegment.NULL;
            long mapLen = Math.min(bytes, sizeBytes);
            if (mappedAddress != 0L) {
                return MemorySegment.ofAddress(mappedAddress).reinterpret(mapLen);
            }
            if (dev == null || dev.equals(MemorySegment.NULL) || memoryHandle == 0L) {
                return MemorySegment.NULL;
            }
            MemorySegment pData = arena.allocate(Vulkan.C_POINTER);
            int res = net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.mapMemory(
                    dev.address(), memoryHandle, memoryOffset, mapLen, 0, pData.address());
            if (res != Vulkan.VK_SUCCESS()) {
                return MemorySegment.NULL;
            }
            long addr = pData.get(ValueLayout.JAVA_LONG, 0);
            return (addr != 0L) ? MemorySegment.ofAddress(addr).reinterpret(mapLen) : MemorySegment.NULL;
        }

        /**
         * Unmaps this buffer if and only if it was explicitly mapped via {@code vkMapMemory}
         * (no-op for VMA persistently-mapped sub-allocations so shared VMA blocks are never unmapped).
         */
        public void unmapIfNeeded(MemorySegment dev) {
            if (vmaMapped || mappedAddress != 0L) {
                return;
            }
            if (dev != null && !dev.equals(MemorySegment.NULL) && memoryHandle != 0L) {
                net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.unmapMemory(dev.address(), memoryHandle);
            }
        }

        public void copyFrom(MemorySegment src, long bytes) {
            if (isClosed() || src == null || bytes <= 0L) return;
            long copyLen = Math.min(bytes, sizeBytes);
            if (mappedAddress != 0L) {
                MemorySegment mappedSeg = MemorySegment.ofAddress(mappedAddress).reinterpret(copyLen);
                MemorySegment.copy(src, 0L, mappedSeg, 0L, copyLen);
                return;
            }
            if (device == null || device.equals(MemorySegment.NULL) || memoryHandle == 0L) return;
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment ppData = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkMapMemory(device, MemorySegment.ofAddress(memoryHandle), memoryOffset, copyLen, 0, ppData);
                if (res == Vulkan.VK_SUCCESS()) {
                    long addr = ppData.get(ValueLayout.JAVA_LONG, 0);
                    MemorySegment mappedSeg = MemorySegment.ofAddress(addr).reinterpret(copyLen);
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
     * Creates an on-heap Ghost Carrier for a Vulkan Image, ImageView, and Device Memory.
     */
    public static VulkanImageCarrier createImageCarrier(MemorySegment device, long imageHandle, long imageViewHandle, long memoryHandle, long sizeBytes) {
        VulkanImageCarrier carrier = new VulkanImageCarrier(device, imageHandle, imageViewHandle, memoryHandle, sizeBytes);
        Cleaner.Cleanable cleanable = registerImage(carrier, device, imageHandle, imageViewHandle, memoryHandle, sizeBytes, null);
        carrier.setCleanable(cleanable);
        return carrier;
    }

    /**
     * Creates a Ghost Carrier for a VMA-allocated {@code VkImage} + {@code VkImageView}.
     */
    public static VulkanImageCarrier createVmaImageCarrier(
            MemorySegment device,
            long imageHandle,
            long imageViewHandle,
            long memoryHandle,
            long sizeBytes,
            Runnable vmaDestroyImageAction) {
        VulkanImageCarrier carrier = new VulkanImageCarrier(device, imageHandle, imageViewHandle, memoryHandle, sizeBytes);
        Cleaner.Cleanable cleanable = registerImage(carrier, device, imageHandle, imageViewHandle, memoryHandle, sizeBytes, vmaDestroyImageAction);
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
        return registerBuffer(owner, device, bufferHandle, memoryHandle, sizeBytes, slabReleaseAction, false);
    }

    private static Cleaner.Cleanable registerBuffer(
            Object owner,
            MemorySegment device,
            long bufferHandle,
            long memoryHandle,
            long sizeBytes,
            Runnable customReleaseAction,
            boolean customDestroysBuffer) {

        if (owner == null || (bufferHandle == 0L && memoryHandle == 0L)) {
            return () -> {};
        }

        if (customReleaseAction == null || customDestroysBuffer) {
            TOTAL_ALLOCATED_VRAM.addAndGet(sizeBytes);
            checkVramPressure();
        }
        ACTIVE_BUFFERS.incrementAndGet();

        long devAddr = device != null ? device.address() : 0L;
        MemorySegment callbacks = TbbVulkanCallbacks.callbacksSegment();
        long cbAddr = callbacks != null ? callbacks.address() : 0L;

        return VRAM_CLEANER.register(owner, new BufferCleanupAction(devAddr, bufferHandle, memoryHandle, sizeBytes, cbAddr, customReleaseAction, customDestroysBuffer));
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
        return registerImage(owner, device, imageHandle, imageViewHandle, memoryHandle, sizeBytes, null);
    }

    private static Cleaner.Cleanable registerImage(
            Object owner,
            MemorySegment device,
            long imageHandle,
            long imageViewHandle,
            long memoryHandle,
            long sizeBytes,
            Runnable customDestroyImageAction) {

        if (owner == null || imageHandle == 0L) {
            return () -> {};
        }

        TOTAL_ALLOCATED_VRAM.addAndGet(sizeBytes);
        ACTIVE_IMAGES.incrementAndGet();
        checkVramPressure();

        long devAddr = device != null ? device.address() : 0L;
        MemorySegment callbacks = TbbVulkanCallbacks.callbacksSegment();
        long cbAddr = callbacks != null ? callbacks.address() : 0L;

        return VRAM_CLEANER.register(owner, new ImageCleanupAction(devAddr, imageHandle, imageViewHandle, memoryHandle, sizeBytes, cbAddr, customDestroyImageAction));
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
        if (action != null && action.invalidate()) {
            safeSubNonNegative(TOTAL_OFFHEAP_BYTES, action.sizeBytes());
            safeDecNonNegative(ACTIVE_OFFHEAP_ALLOCATIONS);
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
            safeSubNonNegative(TOTAL_ALLOCATED_VRAM, bytes);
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
            safeSubNonNegative(TOTAL_OFFHEAP_BYTES, bytes);
        }
    }

    public static void checkVramPressure() {
        long current = TOTAL_ALLOCATED_VRAM.get();
        long usedHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long maxHeap = Runtime.getRuntime().maxMemory();
        boolean heapPressure = maxHeap > 0 && usedHeap > (long) (maxHeap * 0.90);
        long vramThreshold = vramPressureThresholdBytes;
        if (heapPressure) {
            triggerEmergencyGc("Critical Heap usage (>90%)", usedHeap, (long) (maxHeap * 0.90));
        } else if (current > vramThreshold) {
            triggerEmergencyGc("Critical VRAM usage", current, vramThreshold);
        }
    }

    // Adaptive off-heap / DirectBuffer / VMA backpressure eviction hooks (ChunkSurfaceTile, Ktx2Staging, PrimitiveSlabPool)
    private static final java.util.concurrent.ConcurrentHashMap<String, Runnable> BACKPRESSURE_EVICTORS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final AtomicLong BACKPRESSURE_TRIGGERS = new AtomicLong(0L);
    private static final AtomicLong LAST_BACKPRESSURE_NS = new AtomicLong(0L);
    private static final long MIN_BACKPRESSURE_INTERVAL_NS = 500_000_000L;

    public static void checkOffHeapPressure() {
        long current = TOTAL_OFFHEAP_BYTES.get();
        long usedHeap = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        long maxHeap = Runtime.getRuntime().maxMemory();
        boolean heapPressure = maxHeap > 0 && usedHeap > (long) (maxHeap * 0.90);
        long offHeapThreshold = offHeapPressureThresholdBytes;
        if (heapPressure) {
            triggerEmergencyGc("Critical Heap usage (>90%)", usedHeap, (long) (maxHeap * 0.90));
        } else if (current > offHeapThreshold) {
            triggerAdaptiveBackpressure("Off-heap pressure (" + (current / (1024L * 1024L)) + " MB)");
            triggerEmergencyGc("Critical off-heap usage", current, offHeapThreshold);
        }
    }

    public static void registerBackpressureEvictionHook(String name, Runnable evictor) {
        if (name != null && !name.isBlank() && evictor != null) {
            BACKPRESSURE_EVICTORS.put(name, evictor);
        }
    }

    public static void unregisterBackpressureEvictionHook(String name) {
        if (name != null) {
            BACKPRESSURE_EVICTORS.remove(name);
        }
    }

    public static long getBackpressureTriggerCount() {
        return BACKPRESSURE_TRIGGERS.get();
    }

    public static long getDirectBufferUsedBytes() {
        long direct = 0L;
        try {
            for (var pool : ManagementFactory.getPlatformMXBeans(java.lang.management.BufferPoolMXBean.class)) {
                if ("direct".equalsIgnoreCase(pool.getName())) {
                    direct += Math.max(0L, pool.getMemoryUsed());
                }
            }
        } catch (Throwable ignored) {
        }
        return direct;
    }

    public static long getCombinedOffHeapPressureBytes() {
        return TOTAL_OFFHEAP_BYTES.get() + TbbArena.TbbSlabArena.getActiveSlabBytes() + getDirectBufferUsedBytes();
    }

    /**
     * Periodically evaluates combined off-heap (TBB + Slab + DirectBuffer) and Vulkan VMA pressure.
     * When above soft threshold, runs registered backpressure eviction hooks and trims TBB caches.
     */
    public static boolean evaluateAdaptiveBackpressure() {
        long combinedOffHeap = getCombinedOffHeapPressureBytes();
        long offSoft = (long) (offHeapPressureThresholdBytes * 0.85);
        long vramUsed = TOTAL_ALLOCATED_VRAM.get();
        long vramSoft = (long) (vramPressureThresholdBytes * 0.88);
        if (combinedOffHeap >= offSoft) {
            return triggerAdaptiveBackpressure("Combined Off-Heap " + (combinedOffHeap / (1024L * 1024L))
                    + " MB >= " + (offSoft / (1024L * 1024L)) + " MB");
        }
        if (vramUsed >= vramSoft) {
            return triggerAdaptiveBackpressure("VRAM " + (vramUsed / (1024L * 1024L))
                    + " MB >= " + (vramSoft / (1024L * 1024L)) + " MB");
        }
        return false;
    }

    public static boolean triggerAdaptiveBackpressure(String reason) {
        long now = System.nanoTime();
        long prev = LAST_BACKPRESSURE_NS.get();
        if (now - prev < MIN_BACKPRESSURE_INTERVAL_NS) {
            return false;
        }
        if (!LAST_BACKPRESSURE_NS.compareAndSet(prev, now)) {
            return false;
        }
        BACKPRESSURE_TRIGGERS.incrementAndGet();
        LOGGER.debug("[VulkanVramCleaner] Adaptive backpressure triggered ({}); running {} eviction hook(s).",
                reason, BACKPRESSURE_EVICTORS.size());
        for (var entry : BACKPRESSURE_EVICTORS.entrySet()) {
            try {
                entry.getValue().run();
            } catch (Throwable t) {
                LOGGER.debug("[VulkanVramCleaner] Eviction hook '{}' error: {}", entry.getKey(), t.getMessage());
            }
        }
        try {
            JZMemoryEngine.trimCaches(true);
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static long parsePositiveLongProp(String key, long fallback) {
        String v = System.getProperty(key);
        if (v == null || v.isBlank()) return fallback;
        try {
            long parsed = Long.parseLong(v.trim());
            return parsed > 0L ? parsed : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /**
     * Dynamically scales JingZero's aggressive VRAM utilization budget, emergency pressure brakes,
     * and subsystem pool sizes directly from the active GPU's physical {@code DEVICE_LOCAL} heap.
     */
    public static void configureHardwareVramBudget(long dedicatedLocalBytes, long sharedSystemBytes) {
        if (dedicatedLocalBytes <= 0L) {
            detectedDedicatedVramBytes = 0L;
            detectedSharedSystemBytes = Math.max(0L, sharedSystemBytes);
            targetAggressiveVramBudgetBytes = (long) (2.0 * 1024 * 1024 * 1024);
            vramPressureThresholdBytes = DEFAULT_VRAM_PRESSURE_THRESHOLD_BYTES;
            offHeapPressureThresholdBytes = DEFAULT_OFFHEAP_PRESSURE_THRESHOLD_BYTES;
            return;
        }
        detectedDedicatedVramBytes = dedicatedLocalBytes;
        detectedSharedSystemBytes = Math.max(0L, sharedSystemBytes);

        // Reserve safe OS/DWM/driver headroom while targeting aggressive 85% active / 90% emergency brake
        long safetyReserve = dedicatedLocalBytes >= (16L * 1024L * 1024L * 1024L)
                ? (1024L * 1024L * 1024L)
                : (dedicatedLocalBytes >= (8L * 1024L * 1024L * 1024L) ? (768L * 1024L * 1024L) : (512L * 1024L * 1024L));
        long maxSafe = Math.max(DEFAULT_VRAM_PRESSURE_THRESHOLD_BYTES, dedicatedLocalBytes - safetyReserve);
        long aggressive85 = (long) (dedicatedLocalBytes * 0.85);
        long emergency90 = (long) (dedicatedLocalBytes * 0.90);

        targetAggressiveVramBudgetBytes = Math.max(2L * 1024L * 1024L * 1024L, Math.min(aggressive85, maxSafe));
        vramPressureThresholdBytes = Math.max(DEFAULT_VRAM_PRESSURE_THRESHOLD_BYTES, Math.min(emergency90, maxSafe));

        // Honor explicit user -Djz.mem.vmaBudgetMb=<N> override while preserving dynamic growth safety
        long userVmaBudgetMb = parsePositiveLongProp("jz.mem.vmaBudgetMb", 0L);
        if (userVmaBudgetMb > 0L) {
            long userBytes = Math.max(512L * 1024L * 1024L, userVmaBudgetMb * 1024L * 1024L);
            targetAggressiveVramBudgetBytes = Math.min(userBytes, maxSafe);
            vramPressureThresholdBytes = Math.min((long) (userBytes * 1.05), maxSafe);
        }

        if (sharedSystemBytes > 0L) {
            long dynamicOffHeap = (long) (sharedSystemBytes * 0.55);
            offHeapPressureThresholdBytes = Math.max(DEFAULT_OFFHEAP_PRESSURE_THRESHOLD_BYTES,
                    Math.min(16L * 1024L * 1024L * 1024L, dynamicOffHeap));
        } else {
            offHeapPressureThresholdBytes = DEFAULT_OFFHEAP_PRESSURE_THRESHOLD_BYTES;
        }
        long userTbbSoftMb = parsePositiveLongProp("jz.mem.tbbSoftLimitMb", 0L);
        if (userTbbSoftMb > 0L) {
            offHeapPressureThresholdBytes = Math.max(512L * 1024L * 1024L, userTbbSoftMb * 1024L * 1024L);
        }

        LOGGER.info("[VulkanVramCleaner] Dynamic Aggressive VRAM Profile armed | Detected={} MB | Target85={} MB | EmergencyBrake={} MB | VMA/Slab={} MB | DMA Ring={} MB | Skia Ganesh Cache={} MB",
                dedicatedLocalBytes / (1024L * 1024L),
                targetAggressiveVramBudgetBytes / (1024L * 1024L),
                vramPressureThresholdBytes / (1024L * 1024L),
                computeDynamicSlabBytes() / (1024L * 1024L),
                computeDynamicDmaRingBytes() / (1024L * 1024L),
                computeDynamicSkiaGaneshCacheBytes() / (1024L * 1024L));
    }

    public static long getDetectedDedicatedVramBytes() {
        return detectedDedicatedVramBytes;
    }

    public static long getTargetAggressiveVramBudgetBytes() {
        return targetAggressiveVramBudgetBytes;
    }

    public static long getVramPressureThresholdBytes() {
        return vramPressureThresholdBytes;
    }

    public static long getOffHeapPressureThresholdBytes() {
        return offHeapPressureThresholdBytes;
    }

    /**
     * Returns true while allocated VRAM is safely below the aggressive 85% budget so pools keep
     * slabs/textures warm and resident instead of eagerly calling {@code vkFreeMemory}.
     */
    public static boolean shouldRetainWarmVramPool() {
        return TOTAL_ALLOCATED_VRAM.get() < targetAggressiveVramBudgetBytes;
    }

    public static long computeDynamicVmaBlockBytes() {
        long vram = detectedDedicatedVramBytes;
        if (vram >= 20L * 1024L * 1024L * 1024L) return 128L * 1024L * 1024L;
        return 64L * 1024L * 1024L;
    }

    public static long computeDynamicSlabBytes() {
        return computeDynamicVmaBlockBytes();
    }

    public static long computeDynamicDmaRingBytes() {
        long vram = detectedDedicatedVramBytes;
        if (vram >= 20L * 1024L * 1024L * 1024L) return 128L * 1024L * 1024L;
        return 64L * 1024L * 1024L;
    }

    public static long computeDynamicDrawBridgeVertexBytes() {
        long vram = detectedDedicatedVramBytes;
        if (vram >= 20L * 1024L * 1024L * 1024L) return 64L * 1024L * 1024L;
        return 32L * 1024L * 1024L;
    }

    public static long computeDynamicDrawBridgeIndexBytes() {
        long vram = detectedDedicatedVramBytes;
        if (vram >= 20L * 1024L * 1024L * 1024L) return 16L * 1024L * 1024L;
        return 8L * 1024L * 1024L;
    }

    public static long computeDynamicSkiaGaneshCacheBytes() {
        long vram = detectedDedicatedVramBytes;
        if (vram <= 0L) return 192L * 1024L * 1024L;
        long target = (long) (vram * 0.025); // 2.5% of VRAM (~256-300 MB on 12 GB GPU — plenty for 2D UI without starving HWRT/BLAS)
        return Math.max(192L * 1024L * 1024L, Math.min(512L * 1024L * 1024L, target));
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

    private static final class BufferCleanupAction implements Runnable {
        private final long deviceAddr;
        private final long bufferHandle;
        private final long memoryHandle;
        private final long sizeBytes;
        private final long callbacksAddr;
        private final Runnable slabReleaseAction;
        private final boolean customDestroysBuffer;
        private final AtomicBoolean executed = new AtomicBoolean(false);

        BufferCleanupAction(
                long deviceAddr,
                long bufferHandle,
                long memoryHandle,
                long sizeBytes,
                long callbacksAddr,
                Runnable slabReleaseAction,
                boolean customDestroysBuffer) {
            this.deviceAddr = deviceAddr;
            this.bufferHandle = bufferHandle;
            this.memoryHandle = memoryHandle;
            this.sizeBytes = sizeBytes;
            this.callbacksAddr = callbacksAddr;
            this.slabReleaseAction = slabReleaseAction;
            this.customDestroysBuffer = customDestroysBuffer;
        }

        @Override
        public void run() {
            if (!executed.compareAndSet(false, true)) {
                return;
            }
            Runnable nativeDestroy = () -> {
                try {
                    boolean deviceAlive = (deviceAddr != 0L && ACTIVE_VK_DEVICE_ADDR.get() == deviceAddr);
                    if (deviceAlive) {
                        MemorySegment devSeg = MemorySegment.ofAddress(deviceAddr);
                        MemorySegment cbSeg = callbacksAddr != 0L ? MemorySegment.ofAddress(callbacksAddr) : MemorySegment.NULL;
                        if (customDestroysBuffer && slabReleaseAction != null) {
                            slabReleaseAction.run();
                        } else {
                            if (bufferHandle != 0L) {
                                Vulkan.vkDestroyBuffer(devSeg, MemorySegment.ofAddress(bufferHandle), cbSeg);
                            }
                            if (slabReleaseAction != null) {
                                slabReleaseAction.run();
                            } else if (memoryHandle != 0L) {
                                Vulkan.vkFreeMemory(devSeg, MemorySegment.ofAddress(memoryHandle), cbSeg);
                            }
                        }
                    } else if (deviceAddr == 0L && slabReleaseAction != null) {
                        // Headless/unit-test carrier with synthetic custom release hook
                        slabReleaseAction.run();
                    }
                } catch (Throwable t) {
                    NativeAPIEventHandler.warn(NativeAPIEventHandler.NativeAPI.VULKAN,
                            "Automatic buffer cleanup error: " + t.getMessage());
                } finally {
                    if (slabReleaseAction == null || customDestroysBuffer) {
                        safeSubNonNegative(TOTAL_ALLOCATED_VRAM, sizeBytes);
                    }
                    safeDecNonNegative(ACTIVE_BUFFERS);
                }
            };

            try {
                VulkanContext ctx = VulkanContext.getInstance();
                if (ctx.isInitialized() && deviceAddr != 0L && ACTIVE_VK_DEVICE_ADDR.get() == deviceAddr) {
                    ctx.enqueueDeferredDestruction(nativeDestroy);
                } else {
                    nativeDestroy.run();
                }
            } catch (Throwable ignored) {
                nativeDestroy.run();
            }
        }
    }

    private static final class ImageCleanupAction implements Runnable {
        private final long deviceAddr;
        private final long imageHandle;
        private final long imageViewHandle;
        private final long memoryHandle;
        private final long sizeBytes;
        private final long callbacksAddr;
        private final Runnable customDestroyImageAction;
        private final AtomicBoolean executed = new AtomicBoolean(false);

        ImageCleanupAction(
                long deviceAddr,
                long imageHandle,
                long imageViewHandle,
                long memoryHandle,
                long sizeBytes,
                long callbacksAddr,
                Runnable customDestroyImageAction) {
            this.deviceAddr = deviceAddr;
            this.imageHandle = imageHandle;
            this.imageViewHandle = imageViewHandle;
            this.memoryHandle = memoryHandle;
            this.sizeBytes = sizeBytes;
            this.callbacksAddr = callbacksAddr;
            this.customDestroyImageAction = customDestroyImageAction;
        }

        @Override
        public void run() {
            if (!executed.compareAndSet(false, true)) {
                return;
            }
            Runnable nativeDestroy = () -> {
                try {
                    boolean deviceAlive = (deviceAddr != 0L && ACTIVE_VK_DEVICE_ADDR.get() == deviceAddr);
                    if (deviceAlive) {
                        MemorySegment devSeg = MemorySegment.ofAddress(deviceAddr);
                        MemorySegment cbSeg = callbacksAddr != 0L ? MemorySegment.ofAddress(callbacksAddr) : MemorySegment.NULL;
                        if (imageViewHandle != 0L) {
                            Vulkan.vkDestroyImageView(devSeg, MemorySegment.ofAddress(imageViewHandle), cbSeg);
                        }
                        if (customDestroyImageAction != null) {
                            customDestroyImageAction.run();
                        } else {
                            if (imageHandle != 0L) {
                                Vulkan.vkDestroyImage(devSeg, MemorySegment.ofAddress(imageHandle), cbSeg);
                            }
                            if (memoryHandle != 0L) {
                                Vulkan.vkFreeMemory(devSeg, MemorySegment.ofAddress(memoryHandle), cbSeg);
                            }
                        }
                    } else if (deviceAddr == 0L && customDestroyImageAction != null) {
                        customDestroyImageAction.run();
                    }
                } catch (Throwable t) {
                    NativeAPIEventHandler.warn(NativeAPIEventHandler.NativeAPI.VULKAN,
                            "Automatic image cleanup error: " + t.getMessage());
                } finally {
                    safeSubNonNegative(TOTAL_ALLOCATED_VRAM, sizeBytes);
                    safeDecNonNegative(ACTIVE_IMAGES);
                }
            };

            try {
                VulkanContext ctx = VulkanContext.getInstance();
                if (ctx.isInitialized() && deviceAddr != 0L && ACTIVE_VK_DEVICE_ADDR.get() == deviceAddr) {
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

        @SuppressWarnings("FieldMayBeFinal") // Mutated atomically via VH_NATIVE_ADDRESS VarHandle
        private volatile long nativeAddress;
        private final long sizeBytes;

        OffHeapCleanupAction(long nativeAddress, long sizeBytes) {
            this.nativeAddress = nativeAddress;
            this.sizeBytes = sizeBytes;
        }

        boolean invalidate() {
            long prev = (long) VH_NATIVE_ADDRESS.getAndSet(this, 0L);
            VarHandle.releaseFence();
            return prev != 0L;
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
                    safeSubNonNegative(TOTAL_OFFHEAP_BYTES, sizeBytes);
                    safeDecNonNegative(ACTIVE_OFFHEAP_ALLOCATIONS);
                }
            }
        }
    }

    private static final class SurfaceCleanupAction implements Runnable {
        private final long surfaceHandleAddr;
        private final Arena arena;
        private final long sizeBytes;
        private final AtomicBoolean executed = new AtomicBoolean(false);

        SurfaceCleanupAction(long surfaceHandleAddr, Arena arena, long sizeBytes) {
            this.surfaceHandleAddr = surfaceHandleAddr;
            this.arena = arena;
            this.sizeBytes = sizeBytes;
        }

        @Override
        public void run() {
            if (!executed.compareAndSet(false, true)) {
                return;
            }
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
                safeSubNonNegative(TOTAL_OFFHEAP_BYTES, sizeBytes);
                safeDecNonNegative(ACTIVE_OFFHEAP_ALLOCATIONS);
            }
        }
    }
}
