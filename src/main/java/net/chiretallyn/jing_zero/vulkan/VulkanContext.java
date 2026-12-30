package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import net.chiretallyn.vulkan.VulkanLoader;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.shader.VulkanSBT;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bare-Metal Vulkan 1.3 Graphics Context & Pipeline Master.
 * <p>
 * Bypasses legacy LWJGL / OpenGL state entirely, establishing direct Panama FFM
 * linkage between Minecraft's window, the host GPU, and the native presentation swapchain.
 */
public final class VulkanContext {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final VulkanContext INSTANCE = new VulkanContext();

    public static VulkanContext getInstance() {
        return INSTANCE;
    }

    public static final int MAX_FRAMES_IN_FLIGHT = 3;
    public static final Object QUEUE_LOCK = new Object();

    // Zero-allocation pre-baked NVTX/VTune/Advisor phase descriptors for frame profiling
    private static final Arena NVTX_LABEL_ARENA = Arena.global();
    private static final long NVTX_LBL_ASYNC_COMPUTE = NVTX_LABEL_ARENA.allocateFrom("JZ::AsyncCompute").address();
    private static final long NVTX_LBL_BLAS_BUILD = NVTX_LABEL_ARENA.allocateFrom("JZ::BlasBuild").address();
    private static final long NVTX_LBL_HYBRID_GBUF = NVTX_LABEL_ARENA.allocateFrom("JZ::HybridMeshletGBuf").address();
    private static final long NVTX_LBL_HWRT = NVTX_LABEL_ARENA.allocateFrom("JZ::HWRT_Trace").address();
    private static final long NVTX_LBL_DRAW_BRIDGE = NVTX_LABEL_ARENA.allocateFrom("JZ::DrawBridge_Flush").address();
    private static final long NVTX_LBL_PRESENT = NVTX_LABEL_ARENA.allocateFrom("JZ::QueuePresent").address();
    // Deferred destruction monotonic frame ring (MAX_FRAMES_IN_FLIGHT = 3)
    private final AtomicLong currentFrameIndex = new AtomicLong(0L);

    private static long beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain dom, String name, long asciiPtr) {
        var pm = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        if (pm.isAnyNativeReady() || pm.isAnyTimelineRecording()) {
            return pm.begin(dom, name);
        }
        if (asciiPtr != 0L && net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.isNvtxFastAvailable()) {
            net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.nvtxPushAscii(asciiPtr);
            return -1L;
        }
        return 0L;
    }

    private static void endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain dom, String name, long token) {
        var pm = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        if (pm.isAnyNativeReady() || pm.isAnyTimelineRecording()) {
            pm.end(dom, token, name);
        } else if (token == -1L) {
            net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.nvtxPop();
        }
    }

    private boolean initialized = false;
    private long windowHandle = 0L;
    private int windowWidth = 0;
    private int windowHeight = 0;
    private int lastRequestedFbWidth = 0;
    private int lastRequestedFbHeight = 0;

    // Core Handles (Panama MemorySegments)
    private MemorySegment instance = MemorySegment.NULL;
    private MemorySegment surface = MemorySegment.NULL;
    private VulkanDeviceSelector.PhysicalDeviceInfo physicalDeviceInfo = null;
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment graphicsQueue = MemorySegment.NULL;
    private MemorySegment presentQueue = MemorySegment.NULL;
    private MemorySegment transferQueue = MemorySegment.NULL;
    private final Object computeQueueLock = new Object();
    private final MemorySegment[] computeCommandBuffers = new MemorySegment[MAX_FRAMES_IN_FLIGHT];

    // Subsystems
    private VulkanSwapchain swapchain = null;
    private MemorySegment commandPool = MemorySegment.NULL;
    private final MemorySegment[] commandBuffers = new MemorySegment[MAX_FRAMES_IN_FLIGHT];
    private MemorySegment computeQueue = MemorySegment.NULL;
    private MemorySegment computeCommandPool = MemorySegment.NULL;
    private final VulkanDmaEngine dmaEngine = new VulkanDmaEngine();

    // Synchronization Objects
    private final MemorySegment[] imageAvailableSemaphores = new MemorySegment[MAX_FRAMES_IN_FLIGHT];
    private MemorySegment[] renderFinishedSemaphores = new MemorySegment[0];
    private final MemorySegment[] inFlightFences = new MemorySegment[MAX_FRAMES_IN_FLIGHT];
    private MemorySegment computeTimelineSemaphore = MemorySegment.NULL;
    private long computeTimelineValue = 0L;
    private final long[] computeSlotTimelineValue = new long[MAX_FRAMES_IN_FLIGHT];
    // Dedicated 1-Frame Pipelined Async Compute BLAS command buffers + timeline semaphore (0ms Queue 0 stall!)
    private final MemorySegment[] blasComputeCommandBuffers = new MemorySegment[MAX_FRAMES_IN_FLIGHT];
    private final long[] blasComputeSlotTimelineValue = new long[MAX_FRAMES_IN_FLIGHT];
    private MemorySegment blasComputeTimelineSemaphore = MemorySegment.NULL;
    private long blasComputeTimelineValue = 0L;
    private MemorySegment pendingDmaWaitSemaphore = MemorySegment.NULL;
    private long pendingDmaWaitValue = 0L;
    private int pendingDmaWaitStageMask = 0;

    // Double-buffered offscreen GPU Vulkan targets for zero-stall Skia Ganesh 2D overlay compositing
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier[] skiaGaneshTargets =
            new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier[MAX_FRAMES_IN_FLIGHT];
    private final int[] skiaGaneshTargetW = new int[MAX_FRAMES_IN_FLIGHT];
    private final int[] skiaGaneshTargetH = new int[MAX_FRAMES_IN_FLIGHT];
    private final int[] skiaGaneshTargetTexId = new int[MAX_FRAMES_IN_FLIGHT];

    // NVIDIA VK_NV_low_latency2 & VK_KHR_push_descriptor device capabilities
    private boolean maintenance4Enabled = false;
    private boolean pushDescriptorEnabled = false;
    private boolean lowLatency2Enabled = false;
    private boolean win32FullScreenExclusiveEnabled = false;
    private boolean presentWaitEnabled = false;
    private boolean imageViewMinLodEnabled = false;
    private boolean descriptorBufferEnabled = false;
    private boolean rayQueryEnabled = false;
    private boolean dynamicRenderingLocalReadEnabled = false;
    private boolean memoryPriorityEnabled = false;
    private boolean pageableDeviceLocalMemoryEnabled = false;
    private boolean shaderObjectEnabled = false;
    private boolean opticalFlowEnabled = false;
    private boolean calibratedTimestampsEnabled = false;
    private boolean robustness2Enabled = false;
    private boolean descriptorUpdateAfterBindEnabled = false;
    private boolean deviceFaultEnabled = false;
    // NVIDIA vendor extensions
    private boolean nvDiagnosticCheckpointsEnabled = false;
    private boolean nvDiagnosticsConfigEnabled = false;
    private boolean nvMemoryDecompressionEnabled = false;
    private boolean nvCooperativeVectorEnabled = false;
    private boolean nvClusterAccelerationStructureEnabled = false;
    private boolean nvPartitionedAccelerationStructureEnabled = false;
    private boolean nvLinearSweptSpheresEnabled = false;
    private boolean nvShaderSmBuiltinsEnabled = false;
    private boolean nvShaderSubgroupPartitionedEnabled = false;
    private boolean nvDedicatedAllocImageAliasingEnabled = false;
    // AMD vendor extensions
    private boolean amdShaderCorePropsEnabled = false;
    private boolean amdShaderCoreProps2Enabled = false;
    private boolean amdBufferMarkerEnabled = false;
    private boolean amdDeviceCoherentMemoryEnabled = false;
    private boolean amdMemoryOverallocationEnabled = false;
    private boolean amdAntiLagEnabled = false;
    private boolean amdEarlyLateFragmentTestsEnabled = false;
    // Intel vendor extensions
    private boolean intelPerformanceQueryEnabled = false;
    private boolean intelShaderIntegerFunctions2Enabled = false;
    // Additional cross-vendor KHR/EXT extensions
    private boolean fragmentShaderBarycentricEnabled = false;
    private boolean graphicsPipelineLibraryEnabled = false;
    private boolean deviceGeneratedCommandsExtEnabled = false;
    private MemorySegment pfnGetDeviceFaultInfoExt = MemorySegment.NULL;
    private boolean videoDecodeH265Enabled = false;
    private MemorySegment videoDecodeQueue = MemorySegment.NULL;
    private int videoDecodeQueueFamily = -1;
    private int maxMaintenanceExtLevel = 4;
    private MemorySegment latencySleepSemaphore = MemorySegment.NULL;
    private long latencySleepSignalValue = 0L;
    private java.lang.invoke.MethodHandle mhSetLatencySleepModeNV = null;
    private java.lang.invoke.MethodHandle mhLatencySleepNV = null;
    private java.lang.invoke.MethodHandle mhSetLatencyMarkerNV = null;

    private MemorySegment oneShotFence = MemorySegment.NULL;
    private final Object oneShotLock = new Object();

    private int currentFrame = 0;
    private boolean framebufferResized = false;
    private volatile boolean windowMinimized = false;
    private volatile boolean deviceLost = false;
    private final boolean[] slotFenceSubmitted = new boolean[MAX_FRAMES_IN_FLIGHT];
    private final int[] fbWidthScratch = new int[1];
    private final int[] fbHeightScratch = new int[1];
    private long lastFenceTimeoutWarnNs = 0L;
    private boolean rayTracingEnabled = false;
    private volatile boolean userRayTracingEnabled = true;
    private boolean timelineSemaphoreEnabled = false;
    private boolean dynamicRenderingEnabled = false;
    private boolean invocationReorderEnabled = false;
    private boolean opacityMicromapEnabled = false;
    private boolean meshShaderEnabled = false;
    private boolean cooperativeMatrixEnabled = false;
    private volatile int lastPresentedImageIndex = -1;
    private int subgroupSize = 32;
    private int subgroupSupportedOperations = 0;
    private MemorySegment pfnVkCmdTraceRaysKHR = null;

    private final int[] cachedMemTypePropertyFlags = new int[32];
    // Cached VkPhysicalDeviceMemoryProperties (eliminates 65+ driver queries/frame in findMemoryType)
    private int cachedMemTypeCount = 0;

    // Vulkan GPU Timestamp Profiler (per in-flight frame slot: 16 named passes = 32 timestamps)
    private static final int TIMESTAMPS_PER_FRAME = VulkanGpuProfiler.QUERIES_PER_FRAME;
    private MemorySegment timestampQueryPool = MemorySegment.NULL;
    private float timestampPeriodNs = 0.0f;
    private long timestampValidMask = -1L;
    private boolean timestampsSupported = false;
    private final boolean[] slotHasPendingTimestamps = new boolean[MAX_FRAMES_IN_FLIGHT];
    private final long[] slotFrameIntervalNs = new long[MAX_FRAMES_IN_FLIGHT];
    private long prevSubmitWallNs = 0L;
    private volatile float lastGpuFrameTimeMs = 0.0f;
    private volatile float engineGpuOverheadPercent = 0.0f;

    private final long[] slotSubmittedFrame = new long[MAX_FRAMES_IN_FLIGHT];
    private final java.util.concurrent.ConcurrentLinkedQueue<DeferredAction> deferredQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();

    private static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger> VALIDATION_MSG_COUNTS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private VulkanContext() {
        java.util.Arrays.fill(slotSubmittedFrame, -1L);
        java.util.Arrays.fill(slotFenceSubmitted, true); // fences start VK_FENCE_CREATE_SIGNALED_BIT
    }
    private volatile VulkanDeviceLostException fatalDeviceLostException = null;
    private static final java.util.concurrent.atomic.AtomicInteger VALIDATION_TOTAL_LOGS =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private final MemorySegment validationMessenger = MemorySegment.NULL;

    public static boolean isFailFastEnabled() {
        return Boolean.getBoolean("jz.vkFailFast") || "1".equals(System.getenv("JZ_VK_FAIL_FAST"));
    }

    private long queryTimelineCompleted(MemorySegment sem) {
        if (!timelineSemaphoreEnabled || device.equals(MemorySegment.NULL) || sem == null || sem.equals(MemorySegment.NULL)) {
            return Long.MAX_VALUE;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pCounter = arena.allocate(ValueLayout.JAVA_LONG);
            if (VulkanFastCmd.getSemaphoreCounterValue(device.address(), sem.address(), pCounter.address()) == Vulkan.VK_SUCCESS()) {
                return pCounter.get(ValueLayout.JAVA_LONG, 0L);
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static java.util.Set<String> queryAvailableInstanceExtensions(Arena arena) {
        java.util.Set<String> result = new java.util.HashSet<>();
        try {
            MemorySegment pCount = arena.allocate(Vulkan.C_INT);
            if (Vulkan.vkEnumerateInstanceExtensionProperties(MemorySegment.NULL, pCount, MemorySegment.NULL) == Vulkan.VK_SUCCESS()) {
                int count = pCount.get(ValueLayout.JAVA_INT, 0);
                if (count > 0) {
                    MemorySegment props = VkExtensionProperties.allocateArray(count, arena);
                    if (Vulkan.vkEnumerateInstanceExtensionProperties(MemorySegment.NULL, pCount, props) == Vulkan.VK_SUCCESS()) {
                        for (int i = 0; i < count; i++) {
                            MemorySegment slice = VkExtensionProperties.asSlice(props, i);
                            result.add(VkExtensionProperties.extensionName(slice).getString(0));
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[VulkanContext] Instance extension enumeration notice: {}", t.getMessage());
        }
        return result;
    }

    private static boolean addInstanceExtIfSupported(
            String extName,
            java.util.Set<String> available,
            java.util.Set<String> added,
            List<MemorySegment> outList,
            Arena arena) {
        if (extName == null || extName.isEmpty() || added.contains(extName)) {
            return false;
        }
        if (!available.isEmpty() && !available.contains(extName)) {
            return false;
        }
        added.add(extName);
        outList.add(arena.allocateFrom(extName));
        return true;
    }

    public static boolean isHardCrashEnabled() {
        return Boolean.getBoolean("jz.vkHardCrash") || "1".equals(System.getenv("JZ_VK_HARD_CRASH"));
    }

    private void createCommandPoolAndBuffers() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(arena);
            VkCommandPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO());
            VkCommandPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkCommandPoolCreateInfo.flags(poolInfo, 2 /* VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT */);
            VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, physicalDeviceInfo.graphicsQueueFamily());

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateCommandPool(device, poolInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pPool);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanContext] Failed to create command pool: " + res);
            }

            this.commandPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            // Allocate Command Buffers
            MemorySegment allocInfo = VkCommandBufferAllocateInfo.allocate(arena);
            VkCommandBufferAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
            VkCommandBufferAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkCommandBufferAllocateInfo.commandPool(allocInfo, this.commandPool);
            VkCommandBufferAllocateInfo.level(allocInfo, 0 /* VK_COMMAND_BUFFER_LEVEL_PRIMARY */);
            VkCommandBufferAllocateInfo.commandBufferCount(allocInfo, MAX_FRAMES_IN_FLIGHT);

            MemorySegment pBuffers = arena.allocate(MemoryLayout.sequenceLayout(MAX_FRAMES_IN_FLIGHT, Vulkan.C_POINTER));
            res = Vulkan.vkAllocateCommandBuffers(device, allocInfo, pBuffers);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanContext] Failed to allocate command buffers: " + res);
            }

            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                commandBuffers[i] = pBuffers.getAtIndex(Vulkan.C_POINTER, i);
            }

            // Dedicated Async Compute Command Pool & Buffers (when dedicated Compute queue family exists)
            if (physicalDeviceInfo.dedicatedComputeQueue()
                    && physicalDeviceInfo.computeQueueFamily() != physicalDeviceInfo.graphicsQueueFamily()) {
                VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, physicalDeviceInfo.computeQueueFamily());
                MemorySegment pCompPool = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkCreateCommandPool(device, poolInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pCompPool) == Vulkan.VK_SUCCESS()) {
                    this.computeCommandPool = MemorySegment.ofAddress(pCompPool.get(ValueLayout.JAVA_LONG, 0));
                    VkCommandBufferAllocateInfo.commandPool(allocInfo, this.computeCommandPool);
                    MemorySegment pCompBufs = arena.allocate(MemoryLayout.sequenceLayout(MAX_FRAMES_IN_FLIGHT, Vulkan.C_POINTER));
                    if (Vulkan.vkAllocateCommandBuffers(device, allocInfo, pCompBufs) == Vulkan.VK_SUCCESS()) {
                        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                            computeCommandBuffers[i] = pCompBufs.getAtIndex(Vulkan.C_POINTER, i);
                        }
                    }
                    MemorySegment pBlasCompBufs = arena.allocate(MemoryLayout.sequenceLayout(MAX_FRAMES_IN_FLIGHT, Vulkan.C_POINTER));
                    if (Vulkan.vkAllocateCommandBuffers(device, allocInfo, pBlasCompBufs) == Vulkan.VK_SUCCESS()) {
                        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                            blasComputeCommandBuffers[i] = pBlasCompBufs.getAtIndex(Vulkan.C_POINTER, i);
                        }
                    }
                }
            }

            LOGGER.info("[VulkanContext] Command Pool and {} Primary Command Buffers allocated (AsyncComputePool={}).",
                    MAX_FRAMES_IN_FLIGHT, !computeCommandPool.equals(MemorySegment.NULL));
        }
    }

    private void createSyncObjects() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment semInfo = VkSemaphoreCreateInfo.allocate(arena);
            VkSemaphoreCreateInfo.sType(semInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO());
            VkSemaphoreCreateInfo.pNext(semInfo, MemorySegment.NULL);
            VkSemaphoreCreateInfo.flags(semInfo, 0);

            MemorySegment fenceInfo = VkFenceCreateInfo.allocate(arena);
            VkFenceCreateInfo.sType(fenceInfo, Vulkan.VK_STRUCTURE_TYPE_FENCE_CREATE_INFO());
            VkFenceCreateInfo.pNext(fenceInfo, MemorySegment.NULL);
            VkFenceCreateInfo.flags(fenceInfo, Vulkan.VK_FENCE_CREATE_SIGNALED_BIT()); // Start signaled

            MemorySegment pHandle = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
                Vulkan.vkCreateSemaphore(device, semInfo, vkAlloc, pHandle);
                imageAvailableSemaphores[i] = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));

                Vulkan.vkCreateFence(device, fenceInfo, vkAlloc, pHandle);
                inFlightFences[i] = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
            }
            recreateRenderFinishedSemaphoresLocked(arena, semInfo, pHandle, vkAlloc);

            // Dedicated unsignaled fence for one-shot synchronous command execution (avoids vkQueueWaitIdle)
            VkFenceCreateInfo.flags(fenceInfo, 0);
            if (Vulkan.vkCreateFence(device, fenceInfo, vkAlloc, pHandle) == Vulkan.VK_SUCCESS()) {
                this.oneShotFence = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
            }

            // Timeline Semaphore for Async Compute -> Graphics Queue synchronization
            if (timelineSemaphoreEnabled) {
                MemorySegment tCreate = VkSemaphoreTypeCreateInfo.allocate(arena);
                VkSemaphoreTypeCreateInfo.sType(tCreate, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO());
                VkSemaphoreTypeCreateInfo.pNext(tCreate, MemorySegment.NULL);
                VkSemaphoreTypeCreateInfo.semaphoreType(tCreate, Vulkan.VK_SEMAPHORE_TYPE_TIMELINE());
                VkSemaphoreTypeCreateInfo.initialValue(tCreate, 0L);

                MemorySegment tSemInfo = VkSemaphoreCreateInfo.allocate(arena);
                VkSemaphoreCreateInfo.sType(tSemInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO());
                VkSemaphoreCreateInfo.pNext(tSemInfo, tCreate);
                VkSemaphoreCreateInfo.flags(tSemInfo, 0);
                if (Vulkan.vkCreateSemaphore(device, tSemInfo, vkAlloc, pHandle) == Vulkan.VK_SUCCESS()) {
                    this.computeTimelineSemaphore = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
                }
                if (Vulkan.vkCreateSemaphore(device, tSemInfo, vkAlloc, pHandle) == Vulkan.VK_SUCCESS()) {
                    this.blasComputeTimelineSemaphore = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
                }
            }

            LOGGER.info("[VulkanContext] In-Flight Synchronization Semaphores and Fences primed (ComputeTimeline={}).",
                    !computeTimelineSemaphore.equals(MemorySegment.NULL));
        }
    }

    private boolean recreateRenderFinishedSemaphoresLocked() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment semInfo = VkSemaphoreCreateInfo.allocate(arena);
            VkSemaphoreCreateInfo.sType(semInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO());
            VkSemaphoreCreateInfo.pNext(semInfo, MemorySegment.NULL);
            VkSemaphoreCreateInfo.flags(semInfo, 0);
            MemorySegment pHandle = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            return recreateRenderFinishedSemaphoresLocked(arena, semInfo, pHandle, vkAlloc);
        }
    }

    private boolean recreateRenderFinishedSemaphoresLocked(
            Arena arena, MemorySegment semInfo, MemorySegment pHandle, MemorySegment vkAlloc) {
        if (device.equals(MemorySegment.NULL) || deviceLost) return false;
        for (MemorySegment sem : renderFinishedSemaphores) {
            if (sem != null && !sem.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySemaphore(device, sem, vkAlloc);
            }
        }
        int imgCount = (swapchain != null && !swapchain.getImages().isEmpty())
                ? swapchain.getImages().size()
                : MAX_FRAMES_IN_FLIGHT;
        renderFinishedSemaphores = new MemorySegment[imgCount];
        for (int i = 0; i < imgCount; i++) {
            int sRes = Vulkan.vkCreateSemaphore(device, semInfo, vkAlloc, pHandle);
            if (sRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                markDeviceLost("vkCreateSemaphore(renderFinished) returned VK_ERROR_DEVICE_LOST");
                renderFinishedSemaphores[i] = MemorySegment.NULL;
                return false;
            }
            if (sRes != Vulkan.VK_SUCCESS()) {
                LOGGER.error("[VulkanContext] vkCreateSemaphore(renderFinished[{}]) failed: {}", i, sRes);
                renderFinishedSemaphores[i] = MemorySegment.NULL;
                return false;
            }
            renderFinishedSemaphores[i] = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
        }
        return true;
    }

    private void initTimestampProfiler() {
        this.timestampsSupported = false;
        this.timestampQueryPool = MemorySegment.NULL;
        java.util.Arrays.fill(slotHasPendingTimestamps, false);
        java.util.Arrays.fill(slotFrameIntervalNs, 16_666_667L);
        if (physicalDeviceInfo == null || physicalDeviceInfo.device().equals(MemorySegment.NULL)) return;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment devProps = VkPhysicalDeviceProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceProperties(physicalDeviceInfo.device(), devProps);
            float periodNs = VkPhysicalDeviceLimits.timestampPeriod(VkPhysicalDeviceProperties.limits(devProps));

            // Publish exact Vulkan physical device identity (dGPU vs iGPU, VRAM heap size, API version)
            try {
                String vkDevName = VkPhysicalDeviceProperties.deviceName(devProps).getString(0);
                int devType = VkPhysicalDeviceProperties.deviceType(devProps);
                int vkApiVer = VkPhysicalDeviceProperties.apiVersion(devProps);
                boolean isDiscrete = (devType == 2 /* VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU */);
                MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
                Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDeviceInfo.device(), memProps);
                int heapCount = VkPhysicalDeviceMemoryProperties.memoryHeapCount(memProps);
                long localBytes = 0L;
                long sysBytes = 0L;
                MemorySegment heaps = VkPhysicalDeviceMemoryProperties.memoryHeaps(memProps);
                for (int h = 0; h < heapCount; h++) {
                    MemorySegment heap = VkMemoryHeap.asSlice(heaps, h);
                    long sz = VkMemoryHeap.size(heap);
                    int fl = VkMemoryHeap.flags(heap);
                    if ((fl & 1 /* VK_MEMORY_HEAP_DEVICE_LOCAL_BIT */) != 0) {
                        localBytes += sz;
                    } else {
                        sysBytes += sz;
                    }
                }
                String pciLoc = "PCIe x" + net.chiretallyn.jing_zero.hardware.HardwareMonitor.gpuPcieWidth
                        + " Gen" + net.chiretallyn.jing_zero.hardware.HardwareMonitor.gpuPcieGen;
                net.chiretallyn.jing_zero.hardware.HardwareMonitor.setVulkanGpuIdentity(
                        vkDevName, isDiscrete, vkApiVer, pciLoc, localBytes, sysBytes);
            } catch (Throwable ignored) {
            }

            int gFam = physicalDeviceInfo.graphicsQueueFamily();
            int validBits = 0;
            MemorySegment pQCount = arena.allocate(Vulkan.C_INT);
            Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(physicalDeviceInfo.device(), pQCount, MemorySegment.NULL);
            int qCount = pQCount.get(ValueLayout.JAVA_INT, 0);
            if (gFam >= 0 && gFam < qCount) {
                MemorySegment qProps = VkQueueFamilyProperties.allocateArray(qCount, arena);
                Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(physicalDeviceInfo.device(), pQCount, qProps);
                validBits = VkQueueFamilyProperties.timestampValidBits(VkQueueFamilyProperties.asSlice(qProps, gFam));
            }

            if (periodNs > 0.0f && validBits > 0) {
                this.timestampPeriodNs = periodNs;
                this.timestampValidMask = (validBits >= 64) ? -1L : ((1L << validBits) - 1L);

                MemorySegment poolInfo = VkQueryPoolCreateInfo.allocate(arena);
                VkQueryPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO());
                VkQueryPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
                VkQueryPoolCreateInfo.flags(poolInfo, 0);
                VkQueryPoolCreateInfo.queryType(poolInfo, Vulkan.VK_QUERY_TYPE_TIMESTAMP());
                VkQueryPoolCreateInfo.queryCount(poolInfo, MAX_FRAMES_IN_FLIGHT * TIMESTAMPS_PER_FRAME);
                VkQueryPoolCreateInfo.pipelineStatistics(poolInfo, 0);

                MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateQueryPool(device, poolInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pPool);
                if (res == Vulkan.VK_SUCCESS()) {
                    this.timestampQueryPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));
                    this.timestampsSupported = true;
                    VulkanGpuProfiler.getInstance().bindQueryPool(this.timestampQueryPool, periodNs, this.timestampValidMask);
                    LOGGER.info("[VulkanContext] GPU Timestamp Query Pool armed ({} passes / {} queries/frame, period={}ns, validBits={}).",
                            VulkanGpuProfiler.PASS_COUNT, TIMESTAMPS_PER_FRAME, periodNs, validBits);
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanContext] Timestamp query pool initialization skipped: {}", t.getMessage());
        }
    }

    private void readFrameTimestamps(int slot, Arena arena) {
        if (!timestampsSupported || timestampQueryPool.equals(MemorySegment.NULL) || !slotHasPendingTimestamps[slot]) {
            return;
        }
        slotHasPendingTimestamps[slot] = false;
        double gpuNs = VulkanGpuProfiler.getInstance().readCompletedSlot(device.address(), slot, arena);
        if (gpuNs >= 0.0 && gpuNs < 1_000_000_000.0) {
            float gpuMs = (float) (gpuNs * 1e-6);
            long wallNs = Math.max(500_000L, Math.min(250_000_000L, slotFrameIntervalNs[slot]));
            float rawPct = (float) Math.max(0.0, Math.min(100.0, (gpuNs / (double) wallNs) * 100.0));
            this.lastGpuFrameTimeMs = (this.lastGpuFrameTimeMs == 0.0f) ? gpuMs : (this.lastGpuFrameTimeMs * 0.85f + gpuMs * 0.15f);
            this.engineGpuOverheadPercent = (this.engineGpuOverheadPercent == 0.0f) ? rawPct : (this.engineGpuOverheadPercent * 0.85f + rawPct * 0.15f);

            net.chiretallyn.jing_zero.hardware.HardwareMonitor.vulkanGpuFrameTimeMs = this.lastGpuFrameTimeMs;
            net.chiretallyn.jing_zero.hardware.HardwareMonitor.gameGpuOverhead = this.engineGpuOverheadPercent;
            net.chiretallyn.jing_zero.hardware.HardwareMonitor.vulkanTimestampActive = true;
            net.chiretallyn.jing_zero.terrain.HybridWorkloadScheduler.getInstance().sampleGpuTelemetry();

            long vramUsedB = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getTotalVramBytes();
            long sharedUsedB = Math.max(0L, net.chiretallyn.jing_zero.memory.VulkanVramCleaner.getTotalOffHeapBytes() / 4L);
            try {
                var summary = VulkanVmaAllocator.getInstance().queryHeapBudgets();
                if (summary != null && summary.totalUsageBytes() > 0L) {
                    vramUsedB = summary.totalUsageBytes();
                }
            } catch (Throwable ignored) {
            }

            float e3d = this.engineGpuOverheadPercent;
            float eCompute = net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.getInstance().hasQueuedComputeDispatch()
                    ? Math.min(100.0f, e3d * 0.42f)
                    : Math.min(100.0f, e3d * 0.18f);
            float eCopy = this.dmaEngine.getActiveDmaUtilizationPct();
            float eVideo = Math.min(100.0f, Math.max(0.5f, e3d * 0.12f));
            net.chiretallyn.jing_zero.hardware.HardwareMonitor.recordVulkanGpuMetrics(
                    e3d, eCopy, eCompute, eVideo, vramUsedB, sharedUsedB);
        }
    }

    public boolean isWindowMinimized() {
        return windowMinimized;
    }

    /**
     * Resizes the swapchain to match new window dimensions.
     */
    public synchronized void resize(int newWidth, int newHeight) {
        if (!initialized || swapchain == null) return;
        if (newWidth <= 0 || newHeight <= 0) {
            if (!this.windowMinimized) {
                LOGGER.info("[VulkanContext] Window minimized/0-size ({}x{}); pausing swapchain presentation.", newWidth, newHeight);
            }
            this.windowMinimized = true;
            this.framebufferResized = true;
            return;
        }
        this.windowMinimized = false;
        this.windowWidth = newWidth;
        this.windowHeight = newHeight;
        this.framebufferResized = true;
        LOGGER.info("[VulkanContext] Window resized to {}x{}. Queueing swapchain recreate.", newWidth, newHeight);
    }

    private static String extractStageFromReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "unknown";
        }
        int sp = reason.indexOf(' ');
        return (sp > 0 && sp < 64) ? reason.substring(0, sp) : reason.substring(0, Math.min(64, reason.length()));
    }

    /**
     * Initializes the full bare-metal Vulkan pipeline on the given window.
     */
    public synchronized void init(long windowHandle, int width, int height) {
        if (initialized) {
            LOGGER.warn("[VulkanContext] Already initialized, skipping duplicate init.");
            return;
        }

        LOGGER.info("[VulkanContext] ========================================================");
        LOGGER.info("[VulkanContext] Initializing JingZero Bare-Metal Vulkan 1.4 Context...");
        LOGGER.info("[VulkanContext] Window: 0x{} (Initial Size: {}x{})", Long.toHexString(windowHandle), width, height);

        this.windowHandle = windowHandle;
        this.windowWidth = Math.max(1, width);
        this.windowHeight = Math.max(1, height);
        this.lastRequestedFbWidth = this.windowWidth;
        this.lastRequestedFbHeight = this.windowHeight;

        try {
            // 0. Promote process out of Windows 11 EcoQoS and pin RenderThread to primary P-Cores (HighQoS)
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.disableProcessPowerThrottling();
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForRender();

            // 0.5 Initialize NVIDIA Streamline BEFORE loading Vulkan loader so sl.interposer hooks cleanly
            VulkanDlssUpscaler.getInstance().initEarlyBeforeVulkan();

            // 1. Ensure Vulkan Loader is bound
            VulkanLoader.ensureLoaded();

            // 2. Create VkInstance with Surface extensions
            createInstance();

            // 3. Create VkSurfaceKHR bound to the game's window
            this.surface = VulkanWindowBridge.createSurface(this.instance, this.windowHandle);

            // 4. Select Physical Device (GPU)
            this.physicalDeviceInfo = VulkanDeviceSelector.selectBestDevice(this.instance, this.surface);

            // 4.1 Evaluate Vulkan 1.1-1.4 Capability Ladder & Hardware Tiers (Downward-scanning fallback)
            VulkanCapabilityLadder.evaluate(this.physicalDeviceInfo.device());

            // 5. Create Logical Device & Queues
            createLogicalDevice();

            // 5.5 Initialize Real VMA (vma.dll) Allocator + OS/GPU-Vendor UMA-safe VRAM Budget
            var platOpt = net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance();
            platOpt.applyOsRuntimeOptimizations();
            boolean bdaSupported = VulkanCapabilityLadder.supportsVulkan12Core(
                    physicalDeviceInfo.apiMajor(), physicalDeviceInfo.apiMinor());
            int heapCount = 2;
            long dedicatedLocalVramBytes = 0L;
            long sharedSystemRamBytes = 0L;
            try (Arena hArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(hArena);
                Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDeviceInfo.device(), memProps);
                int mtCount = Math.min(32, Math.max(0, VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps)));
                MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);
                for (int m = 0; m < mtCount; m++) {
                    cachedMemTypePropertyFlags[m] = VkMemoryType.propertyFlags(VkMemoryType.asSlice(memTypes, m));
                }
                this.cachedMemTypeCount = mtCount;
                heapCount = Math.max(1, VkPhysicalDeviceMemoryProperties.memoryHeapCount(memProps));
                MemorySegment heaps = VkPhysicalDeviceMemoryProperties.memoryHeaps(memProps);
                for (int h = 0; h < heapCount; h++) {
                    MemorySegment heap = VkMemoryHeap.asSlice(heaps, h);
                    long sz = VkMemoryHeap.size(heap);
                    int fl = VkMemoryHeap.flags(heap);
                    if ((fl & 1 /* VK_MEMORY_HEAP_DEVICE_LOCAL_BIT */) != 0) {
                        dedicatedLocalVramBytes += sz;
                    } else {
                        sharedSystemRamBytes += sz;
                    }
                }
            } catch (Throwable ignored) {
            }
            long effectiveBudget = platOpt.computeEffectiveVramBudgetBytes(
                    dedicatedLocalVramBytes, sharedSystemRamBytes,
                    physicalDeviceInfo.isUnifiedMemory(), physicalDeviceInfo.gpuVendor());
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.configureHardwareVramBudget(
                    physicalDeviceInfo.isUnifiedMemory() ? effectiveBudget : dedicatedLocalVramBytes,
                    sharedSystemRamBytes);
            VulkanVmaAllocator.getInstance().init(
                    this.instance,
                    this.physicalDeviceInfo.device(),
                    this.device,
                    this.physicalDeviceInfo.apiMajor(),
                    this.physicalDeviceInfo.apiMinor(),
                    bdaSupported,
                    heapCount
            );

            // 6. Create Swapchain (with Windows DXGI VK_EXT_full_screen_exclusive & VK_NV_low_latency2 when supported)
            this.swapchain = new VulkanSwapchain(
                    this.device,
                    this.physicalDeviceInfo.device(),
                    this.surface,
                    this.physicalDeviceInfo.graphicsQueueFamily(),
                    this.physicalDeviceInfo.presentQueueFamily(),
                    this.windowWidth,
                    this.windowHeight
            );
            boolean needSwapRecreate = false;
            if (this.win32FullScreenExclusiveEnabled) {
                this.swapchain.setWin32FullScreenExclusiveEnabled(true);
                needSwapRecreate = true;
            }
            if (this.lowLatency2Enabled) {
                this.swapchain.setLowLatency2Enabled(true);
                needSwapRecreate = true;
            }
            if (needSwapRecreate) {
                this.swapchain.recreate(this.windowWidth, this.windowHeight);
            }
            if (this.lowLatency2Enabled) {
                configureLowLatency2SleepMode();
            }

            // 7. Create Command Pool & Buffers
            createCommandPoolAndBuffers();

            // 8. Create Sync Primitives
            createSyncObjects();

            // 8.1 Create Non-Blocking GPU Timestamp Query Pool
            initTimestampProfiler();

            // 8.5 Initialize Dedicated Transfer / Ring Staging / Optional ReBAR DMA Engine
            this.dmaEngine.init(
                this,
                this.device,
                this.physicalDeviceInfo,
                this.transferQueue,
                this.timelineSemaphoreEnabled
            );

            // 9. Initialize Native Texture Subsystem
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().init(
                this.device,
                this.physicalDeviceInfo,
                this.graphicsQueue,
                this.commandPool
            );

            // 9.5 Initialize Hardware Ray Tracing, KTX2 Skyboxes & Denoiser ShaderSystem
            ShaderSystem.getInstance().init(
                this.device,
                this.physicalDeviceInfo,
                this.graphicsQueue,
                this.commandPool,
                this.windowWidth,
                this.windowHeight,
                this.rayTracingEnabled
            );

            // 10. Initialize Graphics Pipeline and Draw Bridge
            VulkanGraphicsPipeline.getInstance().init(
                this.device,
                this.swapchain.getImageFormat(),
                this.swapchain.getImageViews(),
                this.windowWidth,
                this.windowHeight
            );
            VulkanDrawBridge.getInstance().init(this.device, this.physicalDeviceInfo.device());

            // 11. Initialize Skia Ganesh Vulkan Context sharing live VkInstance / VkDevice / VkQueue and wrap swapchain images
            int gfxQueueFamily = this.swapchain.getGraphicsQueueFamily();
            if (net.chiretallyn.skia.SkiaVulkanContext.initFromVulkan(
                    this.instance, this.physicalDeviceInfo.device(), this.device, this.graphicsQueue, gfxQueueFamily)) {
                net.chiretallyn.skia.SkiaVulkanContext.wrapSwapchainTargets(
                        this.swapchain.getImages(),
                        this.swapchain.getWidth(),
                        this.swapchain.getHeight(),
                        this.swapchain.getImageFormat(),
                        this.swapchain.getImageUsageFlags(),
                        gfxQueueFamily
                );
            }

            this.initialized = true;
            LOGGER.info("[VulkanContext] Vulkan 1.4 Bare-Metal Engine successfully active and rendering ready!");
            LOGGER.info("[VulkanContext] ========================================================");

        } catch (VulkanException ve) {
            LOGGER.error("[VulkanContext] Fatal Vulkan exception during initialization:\n{}", ve.getMessage(), ve);
            destroy();
            throw ve;
        } catch (Throwable t) {
            LOGGER.error("[VulkanContext] Fatal error during Vulkan initialization:", t);
            destroy();
            throw new RuntimeException("[VulkanContext] Initialization failed", t);
        }
    }

    private int beginFrameInternal() {
        // 0a. Live minimize / 0x0 / size-drift guard BEFORE touching any fence or swapchain!
        if (windowHandle != 0L) {
            int iconified = PanamaGlfwBridge.glfwGetWindowAttrib(windowHandle, net.chiretallyn.glfw.GLFW.GLFW_ICONIFIED());
            fbWidthScratch[0] = 0;
            fbHeightScratch[0] = 0;
            PanamaGlfwBridge.glfwGetFramebufferSize(windowHandle, fbWidthScratch, fbHeightScratch);
            int fbW = fbWidthScratch[0];
            int fbH = fbHeightScratch[0];
            if (iconified != 0 || fbW <= 0 || fbH <= 0) {
                if (!windowMinimized) {
                    LOGGER.debug("[VulkanContext] Window iconified/0x0 ({}x{}, iconified={}); skipping frame.", fbW, fbH, iconified);
                }
                windowMinimized = true;
                framebufferResized = true;
                return -1;
            }
            if (windowMinimized) {
                LOGGER.info("[VulkanContext] Window restored to {}x{}; scheduling swapchain recreate.", fbW, fbH);
                windowMinimized = false;
                windowWidth = fbW;
                windowHeight = fbH;
                framebufferResized = true;
            } else if (swapchain.getSwapchain().equals(MemorySegment.NULL)
                    || fbW != lastRequestedFbWidth || fbH != lastRequestedFbHeight) {
                windowWidth = fbW;
                windowHeight = fbH;
                framebufferResized = true;
            }
        }
        if (windowMinimized || windowWidth <= 0 || windowHeight <= 0) {
            return -1;
        }
        // 0b. Handle pending resize/recreate BEFORE waiting or calling acquireNextImage
        if (framebufferResized) {
            recreateSwapchainAndTargetsLocked();
            return -1;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            // 0c. Optional VK_NV_low_latency2 frame pacing sleep (if not already executed before glfwPollEvents!)
            long nextFrameId = currentFrameIndex.get() + 1L;
            if (lowLatency2Enabled) {
                if (!sleptBeforeInputThisFrame) {
                    runLowLatency2Sleep(arena);
                    setLowLatency2Marker(arena, nextFrameId, Vulkan.VK_LATENCY_MARKER_SIMULATION_START_NV());
                }
            }
            sleptBeforeInputThisFrame = false;

            MemorySegment pFence = arena.allocate(Vulkan.C_POINTER);
            pFence.set(ValueLayout.JAVA_LONG, 0, inFlightFences[currentFrame].address());

            // 1. Wait for previous frame using this slot with a bounded 500 ms wait (below Windows' 5s AppHang watchdog!)
            if (slotFenceSubmitted[currentFrame]) {
                long fwStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().begin(
                        net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_FENCE_WAIT);
                int waitRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 500_000_000L /* 500 ms */);
                net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                        net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_FENCE_WAIT, fwStart);
                if (waitRes != Vulkan.VK_SUCCESS()) {
                    if (waitRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                        markDeviceLost("vkWaitForFences returned VK_ERROR_DEVICE_LOST on slot " + currentFrame);
                    } else {
                        long nowNs = System.nanoTime();
                        if (nowNs - lastFenceTimeoutWarnNs > 2_000_000_000L) {
                            lastFenceTimeoutWarnNs = nowNs;
                            LOGGER.warn("[VulkanContext] vkWaitForFences incomplete (code={}) for slot {}, skipping frame safely without resetting fence.", waitRes, currentFrame);
                        }
                    }
                    return -1;
                }
            }

            // 1.05 Ensure Queue 2 async compute command buffer for this frame slot has finished before reset!
            long prevComputeVal = computeSlotTimelineValue[currentFrame];
            if (prevComputeVal > 0L && timelineSemaphoreEnabled && !computeTimelineSemaphore.equals(MemorySegment.NULL)) {
                MemorySegment waitInfo = VkSemaphoreWaitInfo.allocate(arena);
                VkSemaphoreWaitInfo.sType(waitInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO());
                VkSemaphoreWaitInfo.pNext(waitInfo, MemorySegment.NULL);
                VkSemaphoreWaitInfo.flags(waitInfo, 0);
                VkSemaphoreWaitInfo.semaphoreCount(waitInfo, 1);
                VkSemaphoreWaitInfo.pSemaphores(waitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, computeTimelineSemaphore.address()));
                VkSemaphoreWaitInfo.pValues(waitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, prevComputeVal));
                int cWaitRes = Vulkan.vkWaitSemaphores(device, waitInfo, 500_000_000L);
                if (cWaitRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                    markDeviceLost("vkWaitSemaphores(computeTimelineSemaphore) returned VK_ERROR_DEVICE_LOST");
                    return -1;
                }
                if (cWaitRes != Vulkan.VK_SUCCESS()) {
                    LOGGER.warn("[VulkanContext] vkWaitSemaphores(computeTimelineSemaphore) returned {} on slot {}; skipping frame safely.", cWaitRes, currentFrame);
                    return -1;
                }
                computeSlotTimelineValue[currentFrame] = 0L;
            }
            // 1.06 Ensure previous 2-frames-ago Queue 2 Async BLAS slot retired & promote all completed GPU BLASes!
            if (timelineSemaphoreEnabled && !blasComputeTimelineSemaphore.equals(MemorySegment.NULL)) {
                long prevBlasVal = blasComputeSlotTimelineValue[currentFrame];
                if (prevBlasVal > 0L) {
                    MemorySegment pCounter = arena.allocate(ValueLayout.JAVA_LONG);
                    long curCompleted = (VulkanFastCmd.getSemaphoreCounterValue(
                            device.address(), blasComputeTimelineSemaphore.address(), pCounter.address()) == Vulkan.VK_SUCCESS())
                            ? pCounter.get(ValueLayout.JAVA_LONG, 0L)
                            : 0L;
                    if (curCompleted < prevBlasVal) {
                        MemorySegment bWait = VkSemaphoreWaitInfo.allocate(arena);
                        VkSemaphoreWaitInfo.sType(bWait, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO());
                        VkSemaphoreWaitInfo.pNext(bWait, MemorySegment.NULL);
                        VkSemaphoreWaitInfo.flags(bWait, 0);
                        VkSemaphoreWaitInfo.semaphoreCount(bWait, 1);
                        VkSemaphoreWaitInfo.pSemaphores(bWait, arena.allocateFrom(ValueLayout.JAVA_LONG, blasComputeTimelineSemaphore.address()));
                        VkSemaphoreWaitInfo.pValues(bWait, arena.allocateFrom(ValueLayout.JAVA_LONG, prevBlasVal));
                        int bWaitRes = Vulkan.vkWaitSemaphores(device, bWait, 500_000_000L);
                        if (bWaitRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                            markDeviceLost("vkWaitSemaphores(blasComputeTimelineSemaphore) returned VK_ERROR_DEVICE_LOST");
                            return -1;
                        }
                        if (bWaitRes != Vulkan.VK_SUCCESS()) {
                            LOGGER.warn("[VulkanContext] vkWaitSemaphores(blasComputeTimelineSemaphore) returned {} on slot {}; skipping frame safely.", bWaitRes, currentFrame);
                            return -1;
                        }
                        curCompleted = prevBlasVal;
                    }
                    blasComputeSlotTimelineValue[currentFrame] = 0L;
                    net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance()
                            .pollCompletedAsyncBuilds(curCompleted, this);
                } else {
                    pollCompletedAsyncBlasNonBlocking(arena);
                }
            }

            // 1.1 Drain deferred destruction actions for this frame slot (fence retired)
            long retiredFrame = slotSubmittedFrame[currentFrame];
            drainDeferredActionsUpTo(retiredFrame);

            // 1.2 Collect previous GPU timestamp delta for this retired frame slot (non-blocking)
            readFrameTimestamps(currentFrame, arena);

            // 2. Acquire Next Image (finite 100 ms timeout; check SIGNED negative VkResult codes!)
            int[] imageIndex = new int[]{-1};
            long acqStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().begin(
                    net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_ACQUIRE_IMG);
            int res = swapchain.acquireNextImage(imageAvailableSemaphores[currentFrame], MemorySegment.NULL, imageIndex);
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                    net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_ACQUIRE_IMG, acqStart);

            if (res == Vulkan.VK_ERROR_DEVICE_LOST()) {
                markDeviceLost("vkAcquireNextImageKHR returned VK_ERROR_DEVICE_LOST");
                return -1;
            }
            if (res == Vulkan.VK_ERROR_OUT_OF_DATE_KHR()
                    || res == Vulkan.VK_ERROR_SURFACE_LOST_KHR()
                    || res == Vulkan.VK_ERROR_FULL_SCREEN_EXCLUSIVE_MODE_LOST_EXT()) {
                LOGGER.info("[VulkanContext] vkAcquireNextImageKHR returned {}; recreating swapchain.", res);
                framebufferResized = true;
                recreateSwapchainAndTargetsLocked();
                return -1;
            }
            if (res == Vulkan.VK_SUBOPTIMAL_KHR()) {
                // Image IS acquired & semaphore IS signaled; present this frame then recreate in endFrame()
                framebufferResized = true;
            } else if (res != Vulkan.VK_SUCCESS()) {
                // VK_TIMEOUT (2), VK_NOT_READY (1), or any other error: NEVER reset fence!
                if (res != Vulkan.VK_TIMEOUT() && res != Vulkan.VK_NOT_READY()) {
                    LOGGER.warn("[VulkanContext] vkAcquireNextImageKHR returned {} (skipping frame safely).", res);
                }
                return -1;
            }
            if (imageIndex[0] < 0 || imageIndex[0] >= swapchain.getImages().size()) {
                LOGGER.warn("[VulkanContext] Invalid acquired image index {} (count={}); skipping frame safely.",
                        imageIndex[0], swapchain.getImages().size());
                return -1;
            }

            // 3. Reset fence ONLY if image acquisition succeeded and slot fence was previously submitted
            if (slotFenceSubmitted[currentFrame]) {
                VulkanFastCmd.resetFences(device.address(), 1, pFence.address());
                slotFenceSubmitted[currentFrame] = false;
            }
            return imageIndex[0];
        }
    }

    private void createInstance() {
        // Initialize NVIDIA Streamline sl.interposer.dll BEFORE ANY Vulkan API call (even vkEnumerateInstanceVersion)
        // so Streamline hooks cleanly and never logs "DX/VK APIs were invoked before slInit()".
        VulkanDlssUpscaler.getInstance().initEarlyBeforeVulkan();

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment appInfo = VkApplicationInfo.allocate(arena);
            VkApplicationInfo.sType(appInfo, Vulkan.VK_STRUCTURE_TYPE_APPLICATION_INFO());
            VkApplicationInfo.pNext(appInfo, MemorySegment.NULL);
            VkApplicationInfo.pApplicationName(appInfo, arena.allocateFrom("JingZero Engine"));
            VkApplicationInfo.applicationVersion(appInfo, 1);
            VkApplicationInfo.pEngineName(appInfo, arena.allocateFrom("JingZero Panama Bare-Metal"));
            VkApplicationInfo.engineVersion(appInfo, 1);

            // Enforce Vulkan 1.4 runtime target (only allow 1.3 system loader if GPU itself passes Vulkan >= 1.4 check)
            int targetApiVersion = Vulkan.VK_API_VERSION_1_4();
            MemorySegment pApi = arena.allocate(Vulkan.C_INT);
            int verRes = Vulkan.vkEnumerateInstanceVersion(pApi);
            if (verRes != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanContext] vkEnumerateInstanceVersion failed (" + verRes + "); minimum Vulkan 1.4 GPU is required.");
            }
            int loaderVersion = pApi.get(ValueLayout.JAVA_INT, 0);
            int lMaj = (loaderVersion >> 22) & 0x7F;
            int lMin = (loaderVersion >> 12) & 0x3FF;
            if (loaderVersion < Vulkan.VK_API_VERSION_1_3()) {
                throw new IllegalStateException("[VulkanContext] Host Vulkan loader is " + lMaj + "." + lMin + "; JingZero requires a Vulkan 1.4 capable driver.");
            }
            if (loaderVersion < targetApiVersion) {
                targetApiVersion = loaderVersion;
                LOGGER.info("[VulkanContext] Host Vulkan loader reports {}.{}: requesting Instance {}.{} and enforcing PhysicalDevice >= Vulkan 1.4.",
                        lMaj, lMin, lMaj, lMin);
            } else {
                LOGGER.info("[VulkanContext] Instance API Version: {}.{} (Vulkan 1.4 Core)", lMaj, lMin);
            }
            VkApplicationInfo.apiVersion(appInfo, targetApiVersion);

            java.util.Set<String> availableExts = queryAvailableInstanceExtensions(arena);
            List<MemorySegment> extensions = new ArrayList<>();
            java.util.Set<String> addedExts = new java.util.HashSet<>();

            addInstanceExtIfSupported("VK_KHR_surface", availableExts, addedExts, extensions, arena);
            // Mandatory NVIDIA Streamline 2.x Vulkan instance extensions (slGetFeatureRequirements(DLSS))
            addInstanceExtIfSupported("VK_KHR_get_physical_device_properties2", availableExts, addedExts, extensions, arena);
            addInstanceExtIfSupported("VK_KHR_external_memory_capabilities", availableExts, addedExts, extensions, arena);
            addInstanceExtIfSupported("VK_KHR_external_semaphore_capabilities", availableExts, addedExts, extensions, arena);
            for (String glfwExt : VulkanWindowBridge.getRequiredGlfwInstanceExtensions()) {
                addInstanceExtIfSupported(glfwExt, availableExts, addedExts, extensions, arena);
            }

            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            int instanceFlags = 0;
            if (os.contains("win")) {
                addInstanceExtIfSupported("VK_KHR_win32_surface", availableExts, addedExts, extensions, arena);
                addInstanceExtIfSupported("VK_KHR_get_surface_capabilities2", availableExts, addedExts, extensions, arena);
            } else if (os.contains("mac") || os.contains("darwin") || os.contains("osx")) {
                if (!addInstanceExtIfSupported("VK_EXT_metal_surface", availableExts, addedExts, extensions, arena)) {
                    addInstanceExtIfSupported("VK_MVK_macos_surface", availableExts, addedExts, extensions, arena);
                }
                if (addInstanceExtIfSupported("VK_KHR_portability_enumeration", availableExts, addedExts, extensions, arena)) {
                    instanceFlags |= Vulkan.VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR();
                }
            } else {
                addInstanceExtIfSupported("VK_KHR_xlib_surface", availableExts, addedExts, extensions, arena);
                addInstanceExtIfSupported("VK_KHR_xcb_surface", availableExts, addedExts, extensions, arena);
                addInstanceExtIfSupported("VK_KHR_wayland_surface", availableExts, addedExts, extensions, arena);
            }
            boolean wantValidation = Boolean.getBoolean("jz.vkValidation") || "1".equals(System.getenv("JZ_VK_VALIDATION"));
            boolean wantDebugUtils = wantValidation || Boolean.getBoolean("jz.profile") || Boolean.getBoolean("jz.vk.debug");
            boolean debugUtilsRequested = wantDebugUtils && addInstanceExtIfSupported(
                    "VK_EXT_debug_utils", availableExts, addedExts, extensions, arena);

            List<MemorySegment> layers = new ArrayList<>();
            if (wantValidation) {
                layers.add(arena.allocateFrom("VK_LAYER_KHRONOS_validation"));
            }
            MemorySegment pLayerNames = layers.isEmpty()
                    ? MemorySegment.NULL
                    : arena.allocate(MemoryLayout.sequenceLayout(layers.size(), Vulkan.C_POINTER));
            for (int i = 0; i < layers.size(); i++) {
                pLayerNames.setAtIndex(Vulkan.C_POINTER, i, layers.get(i));
            }

            MemorySegment pExtNames = arena.allocate(MemoryLayout.sequenceLayout(Math.max(1, extensions.size()), Vulkan.C_POINTER));
            for (int i = 0; i < extensions.size(); i++) {
                pExtNames.setAtIndex(Vulkan.C_POINTER, i, extensions.get(i));
            }

            MemorySegment instInfo = VkInstanceCreateInfo.allocate(arena);
            VkInstanceCreateInfo.sType(instInfo, Vulkan.VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO());
            VkInstanceCreateInfo.pNext(instInfo, MemorySegment.NULL);
            VkInstanceCreateInfo.flags(instInfo, instanceFlags);
            VkInstanceCreateInfo.pApplicationInfo(instInfo, appInfo);
            VkInstanceCreateInfo.enabledLayerCount(instInfo, layers.size());
            VkInstanceCreateInfo.ppEnabledLayerNames(instInfo, pLayerNames);
            VkInstanceCreateInfo.enabledExtensionCount(instInfo, extensions.size());
            VkInstanceCreateInfo.ppEnabledExtensionNames(instInfo, pExtNames);

            // Initialize NVIDIA Streamline sl.interposer.dll already ran at top of createInstance().
            MemorySegment pInstance = arena.allocate(Vulkan.C_POINTER);
            int res = VulkanDlssUpscaler.getInstance().invokeInterposedCreateInstance(
                    instInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pInstance);
            if (res != Vulkan.VK_SUCCESS()) {
                throw failFatalVkCall(res, "vkCreateInstance", "Failed creating bare-metal VkInstance");
            }

            this.instance = MemorySegment.ofAddress(pInstance.get(ValueLayout.JAVA_LONG, 0));
            VulkanGpuProfiler.getInstance().initDebugUtils(this.instance, debugUtilsRequested);
            if (wantValidation) {
                LOGGER.info("[VulkanContext] VK_LAYER_KHRONOS_validation enabled (native C++ logger; Java upcall disabled to preserve Panama critical() thread-state safety).");
            }
            LOGGER.info("[VulkanContext] VkInstance created: 0x{} (validation={})", Long.toHexString(this.instance.address()), wantValidation);
        }
    }

    private VulkanTLAS frameTlas = null;

    public synchronized VulkanTLAS getOrCreateFrameTlas() {
        if (frameTlas == null && device != null && !device.equals(MemorySegment.NULL)) {
            frameTlas = new VulkanTLAS(device);
        }
        return frameTlas;
    }

    private void createLogicalDevice() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            int gFamily = physicalDeviceInfo.graphicsQueueFamily();
            int pFamily = physicalDeviceInfo.presentQueueFamily();
            int tFamily = physicalDeviceInfo.transferQueueFamily();
            int cFamily = physicalDeviceInfo.computeQueueFamily();
            int vFamily = physicalDeviceInfo.videoDecodeQueueFamily();

            int[] uniqueFamilies = new int[5];
            int queueCount = 0;
            for (int fam : new int[]{gFamily, pFamily, tFamily, cFamily, vFamily}) {
                if (fam < 0) continue;
                boolean seen = false;
                for (int k = 0; k < queueCount; k++) {
                    if (uniqueFamilies[k] == fam) {
                        seen = true;
                        break;
                    }
                }
                if (!seen) {
                    uniqueFamilies[queueCount++] = fam;
                }
            }

            MemorySegment queueInfos = VkDeviceQueueCreateInfo.allocateArray(queueCount, arena);
            MemorySegment pPriority = arena.allocateFrom(ValueLayout.JAVA_FLOAT, 1.0f);

            for (int i = 0; i < queueCount; i++) {
                MemorySegment qSlice = VkDeviceQueueCreateInfo.asSlice(queueInfos, i);
                VkDeviceQueueCreateInfo.sType(qSlice, Vulkan.VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO());
                VkDeviceQueueCreateInfo.pNext(qSlice, MemorySegment.NULL);
                VkDeviceQueueCreateInfo.flags(qSlice, 0);
                VkDeviceQueueCreateInfo.queueFamilyIndex(qSlice, uniqueFamilies[i]);
                VkDeviceQueueCreateInfo.queueCount(qSlice, 1);
                VkDeviceQueueCreateInfo.pQueuePriorities(qSlice, pPriority);
            }

            // Enumerate supported device extensions to enable HWRT when available
            java.util.Set<String> supportedExts = new java.util.HashSet<>();
            MemorySegment pExtCount = arena.allocate(Vulkan.C_INT);
            if (Vulkan.vkEnumerateDeviceExtensionProperties(physicalDeviceInfo.device(), MemorySegment.NULL, pExtCount, MemorySegment.NULL) == Vulkan.VK_SUCCESS()) {
                int extCount = pExtCount.get(ValueLayout.JAVA_INT, 0);
                if (extCount > 0) {
                    MemorySegment extProps = VkExtensionProperties.allocateArray(extCount, arena);
                    if (Vulkan.vkEnumerateDeviceExtensionProperties(physicalDeviceInfo.device(), MemorySegment.NULL, pExtCount, extProps) == Vulkan.VK_SUCCESS()) {
                        for (int i = 0; i < extCount; i++) {
                            MemorySegment slice = VkExtensionProperties.asSlice(extProps, i);
                            supportedExts.add(VkExtensionProperties.extensionName(slice).getString(0));
                        }
                    }
                }
            }

            boolean hasRT = !Boolean.getBoolean("jz.forceDisableHwRt")
                    && supportedExts.contains("VK_KHR_acceleration_structure")
                    && supportedExts.contains("VK_KHR_ray_tracing_pipeline")
                    && supportedExts.contains("VK_KHR_deferred_host_operations");
            this.rayTracingEnabled = hasRT;

            List<MemorySegment> extNames = new ArrayList<>();
            extNames.add(Vulkan.VK_KHR_SWAPCHAIN_EXTENSION_NAME());
            if (supportedExts.contains("VK_KHR_portability_subset")) {
                extNames.add(arena.allocateFrom("VK_KHR_portability_subset"));
            }
            if (hasRT) {
                extNames.add(Vulkan.VK_KHR_ACCELERATION_STRUCTURE_EXTENSION_NAME());
                extNames.add(Vulkan.VK_KHR_RAY_TRACING_PIPELINE_EXTENSION_NAME());
                extNames.add(Vulkan.VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME());
                if (supportedExts.contains("VK_KHR_spirv_1_4")) {
                    extNames.add(arena.allocateFrom("VK_KHR_spirv_1_4"));
                }
                if (supportedExts.contains("VK_KHR_shader_float_controls")) {
                    extNames.add(arena.allocateFrom("VK_KHR_shader_float_controls"));
                }
            }
            if (supportedExts.contains("VK_KHR_cooperative_matrix")) {
                extNames.add(arena.allocateFrom("VK_KHR_cooperative_matrix"));
                this.cooperativeMatrixEnabled = true;
                LOGGER.info("[VulkanContext] Hardware VK_KHR_cooperative_matrix enabled (Tensor Core / WMMA / XMX ready for NRC & SH).");
            }

            MemorySegment pExtensions = arena.allocate(MemoryLayout.sequenceLayout(extNames.size(), Vulkan.C_POINTER));
            for (int i = 0; i < extNames.size(); i++) {
                pExtensions.setAtIndex(Vulkan.C_POINTER, i, extNames.get(i));
            }

            // Features (query via vkGetPhysicalDeviceFeatures2 first so Vulkan 1.2-1.4 optional features are never enabled blindly)
            MemorySegment deviceFeatures = VkPhysicalDeviceFeatures.allocate(arena);
            if (physicalDeviceInfo.supportsAnisotropy()) {
                VkPhysicalDeviceFeatures.samplerAnisotropy(deviceFeatures, Vulkan.VK_TRUE());
            }

            if (!VulkanDeviceSelector.isVulkan14OrHigher(physicalDeviceInfo.apiMajor(), physicalDeviceInfo.apiMinor())) {
                throw new IllegalStateException("[VulkanContext] Selected GPU '" + physicalDeviceInfo.name()
                        + "' is Vulkan " + physicalDeviceInfo.apiMajor() + "." + physicalDeviceInfo.apiMinor()
                        + "; JingZero strictly requires minimum Vulkan 1.4.");
            }
            boolean supportsVk12 = true;
            boolean supportsVk13 = true;
            boolean hasDynRendExt = false;
            boolean hasSerExt = hasRT && supportedExts.contains("VK_NV_ray_tracing_invocation_reorder");
            boolean hasOmmExt = hasRT && supportedExts.contains("VK_EXT_opacity_micromap");
            boolean hasMeshExt = supportedExts.contains("VK_EXT_mesh_shader");
            boolean hasPushDescExt = supportedExts.contains("VK_KHR_push_descriptor");
            boolean hasNvxBinaryImport = supportedExts.contains("VK_NVX_binary_import");
            boolean hasNvxImageViewHandle = supportedExts.contains("VK_NVX_image_view_handle");
            if (hasNvxBinaryImport) {
                extNames.add(arena.allocateFrom("VK_NVX_binary_import"));
            }
            if (hasNvxImageViewHandle) {
                extNames.add(arena.allocateFrom("VK_NVX_image_view_handle"));
            }
            boolean hasLowLatency2Ext = supportedExts.contains("VK_NV_low_latency2");
            boolean hasLowLatency1Ext = supportedExts.contains("VK_NV_low_latency");
            boolean hasExtBda = supportedExts.contains("VK_EXT_buffer_device_address");
            boolean hasWin32FseExt = net.chiretallyn.jing_zero.hardware.HardwareMonitor.IS_WINDOWS
                    && supportedExts.contains("VK_EXT_full_screen_exclusive");
            boolean hasPresentWaitExt = supportedExts.contains("VK_KHR_present_id")
                    && supportedExts.contains("VK_KHR_present_wait");
            boolean hasAmdShaderCoreProps = supportedExts.contains("VK_AMD_shader_core_properties2");

            // Note: VK_NV_ray_tracing_invocation_reorder, VK_EXT_opacity_micromap, and VK_EXT_mesh_shader
            // are gated below through GpuFeatureLadder AFTER vkGetPhysicalDeviceFeatures2 so driver-emulated
            // extensions (e.g. OMM/SER on Ampere RTX 30) are never loaded unless explicitly opted into.
            if (hasPushDescExt) {
                extNames.add(arena.allocateFrom("VK_KHR_push_descriptor"));
            }
            // Only enable VK_EXT_buffer_device_address when Vulkan 1.2 core bufferDeviceAddress is NOT active
            // (VUID-VkDeviceCreateInfo-pNext-04748 forbids enabling both simultaneously).
            if (hasExtBda && !supportsVk12 && !supportedExts.isEmpty()) {
                extNames.add(arena.allocateFrom("VK_EXT_buffer_device_address"));
            }
            if (hasLowLatency2Ext) {
                extNames.add(arena.allocateFrom("VK_NV_low_latency2"));
            }
            // Streamline 2.x Reflex (sl.reflex.dll) lists both VK_NV_low_latency2 and VK_NV_low_latency
            if (hasLowLatency1Ext) {
                extNames.add(arena.allocateFrom("VK_NV_low_latency"));
            }
            if (hasWin32FseExt) {
                extNames.add(Vulkan.VK_EXT_FULL_SCREEN_EXCLUSIVE_EXTENSION_NAME());
                this.win32FullScreenExclusiveEnabled = true;
            }
            if (hasPresentWaitExt) {
                extNames.add(arena.allocateFrom("VK_KHR_present_id"));
                extNames.add(arena.allocateFrom("VK_KHR_present_wait"));
                this.presentWaitEnabled = true;
            }
            if (supportedExts.contains("VK_AMD_shader_core_properties")) {
                extNames.add(arena.allocateFrom("VK_AMD_shader_core_properties"));
                this.amdShaderCorePropsEnabled = true;
                if (hasAmdShaderCoreProps) {
                    extNames.add(arena.allocateFrom("VK_AMD_shader_core_properties2"));
                    this.amdShaderCoreProps2Enabled = true;
                }
            }
            if (supportedExts.contains("VK_AMD_buffer_marker")) {
                extNames.add(arena.allocateFrom("VK_AMD_buffer_marker"));
                this.amdBufferMarkerEnabled = true;
            }
            if (supportedExts.contains("VK_AMD_device_coherent_memory")) {
                extNames.add(arena.allocateFrom("VK_AMD_device_coherent_memory"));
                this.amdDeviceCoherentMemoryEnabled = true;
            }
            if (supportedExts.contains("VK_AMD_memory_overallocation_behavior")) {
                extNames.add(arena.allocateFrom("VK_AMD_memory_overallocation_behavior"));
                this.amdMemoryOverallocationEnabled = true;
            }
            if (supportedExts.contains("VK_AMD_anti_lag")) {
                extNames.add(arena.allocateFrom("VK_AMD_anti_lag"));
                this.amdAntiLagEnabled = true;
            }
            if (supportedExts.contains("VK_AMD_shader_early_and_late_fragment_tests")) {
                extNames.add(arena.allocateFrom("VK_AMD_shader_early_and_late_fragment_tests"));
                this.amdEarlyLateFragmentTestsEnabled = true;
            }
            if (supportedExts.contains("VK_INTEL_performance_query")) {
                extNames.add(arena.allocateFrom("VK_INTEL_performance_query"));
                this.intelPerformanceQueryEnabled = true;
            }
            if (supportedExts.contains("VK_INTEL_shader_integer_functions2")) {
                extNames.add(arena.allocateFrom("VK_INTEL_shader_integer_functions2"));
                this.intelShaderIntegerFunctions2Enabled = true;
            }
            boolean hasVideoDecodeH265 = vFamily >= 0
                    && supportedExts.contains("VK_KHR_video_queue")
                    && supportedExts.contains("VK_KHR_video_decode_queue")
                    && supportedExts.contains("VK_KHR_video_decode_h265");
            if (hasVideoDecodeH265) {
                extNames.add(arena.allocateFrom("VK_KHR_video_queue"));
                extNames.add(arena.allocateFrom("VK_KHR_video_decode_queue"));
                extNames.add(arena.allocateFrom("VK_KHR_video_decode_h265"));
                this.videoDecodeH265Enabled = true;
                this.videoDecodeQueueFamily = vFamily;
            }

            // Additional RTX / Vulkan 1.4+ extensions (conditionally enabled if supported by the active GPU driver)
            boolean hasMinLodExt = supportedExts.contains("VK_EXT_image_view_min_lod");
            boolean hasDescBufExt = supportedExts.contains("VK_EXT_descriptor_buffer");
            boolean hasRayQueryExt = hasRT && supportedExts.contains("VK_KHR_ray_query");
            boolean hasDynLocalReadExt = supportedExts.contains("VK_KHR_dynamic_rendering_local_read");
            boolean hasMemPrioExt = supportedExts.contains("VK_EXT_memory_priority");
            boolean hasPageableMemExt = hasMemPrioExt && supportedExts.contains("VK_EXT_pageable_device_local_memory");
            boolean hasShaderObjExt = supportedExts.contains("VK_EXT_shader_object");
            boolean hasOpticalFlowExt = supportedExts.contains("VK_NV_optical_flow");
            boolean hasCalibTsExt = supportedExts.contains("VK_KHR_calibrated_timestamps");
            boolean hasRobust2Ext = supportedExts.contains("VK_EXT_robustness2");
            boolean hasDeviceFaultExt = supportedExts.contains("VK_EXT_device_fault");

            if (hasMinLodExt) {
                extNames.add(arena.allocateFrom("VK_EXT_image_view_min_lod"));
                this.imageViewMinLodEnabled = true;
            }
            if (hasDescBufExt) {
                extNames.add(arena.allocateFrom("VK_EXT_descriptor_buffer"));
                this.descriptorBufferEnabled = true;
            }
            if (hasRayQueryExt) {
                extNames.add(arena.allocateFrom("VK_KHR_ray_query"));
                this.rayQueryEnabled = true;
            }
            if (hasDynLocalReadExt) {
                extNames.add(arena.allocateFrom("VK_KHR_dynamic_rendering_local_read"));
                this.dynamicRenderingLocalReadEnabled = true;
            }
            if (hasMemPrioExt) {
                extNames.add(arena.allocateFrom("VK_EXT_memory_priority"));
                this.memoryPriorityEnabled = true;
            }
            if (hasPageableMemExt) {
                extNames.add(arena.allocateFrom("VK_EXT_pageable_device_local_memory"));
                this.pageableDeviceLocalMemoryEnabled = true;
            }
            if (hasShaderObjExt) {
                extNames.add(arena.allocateFrom("VK_EXT_shader_object"));
                this.shaderObjectEnabled = true;
            }
            if (hasOpticalFlowExt) {
                extNames.add(arena.allocateFrom("VK_NV_optical_flow"));
                this.opticalFlowEnabled = true;
            }
            if (hasCalibTsExt) {
                extNames.add(arena.allocateFrom("VK_KHR_calibrated_timestamps"));
                this.calibratedTimestampsEnabled = true;
            }
            if (hasRobust2Ext) {
                extNames.add(arena.allocateFrom("VK_EXT_robustness2"));
                this.robustness2Enabled = true;
            }
            if (hasDeviceFaultExt) {
                extNames.add(arena.allocateFrom("VK_EXT_device_fault"));
            }
            for (int m = 5; m <= 11; m++) {
                String mName = "VK_KHR_maintenance" + m;
                if (supportedExts.contains(mName)) {
                    extNames.add(arena.allocateFrom(mName));
                    this.maxMaintenanceExtLevel = m;
                }
            }
            // NVIDIA vendor extensions (strictly driver-probed & prerequisite-guarded)
            if (supportedExts.contains("VK_NV_device_diagnostic_checkpoints")) {
                extNames.add(arena.allocateFrom("VK_NV_device_diagnostic_checkpoints"));
                this.nvDiagnosticCheckpointsEnabled = true;
            }
            if (supportedExts.contains("VK_NV_device_diagnostics_config")) {
                extNames.add(arena.allocateFrom("VK_NV_device_diagnostics_config"));
                this.nvDiagnosticsConfigEnabled = true;
            }
            if (supportsVk12 && supportedExts.contains("VK_NV_memory_decompression")) {
                extNames.add(arena.allocateFrom("VK_NV_memory_decompression"));
                this.nvMemoryDecompressionEnabled = true;
            }
            if (supportsVk12 && supportedExts.contains("VK_NV_cooperative_vector")) {
                extNames.add(arena.allocateFrom("VK_NV_cooperative_vector"));
                this.nvCooperativeVectorEnabled = true;
            }
            if (hasRT && supportedExts.contains("VK_NV_cluster_acceleration_structure")) {
                extNames.add(arena.allocateFrom("VK_NV_cluster_acceleration_structure"));
                this.nvClusterAccelerationStructureEnabled = true;
            }
            if (hasRT && supportedExts.contains("VK_NV_partitioned_acceleration_structure")) {
                extNames.add(arena.allocateFrom("VK_NV_partitioned_acceleration_structure"));
                this.nvPartitionedAccelerationStructureEnabled = true;
            }
            if (hasRT && supportedExts.contains("VK_NV_ray_tracing_linear_swept_spheres")) {
                extNames.add(arena.allocateFrom("VK_NV_ray_tracing_linear_swept_spheres"));
                this.nvLinearSweptSpheresEnabled = true;
            }
            if (supportedExts.contains("VK_NV_shader_sm_builtins")) {
                extNames.add(arena.allocateFrom("VK_NV_shader_sm_builtins"));
                this.nvShaderSmBuiltinsEnabled = true;
            }
            if (supportedExts.contains("VK_NV_shader_subgroup_partitioned")) {
                extNames.add(arena.allocateFrom("VK_NV_shader_subgroup_partitioned"));
                this.nvShaderSubgroupPartitionedEnabled = true;
            }
            if (supportedExts.contains("VK_NV_dedicated_allocation_image_aliasing")) {
                extNames.add(arena.allocateFrom("VK_NV_dedicated_allocation_image_aliasing"));
                this.nvDedicatedAllocImageAliasingEnabled = true;
            }
            // Cross-vendor KHR/EXT pipeline & indirect extensions
            if (supportedExts.contains("VK_KHR_fragment_shader_barycentric")) {
                extNames.add(arena.allocateFrom("VK_KHR_fragment_shader_barycentric"));
                this.fragmentShaderBarycentricEnabled = true;
            }
            if (supportedExts.contains("VK_KHR_pipeline_library")) {
                extNames.add(arena.allocateFrom("VK_KHR_pipeline_library"));
                if (supportedExts.contains("VK_EXT_graphics_pipeline_library")) {
                    extNames.add(arena.allocateFrom("VK_EXT_graphics_pipeline_library"));
                    this.graphicsPipelineLibraryEnabled = true;
                }
            }
            if (supportsVk12 && maxMaintenanceExtLevel >= 5 && supportedExts.contains("VK_EXT_device_generated_commands")) {
                extNames.add(arena.allocateFrom("VK_EXT_device_generated_commands"));
                this.deviceGeneratedCommandsExtEnabled = true;
            }

            LOGGER.info("[VulkanContext] Extra extensions enabled: minLod={}, descBuf={}, rayQuery={}, dynLocalRead={}, memPrio={}, pageableVram={}, shaderObj={}, opticalFlow={}, calibTs={}, robust2={}, bary={}, gpl={}, dgc={}, maxMaint={}",
                    imageViewMinLodEnabled, descriptorBufferEnabled, rayQueryEnabled, dynamicRenderingLocalReadEnabled,
                    memoryPriorityEnabled, pageableDeviceLocalMemoryEnabled, shaderObjectEnabled, opticalFlowEnabled,
                    calibratedTimestampsEnabled, robustness2Enabled, fragmentShaderBarycentricEnabled,
                    graphicsPipelineLibraryEnabled, deviceGeneratedCommandsExtEnabled, maxMaintenanceExtLevel);
            LOGGER.info("[VulkanContext] Vendor extensions enabled | NV(diagChk={}, diagCfg={}, memDecomp={}, coopVec={}, clas={}, ptlas={}, lss={}, smBuiltins={}, subPart={}, alias={}) | AMD(core1={}, core2={}, marker={}, cohMem={}, overAlloc={}, antiLag={}, earlyLate={}) | INTEL(perfQ={}, intFn2={})",
                    nvDiagnosticCheckpointsEnabled, nvDiagnosticsConfigEnabled, nvMemoryDecompressionEnabled,
                    nvCooperativeVectorEnabled, nvClusterAccelerationStructureEnabled, nvPartitionedAccelerationStructureEnabled,
                    nvLinearSweptSpheresEnabled, nvShaderSmBuiltinsEnabled, nvShaderSubgroupPartitionedEnabled,
                    nvDedicatedAllocImageAliasingEnabled,
                    amdShaderCorePropsEnabled, amdShaderCoreProps2Enabled, amdBufferMarkerEnabled,
                    amdDeviceCoherentMemoryEnabled, amdMemoryOverallocationEnabled, amdAntiLagEnabled,
                    amdEarlyLateFragmentTestsEnabled,
                    intelPerformanceQueryEnabled, intelShaderIntegerFunctions2Enabled);

            pExtensions = arena.allocate(MemoryLayout.sequenceLayout(extNames.size(), Vulkan.C_POINTER));
            for (int i = 0; i < extNames.size(); i++) {
                pExtensions.setAtIndex(Vulkan.C_POINTER, i, extNames.get(i));
            }

            this.timelineSemaphoreEnabled = false;
            this.dynamicRenderingEnabled = false;
            this.invocationReorderEnabled = false;
            this.opacityMicromapEnabled = false;
            this.meshShaderEnabled = false;

            // Query Vulkan 1.1+ Subgroup properties
            try {
                MemorySegment subProps = VkPhysicalDeviceSubgroupProperties.allocate(arena);
                VkPhysicalDeviceSubgroupProperties.sType(subProps, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES());
                VkPhysicalDeviceSubgroupProperties.pNext(subProps, MemorySegment.NULL);
                MemorySegment props2 = VkPhysicalDeviceProperties2.allocate(arena);
                VkPhysicalDeviceProperties2.sType(props2, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2());
                VkPhysicalDeviceProperties2.pNext(props2, subProps);
                Vulkan.vkGetPhysicalDeviceProperties2(physicalDeviceInfo.device(), props2);
                this.subgroupSize = Math.max(4, VkPhysicalDeviceSubgroupProperties.subgroupSize(subProps));
                this.subgroupSupportedOperations = VkPhysicalDeviceSubgroupProperties.supportedOperations(subProps);
            } catch (Throwable ignored) {
            }

            MemorySegment pNextChain = MemorySegment.NULL;
            if (supportsVk12 || hasRT || hasDynRendExt || hasMeshExt) {
                MemorySegment queryTail = MemorySegment.NULL;
                MemorySegment rtQuery = MemorySegment.NULL;
                MemorySegment asQuery = MemorySegment.NULL;
                MemorySegment serQuery = MemorySegment.NULL;
                MemorySegment ommQuery = MemorySegment.NULL;
                MemorySegment meshQuery = MemorySegment.NULL;
                MemorySegment dynRendQuery = MemorySegment.NULL;
                MemorySegment rayQueryQuery = MemorySegment.NULL;
                if (hasRT) {
                    rtQuery = VkPhysicalDeviceRayTracingPipelineFeaturesKHR.allocate(arena);
                    VkPhysicalDeviceRayTracingPipelineFeaturesKHR.sType(rtQuery, 1000347000 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_TRACING_PIPELINE_FEATURES_KHR */);
                    VkPhysicalDeviceRayTracingPipelineFeaturesKHR.pNext(rtQuery, queryTail);
                    queryTail = rtQuery;

                    asQuery = VkPhysicalDeviceAccelerationStructureFeaturesKHR.allocate(arena);
                    VkPhysicalDeviceAccelerationStructureFeaturesKHR.sType(asQuery, 1000150013 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR */);
                    VkPhysicalDeviceAccelerationStructureFeaturesKHR.pNext(asQuery, queryTail);
                    queryTail = asQuery;
                }
                if (hasRayQueryExt) {
                    // VkPhysicalDeviceRayQueryFeaturesKHR: { VkStructureType sType (0), void* pNext (8), VkBool32 rayQuery (16) } = 24B
                    rayQueryQuery = arena.allocate(24L, 8L);
                    rayQueryQuery.fill((byte) 0);
                    rayQueryQuery.set(ValueLayout.JAVA_INT, 0L, 1000348013 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR */);
                    rayQueryQuery.set(ValueLayout.ADDRESS, 8L, queryTail);
                    queryTail = rayQueryQuery;
                }
                if (hasSerExt) {
                    serQuery = VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.allocate(arena);
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.sType(serQuery,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_TRACING_INVOCATION_REORDER_FEATURES_NV());
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.pNext(serQuery, queryTail);
                    queryTail = serQuery;
                }
                if (hasOmmExt) {
                    ommQuery = VkPhysicalDeviceOpacityMicromapFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.sType(ommQuery,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPACITY_MICROMAP_FEATURES_EXT());
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.pNext(ommQuery, queryTail);
                    queryTail = ommQuery;
                }
                if (hasMeshExt) {
                    meshQuery = VkPhysicalDeviceMeshShaderFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceMeshShaderFeaturesEXT.sType(meshQuery,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MESH_SHADER_FEATURES_EXT());
                    VkPhysicalDeviceMeshShaderFeaturesEXT.pNext(meshQuery, queryTail);
                    queryTail = meshQuery;
                }
                if (hasDynRendExt) {
                    dynRendQuery = VkPhysicalDeviceDynamicRenderingFeatures.allocate(arena);
                    VkPhysicalDeviceDynamicRenderingFeatures.sType(dynRendQuery,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES());
                    VkPhysicalDeviceDynamicRenderingFeatures.pNext(dynRendQuery, queryTail);
                    queryTail = dynRendQuery;
                }

                MemorySegment vk11Query = VkPhysicalDeviceVulkan11Features.allocate(arena);
                VkPhysicalDeviceVulkan11Features.sType(vk11Query, 49 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES */);
                VkPhysicalDeviceVulkan11Features.pNext(vk11Query, queryTail);
                queryTail = vk11Query;

                MemorySegment vk12Query = MemorySegment.NULL;
                if (supportsVk12) {
                    vk12Query = VkPhysicalDeviceVulkan12Features.allocate(arena);
                    VkPhysicalDeviceVulkan12Features.sType(vk12Query, 51 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES */);
                    VkPhysicalDeviceVulkan12Features.pNext(vk12Query, queryTail);
                    queryTail = vk12Query;
                }

                MemorySegment vk13Query = VkPhysicalDeviceVulkan13Features.allocate(arena);
                VkPhysicalDeviceVulkan13Features.sType(vk13Query, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES());
                VkPhysicalDeviceVulkan13Features.pNext(vk13Query, queryTail);
                queryTail = vk13Query;

                MemorySegment vk14Query = VkPhysicalDeviceVulkan14Features.allocate(arena);
                VkPhysicalDeviceVulkan14Features.sType(vk14Query, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_4_FEATURES());
                VkPhysicalDeviceVulkan14Features.pNext(vk14Query, queryTail);
                queryTail = vk14Query;

                MemorySegment faultQuery = MemorySegment.NULL;
                if (hasDeviceFaultExt) {
                    faultQuery = VkPhysicalDeviceFaultFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceFaultFeaturesEXT.sType(faultQuery, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FAULT_FEATURES_EXT());
                    VkPhysicalDeviceFaultFeaturesEXT.pNext(faultQuery, queryTail);
                    queryTail = faultQuery;
                }

                MemorySegment robust2Query = MemorySegment.NULL;
                if (hasRobust2Ext) {
                    robust2Query = VkPhysicalDeviceRobustness2FeaturesEXT.allocate(arena);
                    VkPhysicalDeviceRobustness2FeaturesEXT.sType(robust2Query, 1000286000 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_KHR */);
                    VkPhysicalDeviceRobustness2FeaturesEXT.pNext(robust2Query, queryTail);
                    queryTail = robust2Query;
                }

                MemorySegment features2Query = VkPhysicalDeviceFeatures2.allocate(arena);
                VkPhysicalDeviceFeatures2.sType(features2Query, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2_KHR());
                VkPhysicalDeviceFeatures2.pNext(features2Query, queryTail);
                Vulkan.vkGetPhysicalDeviceFeatures2(physicalDeviceInfo.device(), features2Query);

                MemorySegment supportedCore = VkPhysicalDeviceFeatures2.features(features2Query);
                if (VkPhysicalDeviceFeatures.shaderInt64(supportedCore) != 0) {
                    VkPhysicalDeviceFeatures.shaderInt64(deviceFeatures, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceFeatures.shaderInt16(supportedCore) != 0) {
                    VkPhysicalDeviceFeatures.shaderInt16(deviceFeatures, Vulkan.VK_TRUE());
                }

                MemorySegment enableTail = MemorySegment.NULL;
                if (hasRT) {
                    MemorySegment rtFeatures = VkPhysicalDeviceRayTracingPipelineFeaturesKHR.allocate(arena);
                    VkPhysicalDeviceRayTracingPipelineFeaturesKHR.sType(rtFeatures, 1000347000);
                    VkPhysicalDeviceRayTracingPipelineFeaturesKHR.pNext(rtFeatures, enableTail);
                    if (VkPhysicalDeviceRayTracingPipelineFeaturesKHR.rayTracingPipeline(rtQuery) != 0) {
                        VkPhysicalDeviceRayTracingPipelineFeaturesKHR.rayTracingPipeline(rtFeatures, Vulkan.VK_TRUE());
                    }
                    enableTail = rtFeatures;

                    MemorySegment asFeatures = VkPhysicalDeviceAccelerationStructureFeaturesKHR.allocate(arena);
                    VkPhysicalDeviceAccelerationStructureFeaturesKHR.sType(asFeatures, 1000150013);
                    VkPhysicalDeviceAccelerationStructureFeaturesKHR.pNext(asFeatures, enableTail);
                    if (VkPhysicalDeviceAccelerationStructureFeaturesKHR.accelerationStructure(asQuery) != 0) {
                        VkPhysicalDeviceAccelerationStructureFeaturesKHR.accelerationStructure(asFeatures, Vulkan.VK_TRUE());
                    }
                    enableTail = asFeatures;
                }
                if (hasRayQueryExt && !rayQueryQuery.equals(MemorySegment.NULL)) {
                    boolean rqSupported = rayQueryQuery.get(ValueLayout.JAVA_INT, 16L) != 0;
                    this.rayQueryEnabled = rqSupported;
                    if (rqSupported) {
                        MemorySegment rqFeatures = arena.allocate(24L, 8L);
                        rqFeatures.fill((byte) 0);
                        rqFeatures.set(ValueLayout.JAVA_INT, 0L, 1000348013 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR */);
                        rqFeatures.set(ValueLayout.ADDRESS, 8L, enableTail);
                        rqFeatures.set(ValueLayout.JAVA_INT, 16L, Vulkan.VK_TRUE());
                        enableTail = rqFeatures;
                    }
                } else {
                    this.rayQueryEnabled = false;
                }

                MemorySegment vk11Features = VkPhysicalDeviceVulkan11Features.allocate(arena);
                VkPhysicalDeviceVulkan11Features.sType(vk11Features, 49);
                VkPhysicalDeviceVulkan11Features.pNext(vk11Features, enableTail);
                if (VkPhysicalDeviceVulkan11Features.storageBuffer16BitAccess(vk11Query) != 0) {
                    VkPhysicalDeviceVulkan11Features.storageBuffer16BitAccess(vk11Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan11Features.uniformAndStorageBuffer16BitAccess(vk11Query) != 0) {
                    VkPhysicalDeviceVulkan11Features.uniformAndStorageBuffer16BitAccess(vk11Features, Vulkan.VK_TRUE());
                }
                enableTail = vk11Features;

                if (supportsVk12) {
                    MemorySegment vk12Features = VkPhysicalDeviceVulkan12Features.allocate(arena);
                    VkPhysicalDeviceVulkan12Features.sType(vk12Features, 51);
                    VkPhysicalDeviceVulkan12Features.pNext(vk12Features, enableTail);

                    this.timelineSemaphoreEnabled = VkPhysicalDeviceVulkan12Features.timelineSemaphore(vk12Query) != 0;
                    if (this.timelineSemaphoreEnabled) {
                        VkPhysicalDeviceVulkan12Features.timelineSemaphore(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.bufferDeviceAddress(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.bufferDeviceAddress(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.descriptorIndexing(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.descriptorIndexing(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.shaderSampledImageArrayNonUniformIndexing(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.shaderSampledImageArrayNonUniformIndexing(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.runtimeDescriptorArray(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.runtimeDescriptorArray(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.descriptorBindingPartiallyBound(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.descriptorBindingPartiallyBound(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.descriptorBindingSampledImageUpdateAfterBind(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.descriptorBindingSampledImageUpdateAfterBind(vk12Features, Vulkan.VK_TRUE());
                        if (VkPhysicalDeviceVulkan12Features.descriptorBindingUpdateUnusedWhilePending(vk12Query) != 0) {
                            VkPhysicalDeviceVulkan12Features.descriptorBindingUpdateUnusedWhilePending(vk12Features, Vulkan.VK_TRUE());
                            this.descriptorUpdateAfterBindEnabled = true;
                        }
                    }
                    if (VkPhysicalDeviceVulkan12Features.shaderFloat16(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.shaderFloat16(vk12Features, Vulkan.VK_TRUE());
                    }
                    if (VkPhysicalDeviceVulkan12Features.scalarBlockLayout(vk12Query) != 0) {
                        VkPhysicalDeviceVulkan12Features.scalarBlockLayout(vk12Features, Vulkan.VK_TRUE());
                    }
                    enableTail = vk12Features;
                }

                MemorySegment vk13Features = VkPhysicalDeviceVulkan13Features.allocate(arena);
                VkPhysicalDeviceVulkan13Features.sType(vk13Features, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES());
                VkPhysicalDeviceVulkan13Features.pNext(vk13Features, enableTail);
                if (VkPhysicalDeviceVulkan13Features.shaderDemoteToHelperInvocation(vk13Query) != 0) {
                    VkPhysicalDeviceVulkan13Features.shaderDemoteToHelperInvocation(vk13Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan13Features.synchronization2(vk13Query) != 0) {
                    VkPhysicalDeviceVulkan13Features.synchronization2(vk13Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan13Features.dynamicRendering(vk13Query) != 0) {
                    VkPhysicalDeviceVulkan13Features.dynamicRendering(vk13Features, Vulkan.VK_TRUE());
                    this.dynamicRenderingEnabled = true;
                }
                if (VkPhysicalDeviceVulkan13Features.maintenance4(vk13Query) != 0) {
                    VkPhysicalDeviceVulkan13Features.maintenance4(vk13Features, Vulkan.VK_TRUE());
                    this.maintenance4Enabled = true;
                }
                if (VkPhysicalDeviceVulkan13Features.privateData(vk13Query) != 0) {
                    VkPhysicalDeviceVulkan13Features.privateData(vk13Features, Vulkan.VK_TRUE());
                }
                enableTail = vk13Features;

                MemorySegment vk14Features = VkPhysicalDeviceVulkan14Features.allocate(arena);
                VkPhysicalDeviceVulkan14Features.sType(vk14Features, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_4_FEATURES());
                VkPhysicalDeviceVulkan14Features.pNext(vk14Features, enableTail);
                if (VkPhysicalDeviceVulkan14Features.dynamicRenderingLocalRead(vk14Query) != 0) {
                    VkPhysicalDeviceVulkan14Features.dynamicRenderingLocalRead(vk14Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan14Features.maintenance5(vk14Query) != 0) {
                    VkPhysicalDeviceVulkan14Features.maintenance5(vk14Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan14Features.maintenance6(vk14Query) != 0) {
                    VkPhysicalDeviceVulkan14Features.maintenance6(vk14Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan14Features.indexTypeUint8(vk14Query) != 0) {
                    VkPhysicalDeviceVulkan14Features.indexTypeUint8(vk14Features, Vulkan.VK_TRUE());
                }
                if (VkPhysicalDeviceVulkan14Features.pushDescriptor(vk14Query) != 0) {
                    VkPhysicalDeviceVulkan14Features.pushDescriptor(vk14Features, Vulkan.VK_TRUE());
                }
                enableTail = vk14Features;

                if (hasDeviceFaultExt && !faultQuery.equals(MemorySegment.NULL)
                        && VkPhysicalDeviceFaultFeaturesEXT.deviceFault(faultQuery) != 0) {
                    MemorySegment faultFeatures = VkPhysicalDeviceFaultFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceFaultFeaturesEXT.sType(faultFeatures, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FAULT_FEATURES_EXT());
                    VkPhysicalDeviceFaultFeaturesEXT.pNext(faultFeatures, enableTail);
                    VkPhysicalDeviceFaultFeaturesEXT.deviceFault(faultFeatures, Vulkan.VK_TRUE());
                    enableTail = faultFeatures;
                    this.deviceFaultEnabled = true;
                }
                this.robustness2Enabled = false;
                if (hasRobust2Ext && !robust2Query.equals(MemorySegment.NULL)) {
                    boolean coreRb = VkPhysicalDeviceFeatures.robustBufferAccess(supportedCore) != 0;
                    boolean rb2 = coreRb && (VkPhysicalDeviceRobustness2FeaturesEXT.robustBufferAccess2(robust2Query) != 0);
                    boolean ri2 = VkPhysicalDeviceRobustness2FeaturesEXT.robustImageAccess2(robust2Query) != 0;
                    boolean nd = VkPhysicalDeviceRobustness2FeaturesEXT.nullDescriptor(robust2Query) != 0;
                    if (rb2 || ri2 || nd) {
                        if (rb2) {
                            // VUID-VkPhysicalDeviceRobustness2FeaturesKHR-robustBufferAccess2-04000:
                            // robustBufferAccess2 requires core VkPhysicalDeviceFeatures::robustBufferAccess = VK_TRUE.
                            VkPhysicalDeviceFeatures.robustBufferAccess(deviceFeatures, Vulkan.VK_TRUE());
                        }
                        MemorySegment r2Features = VkPhysicalDeviceRobustness2FeaturesEXT.allocate(arena);
                        VkPhysicalDeviceRobustness2FeaturesEXT.sType(r2Features, 1000286000 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ROBUSTNESS_2_FEATURES_KHR */);
                        VkPhysicalDeviceRobustness2FeaturesEXT.pNext(r2Features, enableTail);
                        VkPhysicalDeviceRobustness2FeaturesEXT.robustBufferAccess2(r2Features, rb2 ? Vulkan.VK_TRUE() : Vulkan.VK_FALSE());
                        VkPhysicalDeviceRobustness2FeaturesEXT.robustImageAccess2(r2Features, ri2 ? Vulkan.VK_TRUE() : Vulkan.VK_FALSE());
                        VkPhysicalDeviceRobustness2FeaturesEXT.nullDescriptor(r2Features, nd ? Vulkan.VK_TRUE() : Vulkan.VK_FALSE());
                        enableTail = r2Features;
                        this.robustness2Enabled = true;
                        LOGGER.info("[VulkanContext] VK_EXT_robustness2 chained (robustBufferAccess={}, robustBufferAccess2={}, robustImageAccess2={}, nullDescriptor={}).", rb2, rb2, ri2, nd);
                    }
                }
                boolean driverSerSupported = hasSerExt && serQuery != null
                        && VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.rayTracingInvocationReorder(serQuery) != 0;
                boolean driverOmmSupported = hasOmmExt && ommQuery != null
                        && VkPhysicalDeviceOpacityMicromapFeaturesEXT.micromap(ommQuery) != 0;
                boolean driverMeshSupported = hasMeshExt && meshQuery != null
                        && VkPhysicalDeviceMeshShaderFeaturesEXT.meshShader(meshQuery) != 0;

                var vCfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
                GpuFeatureLadder ladder = GpuFeatureLadder.getInstance();
                ladder.evaluate(
                        physicalDeviceInfo.vendorId(),
                        physicalDeviceInfo.deviceId(),
                        physicalDeviceInfo.name(),
                        hasRT,
                        driverMeshSupported,
                        driverOmmSupported,
                        driverSerSupported,
                        vCfg.gpuOmmMode,
                        vCfg.gpuSerMode,
                        vCfg.gpuMeshShaderMode
                );

                if (ladder.isSerActive()) {
                    extNames.add(Vulkan.VK_NV_RAY_TRACING_INVOCATION_REORDER_EXTENSION_NAME());
                    MemorySegment serFeatures = VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.allocate(arena);
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.sType(serFeatures,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_TRACING_INVOCATION_REORDER_FEATURES_NV());
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.pNext(serFeatures, enableTail);
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.rayTracingInvocationReorder(serFeatures, Vulkan.VK_TRUE());
                    this.invocationReorderEnabled = true;
                    enableTail = serFeatures;
                }
                if (ladder.isOmmActive()) {
                    extNames.add(Vulkan.VK_EXT_OPACITY_MICROMAP_EXTENSION_NAME());
                    MemorySegment ommFeatures = VkPhysicalDeviceOpacityMicromapFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.sType(ommFeatures,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPACITY_MICROMAP_FEATURES_EXT());
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.pNext(ommFeatures, enableTail);
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.micromap(ommFeatures, Vulkan.VK_TRUE());
                    this.opacityMicromapEnabled = true;
                    enableTail = ommFeatures;
                }
                if (ladder.isMeshShaderActive()) {
                    extNames.add(Vulkan.VK_EXT_MESH_SHADER_EXTENSION_NAME());
                    MemorySegment meshFeatures = VkPhysicalDeviceMeshShaderFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceMeshShaderFeaturesEXT.sType(meshFeatures,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_MESH_SHADER_FEATURES_EXT());
                    VkPhysicalDeviceMeshShaderFeaturesEXT.pNext(meshFeatures, enableTail);
                    if (VkPhysicalDeviceMeshShaderFeaturesEXT.taskShader(meshQuery) != 0) {
                        VkPhysicalDeviceMeshShaderFeaturesEXT.taskShader(meshFeatures, Vulkan.VK_TRUE());
                    }
                    VkPhysicalDeviceMeshShaderFeaturesEXT.meshShader(meshFeatures, Vulkan.VK_TRUE());
                    this.meshShaderEnabled = true;
                    enableTail = meshFeatures;
                }
                // Rebuild pExtensions array now that ladder-gated extensions (OMM/SER/MeshShader) are finalized
                pExtensions = arena.allocate(MemoryLayout.sequenceLayout(extNames.size(), Vulkan.C_POINTER));
                for (int i = 0; i < extNames.size(); i++) {
                    pExtensions.setAtIndex(Vulkan.C_POINTER, i, extNames.get(i));
                }
                pNextChain = enableTail;
            }

            MemorySegment devInfo = VkDeviceCreateInfo.allocate(arena);
            VkDeviceCreateInfo.sType(devInfo, Vulkan.VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO());
            VkDeviceCreateInfo.pNext(devInfo, pNextChain);
            VkDeviceCreateInfo.flags(devInfo, 0);
            VkDeviceCreateInfo.queueCreateInfoCount(devInfo, queueCount);
            VkDeviceCreateInfo.pQueueCreateInfos(devInfo, queueInfos);
            VkDeviceCreateInfo.enabledLayerCount(devInfo, 0);
            VkDeviceCreateInfo.ppEnabledLayerNames(devInfo, MemorySegment.NULL);
            VkDeviceCreateInfo.enabledExtensionCount(devInfo, extNames.size());
            VkDeviceCreateInfo.ppEnabledExtensionNames(devInfo, pExtensions);
            VkDeviceCreateInfo.pEnabledFeatures(devInfo, deviceFeatures);

            MemorySegment pDevice = arena.allocate(Vulkan.C_POINTER);
            int res = VulkanDlssUpscaler.getInstance().invokeInterposedCreateDevice(
                    physicalDeviceInfo.device(), devInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pDevice);
            if (res != Vulkan.VK_SUCCESS()) {
                throw failFatalVkCall(res, "vkCreateDevice", "Failed creating logical VkDevice");
            }

            this.device = MemorySegment.ofAddress(pDevice.get(ValueLayout.JAVA_LONG, 0));
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.setActiveVulkanDevice(this.device.address());
            this.pushDescriptorEnabled = hasPushDescExt || VulkanDeviceSelector.isVulkan14OrHigher(physicalDeviceInfo.apiMajor(), physicalDeviceInfo.apiMinor());
            this.lowLatency2Enabled = hasLowLatency2Ext;
            int icdBound = VulkanFastCmd.bindDeviceProcs(this.device, arena);
            if (this.lowLatency2Enabled) {
                initLowLatency2Procs(arena);
            }
            LOGGER.info("[VulkanContext] VkDevice created: 0x{} (Direct ICD fast-path bound {} procs, maintenance4={}, pushDesc={}, lowLatency2={})",
                    Long.toHexString(this.device.address()), icdBound, this.maintenance4Enabled, this.pushDescriptorEnabled, this.lowLatency2Enabled);

            // Retrieve Queues
            MemorySegment pGQueue = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkGetDeviceQueue(this.device, gFamily, 0, pGQueue);
            this.graphicsQueue = MemorySegment.ofAddress(pGQueue.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pPQueue = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkGetDeviceQueue(this.device, pFamily, 0, pPQueue);
            this.presentQueue = MemorySegment.ofAddress(pPQueue.get(ValueLayout.JAVA_LONG, 0));

            if (tFamily < 0 || tFamily == gFamily) {
                this.transferQueue = this.graphicsQueue;
            } else if (tFamily == pFamily) {
                this.transferQueue = this.presentQueue;
            } else {
                MemorySegment pTQueue = arena.allocate(Vulkan.C_POINTER);
                Vulkan.vkGetDeviceQueue(this.device, tFamily, 0, pTQueue);
                this.transferQueue = MemorySegment.ofAddress(pTQueue.get(ValueLayout.JAVA_LONG, 0));
            }

            if (cFamily < 0 || cFamily == gFamily) {
                this.computeQueue = this.graphicsQueue;
            } else if (cFamily == tFamily) {
                this.computeQueue = this.transferQueue;
            } else {
                MemorySegment pCQueue = arena.allocate(Vulkan.C_POINTER);
                Vulkan.vkGetDeviceQueue(this.device, cFamily, 0, pCQueue);
                this.computeQueue = MemorySegment.ofAddress(pCQueue.get(ValueLayout.JAVA_LONG, 0));
            }
            if (this.videoDecodeH265Enabled && vFamily >= 0) {
                MemorySegment pVQueue = arena.allocate(Vulkan.C_POINTER);
                Vulkan.vkGetDeviceQueue(this.device, vFamily, 0, pVQueue);
                this.videoDecodeQueue = MemorySegment.ofAddress(pVQueue.get(ValueLayout.JAVA_LONG, 0));
            }

            LOGGER.info("[VulkanContext] Queues: Gfx=0x{} | Present=0x{} | Transfer=0x{} (dedicated={}) | AsyncCompute=0x{} (dedicated={}) | VideoDecodeQ={} (h265={}) | timeline={}, dynRender={}, subgroup={}, SER={}, OMM={}, MeshShader={}, vk{}.{}",
                    Long.toHexString(this.graphicsQueue.address()),
                    Long.toHexString(this.presentQueue.address()),
                    Long.toHexString(this.transferQueue.address()),
                    physicalDeviceInfo.dedicatedTransferQueue(),
                    Long.toHexString(this.computeQueue.address()),
                    physicalDeviceInfo.dedicatedComputeQueue(),
                    this.videoDecodeQueueFamily,
                    this.videoDecodeH265Enabled,
                    this.timelineSemaphoreEnabled,
                    this.dynamicRenderingEnabled,
                    this.subgroupSize,
                    this.invocationReorderEnabled,
                    this.opacityMicromapEnabled,
                    this.meshShaderEnabled,
                    physicalDeviceInfo.apiMajor(),
                    physicalDeviceInfo.apiMinor());
        }
    }

    private boolean recreateSwapchainAndTargetsLocked() {
        if (!initialized || swapchain == null || deviceLost) {
            return false;
        }
        if (windowHandle != 0L) {
            int iconified = PanamaGlfwBridge.glfwGetWindowAttrib(windowHandle, net.chiretallyn.glfw.GLFW.GLFW_ICONIFIED());
            fbWidthScratch[0] = 0;
            fbHeightScratch[0] = 0;
            PanamaGlfwBridge.glfwGetFramebufferSize(windowHandle, fbWidthScratch, fbHeightScratch);
            int fbW = fbWidthScratch[0];
            int fbH = fbHeightScratch[0];
            if (iconified != 0 || fbW <= 0 || fbH <= 0) {
                this.windowMinimized = true;
                this.framebufferResized = true;
                return false;
            }
            this.windowMinimized = false;
            this.windowWidth = fbW;
            this.windowHeight = fbH;
        }
        if (windowMinimized || windowWidth <= 0 || windowHeight <= 0) {
            return false;
        }
        try {
            int reqW = windowWidth;
            int reqH = windowHeight;
            if (!swapchain.recreate(reqW, reqH)) {
                return false;
            }
            int sw = swapchain.getWidth();
            int sh = swapchain.getHeight();
            if (sw <= 0 || sh <= 0 || swapchain.getImageViews().isEmpty()) {
                return false;
            }
            if (!recreateRenderFinishedSemaphoresLocked()) {
                return false;
            }
            this.lastRequestedFbWidth = reqW;
            this.lastRequestedFbHeight = reqH;
            this.windowWidth = sw;
            this.windowHeight = sh;
            this.framebufferResized = false;
            VulkanGraphicsPipeline.getInstance().createFramebuffers(
                    swapchain.getImageViews(),
                    sw,
                    sh
            );
            ShaderSystem.getInstance().onResize(sw, sh);
            if (net.chiretallyn.skia.SkiaVulkanContext.isAvailable()) {
                net.chiretallyn.skia.SkiaVulkanContext.wrapSwapchainTargets(
                        swapchain.getImages(),
                        sw,
                        sh,
                        swapchain.getImageFormat(),
                        swapchain.getImageUsageFlags(),
                        swapchain.getGraphicsQueueFamily()
                );
            }
            if (lowLatency2Enabled) {
                configureLowLatency2SleepMode();
            }
            return true;
        } catch (VulkanException ve) {
            throw ve;
        } catch (Throwable t) {
            LOGGER.error("[VulkanContext] Swapchain/target recreate failed (will retry next frame): {}", t.getMessage(), t);
            this.framebufferResized = true;
            return false;
        }
    }

    /**
     * Non-blocking poll checking whether Queue 2's async compute {@code VkTimelineSemaphore}
     * has reached or passed {@code targetVal}.
     */
    public boolean isComputeTimelineCompleted(long targetVal) {
        if (targetVal <= 0L) return true;
        if (!initialized || !timelineSemaphoreEnabled
                || device.equals(MemorySegment.NULL)
                || computeTimelineSemaphore == null || computeTimelineSemaphore.equals(MemorySegment.NULL)) {
            return true;
        }
        try (Arena a = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pVal = a.allocate(ValueLayout.JAVA_LONG);
            int res = Vulkan.vkGetSemaphoreCounterValue(device, computeTimelineSemaphore, pVal);
            return res == Vulkan.VK_SUCCESS() && pVal.get(ValueLayout.JAVA_LONG, 0L) >= targetVal;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Acquires the next swapchain image for rendering.
     *
     * @return Swapchain image index, or -1 if recreation is needed
     */
    public synchronized int beginFrame() {
        throwIfDeviceLostFailFast();
        if (!initialized || swapchain == null || deviceLost) return -1;
        var pm = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        pm.beginFrame(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN);
        long profBeginT = pm.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, "VulkanContext::beginFrame");
        try {
            return beginFrameInternal();
        } finally {
            pm.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, profBeginT, "VulkanContext::beginFrame");
        }
    }

    private void drainDeferredActionsUpTo(long retiredFrame) {
        if (retiredFrame < 0L || deferredQueue.isEmpty()) return;
        VarHandle.acquireFence();
        long dmaDone = dmaEngine.getCompletedTimelineValue();
        long blasDone = queryTimelineCompleted(blasComputeTimelineSemaphore);
        long compDone = queryTimelineCompleted(computeTimelineSemaphore);
        DeferredAction da;
        while ((da = deferredQueue.peek()) != null) {
            if (da.frameIndex <= retiredFrame
                    && da.dmaTimelineVal <= dmaDone
                    && da.blasComputeTimelineVal <= blasDone
                    && da.computeTimelineVal <= compDone) {
                DeferredAction polled = deferredQueue.poll();
                if (polled != null) {
                    try {
                        polled.action.run();
                    } catch (Throwable t) {
                        LOGGER.warn("[VulkanContext] Deferred resource destruction error:", t);
                    }
                }
            } else {
                break;
            }
        }
    }

    public void enqueueDeferredDestruction(Runnable cleanupAction) {
        if (cleanupAction == null) return;
        if (!initialized || device.equals(MemorySegment.NULL)) {
            try {
                cleanupAction.run();
            } catch (Throwable t) {
                LOGGER.warn("[VulkanContext] Immediate cleanup error:", t);
            }
            return;
        }

        long frame = currentFrameIndex.get();
        long dmaReq = dmaEngine.getSubmittedTimelineValue();
        long blasReq = blasComputeTimelineValue;
        long compReq = computeTimelineValue;
        deferredQueue.offer(new DeferredAction(frame, dmaReq, blasReq, compReq, cleanupAction));
        VarHandle.fullFence();
    }

    private void drainAllDeferredActions() {
        DeferredAction da;
        while ((da = deferredQueue.poll()) != null) {
            try {
                da.action.run();
            } catch (Throwable t) {
                LOGGER.warn("[VulkanContext] Deferred resource destruction error on shutdown:", t);
            }
        }
    }

    /**
     * Enqueues a GPU resource cleanup action to be executed only after the GPU fence retires
     * for the frame in which it was freed, preventing in-flight use-after-free and device lost errors.
     */
    public void registerPendingDmaWait(MemorySegment dmaTimelineSem, long waitValue, int dstStageMask) {
        if (dmaTimelineSem == null || dmaTimelineSem.equals(MemorySegment.NULL) || waitValue <= 0L) {
            return;
        }
        if (this.pendingDmaWaitSemaphore.equals(MemorySegment.NULL) || waitValue > this.pendingDmaWaitValue) {
            this.pendingDmaWaitSemaphore = dmaTimelineSem;
            this.pendingDmaWaitValue = waitValue;
            this.pendingDmaWaitStageMask |= dstStageMask;
        }
    }

    public boolean isMaintenance4Enabled() {
        return maintenance4Enabled;
    }

    public boolean isWin32FullScreenExclusiveEnabled() {
        return win32FullScreenExclusiveEnabled;
    }

    public boolean isPresentWaitEnabled() {
        return presentWaitEnabled;
    }

    public boolean isImageViewMinLodEnabled() {
        return imageViewMinLodEnabled;
    }

    public boolean isDescriptorBufferEnabled() {
        return descriptorBufferEnabled;
    }

    public boolean isRayQueryEnabled() {
        return rayQueryEnabled;
    }

    public boolean isDynamicRenderingLocalReadEnabled() {
        return dynamicRenderingLocalReadEnabled;
    }

    public boolean isMemoryPriorityEnabled() {
        return memoryPriorityEnabled;
    }

    public boolean isPageableDeviceLocalMemoryEnabled() {
        return pageableDeviceLocalMemoryEnabled;
    }

    public boolean isShaderObjectEnabled() {
        return shaderObjectEnabled;
    }

    public boolean isOpticalFlowEnabled() {
        return opticalFlowEnabled;
    }

    public boolean isCalibratedTimestampsEnabled() {
        return calibratedTimestampsEnabled;
    }

    public boolean isRobustness2Enabled() {
        return robustness2Enabled;
    }

    public boolean isNvDiagnosticCheckpointsEnabled() {
        return nvDiagnosticCheckpointsEnabled;
    }

    public boolean isNvDiagnosticsConfigEnabled() {
        return nvDiagnosticsConfigEnabled;
    }

    public boolean isNvMemoryDecompressionEnabled() {
        return nvMemoryDecompressionEnabled;
    }

    public boolean isNvCooperativeVectorEnabled() {
        return nvCooperativeVectorEnabled;
    }

    public boolean isNvClusterAccelerationStructureEnabled() {
        return nvClusterAccelerationStructureEnabled;
    }

    public boolean isNvPartitionedAccelerationStructureEnabled() {
        return nvPartitionedAccelerationStructureEnabled;
    }

    public boolean isNvLinearSweptSpheresEnabled() {
        return nvLinearSweptSpheresEnabled;
    }

    public boolean isNvShaderSmBuiltinsEnabled() {
        return nvShaderSmBuiltinsEnabled;
    }

    public boolean isNvShaderSubgroupPartitionedEnabled() {
        return nvShaderSubgroupPartitionedEnabled;
    }

    public boolean isNvDedicatedAllocImageAliasingEnabled() {
        return nvDedicatedAllocImageAliasingEnabled;
    }

    public boolean isAmdShaderCorePropsEnabled() {
        return amdShaderCorePropsEnabled;
    }

    public boolean isAmdShaderCoreProps2Enabled() {
        return amdShaderCoreProps2Enabled;
    }

    public boolean isAmdBufferMarkerEnabled() {
        return amdBufferMarkerEnabled;
    }

    public boolean isAmdDeviceCoherentMemoryEnabled() {
        return amdDeviceCoherentMemoryEnabled;
    }

    public boolean isAmdMemoryOverallocationEnabled() {
        return amdMemoryOverallocationEnabled;
    }

    public boolean isAmdAntiLagEnabled() {
        return amdAntiLagEnabled;
    }

    public boolean isAmdEarlyLateFragmentTestsEnabled() {
        return amdEarlyLateFragmentTestsEnabled;
    }

    public boolean isIntelPerformanceQueryEnabled() {
        return intelPerformanceQueryEnabled;
    }

    public boolean isIntelShaderIntegerFunctions2Enabled() {
        return intelShaderIntegerFunctions2Enabled;
    }

    public boolean isFragmentShaderBarycentricEnabled() {
        return fragmentShaderBarycentricEnabled;
    }

    public boolean isGraphicsPipelineLibraryEnabled() {
        return graphicsPipelineLibraryEnabled;
    }

    public boolean isDeviceGeneratedCommandsExtEnabled() {
        return deviceGeneratedCommandsExtEnabled;
    }

    private MemorySegment getOrQueryTraceRaysPfn(Arena arena) {
        if (pfnVkCmdTraceRaysKHR != null) return pfnVkCmdTraceRaysKHR;
        try {
            MemorySegment pName = arena.allocateFrom("vkCmdTraceRaysKHR");
            MemorySegment pfn = VulkanDlssUpscaler.getInstance().invokeInterposedGetDeviceProcAddr(device, pName);
            if (pfn != null && !pfn.equals(MemorySegment.NULL) && pfn.address() != 0L) {
                pfnVkCmdTraceRaysKHR = pfn;
            }
        } catch (Throwable ignored) {}
        return pfnVkCmdTraceRaysKHR;
    }

    public int getMaxMaintenanceExtLevel() {
        return maxMaintenanceExtLevel;
    }

    public boolean isPushDescriptorEnabled() {
        return pushDescriptorEnabled && VulkanFastCmd.isPushDescriptorBound();
    }

    public boolean isLowLatency2Enabled() {
        return lowLatency2Enabled && mhLatencySleepNV != null;
    }

    public float getLastGpuFrameTimeMs() {
        return lastGpuFrameTimeMs;
    }

    public float getEngineGpuOverheadPercent() {
        return engineGpuOverheadPercent;
    }

    private int prepareAndSubmitSkiaGaneshOffscreen(int slot, int width, int height, net.chiretallyn.skia.SkiaSurface overlay) {
        if (width <= 0 || height <= 0 || overlay == null || swapchain == null) {
            return 0;
        }
        int idx = Math.floorMod(slot, MAX_FRAMES_IN_FLIGHT);
        int fmt = swapchain.getImageFormat();
        int usage = Vulkan.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT()
                | Vulkan.VK_IMAGE_USAGE_SAMPLED_BIT()
                | 1 /* TRANSFER_SRC */ | 2 /* TRANSFER_DST */;
        if (skiaGaneshTargets[idx] == null || skiaGaneshTargetW[idx] != width || skiaGaneshTargetH[idx] != height) {
            final var oldTarget = skiaGaneshTargets[idx];
            skiaGaneshTargets[idx] = null;
            if (oldTarget != null) {
                deferCleanup(oldTarget::close);
            }
            var carrier = createImageCarrier(width, height, fmt, usage, 1);
            if (carrier == null) {
                return 0;
            }
            // One-time init transition UNDEFINED -> COLOR_ATTACHMENT_OPTIMAL (only on resize/startup!)
            transitionSwapchainImage(carrier.image(),
                    0 /* UNDEFINED */, 2 /* COLOR_ATTACHMENT_OPTIMAL */,
                    0, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT());
            skiaGaneshTargets[idx] = carrier;
            skiaGaneshTargetW[idx] = width;
            skiaGaneshTargetH[idx] = height;
            skiaGaneshTargetTexId[idx] = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance()
                    .bindSkiaGaneshOverlayView(idx, carrier.imageView());
        }
        if (skiaGaneshTargets[idx] == null || skiaGaneshTargetTexId[idx] <= 0) {
            return 0;
        }
        boolean submitted;
        var skiaProf = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long tSkiaG = skiaProf.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, "SkiaGanesh::compositeOffscreen");
        try {
            synchronized (QUEUE_LOCK) {
                submitted = net.chiretallyn.skia.SkiaVulkanContext.compositeOffscreenFrame(
                        skiaGaneshTargets[idx].image(),
                        width, height, fmt, usage,
                        swapchain.getGraphicsQueueFamily(),
                        overlay);
            }
        } finally {
            skiaProf.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, tSkiaG, "SkiaGanesh::compositeOffscreen");
        }
        return submitted ? skiaGaneshTargetTexId[idx] : 0;
    }

    private void dispatchRayTracingAndDenoiser(MemorySegment cmd, int imageIndex, Arena arena) {
        try {
            ShaderSystem shaderSys = ShaderSystem.getInstance();
            if (shaderSys.isFastRasterizationMode()) {
                return; // Mode 2 (Fast Meshlet Rasterization): terrain rendered directly via recordMeshletTerrainPass
            }
            if (shaderSys.isComputePtActiveMode()) {
                // Mode 1 (Software / Compute Path Tracing) or Mode 2 CPU-Weighted + Embree 4:
                // Dispatches 01_compute_pathtrace.spv + A-SVGF Denoiser + Glare + Post + Upscaler without HWRT!
                shaderSys.dispatchRayTracingAndDenoiser(cmd, null, arena);
                return;
            }
            if (!rayTracingEnabled || !userRayTracingEnabled) return;
            VulkanTLAS tlas = GpuEntityModelCompiler.getInstance().getActiveFrameTlas();
            if (tlas == null) {
                net.minecraft.client.Minecraft mc = null;
                try {
                    mc = net.minecraft.client.Minecraft.getInstance();
                } catch (Throwable ignored) {
                }
                if (mc != null && mc.level != null) {
                    tlas = getOrCreateFrameTlas();
                }
            }
            if (tlas != null && shaderSys.isRtReady()) {
                shaderSys.dispatchRayTracingAndDenoiser(cmd, tlas, arena);
            }
        } catch (VulkanException ve) {
            throw ve;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanContext] Ray/Path tracing dispatch skipped: {}", t.getMessage());
        }
    }

    private volatile int userLowLatencyProvider = 0; // 0=Auto (VKLL2/Reflex/XeLL), 1=NVIDIA Reflex/VKLL2, 2=Intel XeLL
    private volatile int userLowLatencyMode = 1;     // 0=Off, 1=On, 2=On+Boost

    public void configureLowLatency(int provider, int mode) {
        this.userLowLatencyProvider = Math.max(0, Math.min(2, provider));
        this.userLowLatencyMode = Math.max(0, Math.min(2, mode));
        configureLowLatency2SleepMode();
        VulkanDlssUpscaler.getInstance().configureReflex(
                this.userLowLatencyMode > 0 && this.userLowLatencyProvider != 2,
                this.userLowLatencyMode == 2);
    }

    public boolean isLowLatency2Supported() {
        return lowLatency2Enabled;
    }

    public int getGraphicsQueueFamily() {
        return physicalDeviceInfo != null ? physicalDeviceInfo.graphicsQueueFamily() : 0;
    }

    private void configureLowLatency2SleepMode() {
        if (!lowLatency2Enabled || mhSetLatencySleepModeNV == null || swapchain == null
                || swapchain.getSwapchain().equals(MemorySegment.NULL)) {
            return;
        }
        boolean enableNv = (userLowLatencyMode > 0) && (userLowLatencyProvider != 2);
        boolean boostNv = enableNv && (userLowLatencyMode == 2);
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment modeInfo = VkLatencySleepModeInfoNV.allocate(arena);
            VkLatencySleepModeInfoNV.sType(modeInfo, Vulkan.VK_STRUCTURE_TYPE_LATENCY_SLEEP_MODE_INFO_NV());
            VkLatencySleepModeInfoNV.pNext(modeInfo, MemorySegment.NULL);
            VkLatencySleepModeInfoNV.lowLatencyMode(modeInfo, enableNv ? Vulkan.VK_TRUE() : Vulkan.VK_FALSE());
            VkLatencySleepModeInfoNV.lowLatencyBoost(modeInfo, boostNv ? Vulkan.VK_TRUE() : Vulkan.VK_FALSE());
            VkLatencySleepModeInfoNV.minimumIntervalUs(modeInfo, 0);
            int res = (int) mhSetLatencySleepModeNV.invokeExact(device, swapchain.getSwapchain(), modeInfo);
            if (res == Vulkan.VK_SUCCESS()) {
                LOGGER.info("[VulkanContext] VK_NV_low_latency2 configured (mode={}, boost={}).", enableNv, boostNv);
            }
        } catch (Throwable ignored) {
        }
    }

    private void runLowLatency2Sleep(Arena arena) {
        if (userLowLatencyMode <= 0) {
            return;
        }
        boolean preferXell = (userLowLatencyProvider == 2) || !lowLatency2Enabled;
        if (!preferXell && mhLatencySleepNV != null && swapchain != null
                && !latencySleepSemaphore.equals(MemorySegment.NULL)) {
            try {
                long val = ++latencySleepSignalValue;
                MemorySegment sleepInfo = VkLatencySleepInfoNV.allocate(arena);
                VkLatencySleepInfoNV.sType(sleepInfo, Vulkan.VK_STRUCTURE_TYPE_LATENCY_SLEEP_INFO_NV());
                VkLatencySleepInfoNV.pNext(sleepInfo, MemorySegment.NULL);
                VkLatencySleepInfoNV.signalSemaphore(sleepInfo, latencySleepSemaphore);
                VkLatencySleepInfoNV.value(sleepInfo, val);
                int res = (int) mhLatencySleepNV.invokeExact(device, swapchain.getSwapchain(), sleepInfo);
                if (res == Vulkan.VK_SUCCESS()) {
                    MemorySegment waitInfo = VkSemaphoreWaitInfo.allocate(arena);
                    VkSemaphoreWaitInfo.sType(waitInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO());
                    VkSemaphoreWaitInfo.pNext(waitInfo, MemorySegment.NULL);
                    VkSemaphoreWaitInfo.flags(waitInfo, 0);
                    VkSemaphoreWaitInfo.semaphoreCount(waitInfo, 1);
                    VkSemaphoreWaitInfo.pSemaphores(waitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, latencySleepSemaphore.address()));
                    VkSemaphoreWaitInfo.pValues(waitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, val));
                    Vulkan.vkWaitSemaphores(device, waitInfo, 16_000_000L);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        // Fallback: Intel XeLL Vulkan probe / adaptive frame-pacing low-latency sleep
        if (userLowLatencyProvider == 0 || userLowLatencyProvider == 2) {
            VulkanXessUpscaler.getInstance().applyXellLowLatencyPacing(userLowLatencyMode, lastGpuFrameTimeMs);
        }
    }

    private void setLowLatency2Marker(Arena arena, long presentId, int marker) {
        if (!lowLatency2Enabled || mhSetLatencyMarkerNV == null || swapchain == null
                || swapchain.getSwapchain().equals(MemorySegment.NULL)) {
            return;
        }
        try {
            MemorySegment markerInfo = VkSetLatencyMarkerInfoNV.allocate(arena);
            VkSetLatencyMarkerInfoNV.sType(markerInfo, Vulkan.VK_STRUCTURE_TYPE_SET_LATENCY_MARKER_INFO_NV());
            VkSetLatencyMarkerInfoNV.pNext(markerInfo, MemorySegment.NULL);
            VkSetLatencyMarkerInfoNV.presentID(markerInfo, presentId);
            VkSetLatencyMarkerInfoNV.marker(markerInfo, marker);
            mhSetLatencyMarkerNV.invokeExact(device, swapchain.getSwapchain(), markerInfo);
        } catch (Throwable ignored) {
        }
    }

    public void deferCleanup(Runnable cleanupAction) {
        enqueueDeferredDestruction(cleanupAction);
    }

    private volatile boolean sleptBeforeInputThisFrame = false;

    /**
     * Runs VK_NV_low_latency2 sleep + SIMULATION_START marker BEFORE input polling (glfwPollEvents)
     * so mouse/keyboard state sampled for the frame is as fresh as possible.
     */
    public synchronized void runLowLatencySleepBeforeInput() {
        if (!initialized || deviceLost || windowMinimized || framebufferResized
                || windowWidth <= 0 || windowHeight <= 0
                || !lowLatency2Enabled || userLowLatencyMode <= 0 || swapchain == null) {
            return;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long nextFrameId = currentFrameIndex.get() + 1L;
            runLowLatency2Sleep(arena);
            setLowLatency2Marker(arena, nextFrameId, Vulkan.VK_LATENCY_MARKER_SIMULATION_START_NV());
            sleptBeforeInputThisFrame = true;
        } catch (Throwable ignored) {
        }
    }

    public boolean isAsyncComputeBlasActive() {
        // Default OFF on dedicated compute queues after live RTX 3060 A/B test proved Queue 2 async
        // BLAS triggers repeated nvlddmkm Event ID 153 resets & VK_ERROR_DEVICE_LOST (0.4 FPS),
        // while inline Queue 0 batched BLAS runs at 0.46-0.83 ms/frame with 0 errors and 45-50 FPS.
        boolean optIn = Boolean.getBoolean("jz.vkEnableAsyncBlas")
                || "1".equals(System.getenv("JZ_ENABLE_ASYNC_BLAS"));
        return optIn
                && !Boolean.getBoolean("jz.vkDisableAsyncBlas")
                && net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig.getInstance().asyncComputeBlasEnabled
                && physicalDeviceInfo != null
                && physicalDeviceInfo.dedicatedComputeQueue()
                && !computeCommandPool.equals(MemorySegment.NULL)
                && blasComputeCommandBuffers[0] != null
                && !blasComputeCommandBuffers[0].equals(MemorySegment.NULL)
                && timelineSemaphoreEnabled
                && !blasComputeTimelineSemaphore.equals(MemorySegment.NULL);
    }

    public int findMemoryType(int typeFilter, int properties) {
        if (physicalDeviceInfo == null || physicalDeviceInfo.device() == null) return -1;
        int mtCount = this.cachedMemTypeCount;
        if (mtCount <= 0) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
                Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDeviceInfo.device(), memProps);
                mtCount = Math.min(32, Math.max(0, VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps)));
                MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);
                for (int i = 0; i < mtCount; i++) {
                    cachedMemTypePropertyFlags[i] = VkMemoryType.propertyFlags(VkMemoryType.asSlice(memTypes, i));
                }
                this.cachedMemTypeCount = mtCount;
            }
        }
        for (int i = 0; i < mtCount; i++) {
            if ((typeFilter & (1 << i)) != 0 && (cachedMemTypePropertyFlags[i] & properties) == properties) {
                return i;
            }
        }
        return -1;
    }

    public record StreamingBufferAllocation(
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier carrier,
            boolean usedRebar,
            long reservedRebarBytes
    ) {}

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier createBufferCarrier(
            long sizeBytes, int usageFlags, int propertyFlags) {
        return createBufferCarrier(sizeBytes, usageFlags, propertyFlags, false);
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier createBufferCarrier(
            long sizeBytes, int usageFlags, int propertyFlags, boolean concurrentTransferGraphics) {
        return createBufferCarrierInternal(sizeBytes, usageFlags, propertyFlags, propertyFlags, false, concurrentTransferGraphics).carrier();
    }

    /**
     * Opportunistically allocates a streaming/dynamic buffer in Resizable BAR VRAM
     * ({@code DEVICE_LOCAL | HOST_VISIBLE | HOST_COHERENT}) when present and within safe budget,
     * transparently falling back to standard {@code HOST_VISIBLE | HOST_COHERENT} system RAM.
     */
    public StreamingBufferAllocation allocateStreamingBuffer(long sizeBytes, int usageFlags) {
        return createBufferCarrierInternal(sizeBytes, usageFlags, 1 | 2 | 4, 2 | 4, true, false);
    }

    /**
     * Submits rendering commands and presents the rendered frame to the swapchain.
     */
    public synchronized void endFrame(int imageIndex) {
        throwIfDeviceLostFailFast();
        if (!initialized || swapchain == null || imageIndex < 0 || deviceLost) return;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long presentId = currentFrameIndex.get() + 1L;
            if (lowLatency2Enabled) {
                setLowLatency2Marker(arena, presentId, 1 /* SIMULATION_END */);
                setLowLatency2Marker(arena, presentId, 2 /* RENDERSUBMIT_START */);
            }

            // 0. Zero-Stall Pipelined Skia Ganesh Offscreen Overlay Submit (BEFORE main cmd submit on Queue 0!)
            //    Submits Ganesh asynchronously (syncCpu=0) into double-buffered offscreen VkImage[currentFrame];
            //    VulkanDrawBridge.flush barriers & composites it inline inside the main render pass!
            net.chiretallyn.skia.SkiaSurface skiaOverlay = net.chiretallyn.skia.SkiaVulkanContext.consumePendingSwapchainOverlay();
            if (skiaOverlay != null && net.chiretallyn.skia.SkiaVulkanContext.isAvailable()) {
                int ganeshTexId = prepareAndSubmitSkiaGaneshOffscreen(currentFrame, windowWidth, windowHeight, skiaOverlay);
                if (ganeshTexId > 0 && skiaGaneshTargets[currentFrame] != null) {
                    VulkanDrawBridge.getInstance().setSkiaGaneshOverlay(
                            ganeshTexId, skiaGaneshTargets[currentFrame].image().address());
                }
            }

            MemorySegment cmd = commandBuffers[currentFrame];
            long cmdAddr = cmd.address();
            VulkanFastCmd.resetCommandBuffer(cmdAddr, 0);

            MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
            VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
            VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
            VkCommandBufferBeginInfo.flags(beginInfo, 1 /* VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT */);
            VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);
            VulkanFastCmd.beginCommandBuffer(cmdAddr, beginInfo.address());

            VulkanBatchCallScheduler.getInstance().beginFrame();
            long pendingAsyncComputeSignalVal = 0L;
            boolean recordedTimestamps = false;
            VulkanGpuProfiler gpuProf = VulkanGpuProfiler.getInstance();
            if (imageIndex < swapchain.getImages().size()) {
                try {
                    gpuProf.resetFrameSlot(cmdAddr, currentFrame);
                    gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.TOTAL_FRAME);
                    // 1. Batched ZERO-STALL deferred texture uploads (1 pre-barrier + N copies + 1 post-barrier)
                    var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                    if (texMgr.hasPendingUploads()) {
                        gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.TEX_UPLOAD);
                        try {
                            texMgr.recordPendingUploads(cmd);
                        } finally {
                            gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.TEX_UPLOAD);
                        }
                    }

                    boolean playingIntroVideo = net.chiretallyn.jing_zero.video.VulkanIntroVideoPlayer.getInstance().isPlaying();
                    if (playingIntroVideo) {
                        net.chiretallyn.jing_zero.video.VulkanIntroVideoPlayer.getInstance().recordPresentFrame(
                                cmd, arena, swapchain.getImages().get(imageIndex), windowWidth, windowHeight);
                    } else {
                    // 1.5. Async Compute Queue Pass (DIBSS Culling + Distant Horizons 64x64 SVO LOD):
                    //      Dispatches on dedicated Compute Queue (Queue 2) + VkTimelineSemaphore when available!
                    var dibssGpu = net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.getInstance();
                    var dhEngine = net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance();
                    boolean hasAsyncComputeWork = dibssGpu.hasQueuedComputeDispatch() || dhEngine.hasPendingGpuDispatch();
                        long nvtxComp = beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, "JZ::AsyncCompute", NVTX_LBL_ASYNC_COMPUTE);
                    try {
                        if (hasAsyncComputeWork
                                && physicalDeviceInfo.dedicatedComputeQueue()
                                && !computeCommandPool.equals(MemorySegment.NULL)
                                && computeCommandBuffers[currentFrame] != null
                                && !computeCommandBuffers[currentFrame].equals(MemorySegment.NULL)
                                && timelineSemaphoreEnabled
                                && !computeTimelineSemaphore.equals(MemorySegment.NULL)) {
                            MemorySegment cCmd = computeCommandBuffers[currentFrame];
                            long cCmdAddr = cCmd.address();
                            VulkanFastCmd.resetCommandBuffer(cCmdAddr, 0);
                            VulkanFastCmd.beginCommandBuffer(cCmdAddr, beginInfo.address());
                            boolean dispatchedDibss = dibssGpu.hasQueuedComputeDispatch() && dibssGpu.flushQueuedComputePass(cCmd);
                            boolean dispatchedDh = dhEngine.hasPendingGpuDispatch() && dhEngine.recordPendingGpuCompute(cCmd, arena, currentFrame);
                            VulkanFastCmd.endCommandBuffer(cCmdAddr);
                            if (dispatchedDibss || dispatchedDh) {
                                long targetVal = ++computeTimelineValue;
                                MemorySegment pSigVals = arena.allocateFrom(ValueLayout.JAVA_LONG, targetVal);
                                MemorySegment compTimeline = VkTimelineSemaphoreSubmitInfo.allocate(arena);
                                VkTimelineSemaphoreSubmitInfo.sType(compTimeline, Vulkan.VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO());
                                VkTimelineSemaphoreSubmitInfo.pNext(compTimeline, MemorySegment.NULL);
                                VkTimelineSemaphoreSubmitInfo.waitSemaphoreValueCount(compTimeline, 0);
                                VkTimelineSemaphoreSubmitInfo.pWaitSemaphoreValues(compTimeline, MemorySegment.NULL);
                                VkTimelineSemaphoreSubmitInfo.signalSemaphoreValueCount(compTimeline, 1);
                                VkTimelineSemaphoreSubmitInfo.pSignalSemaphoreValues(compTimeline, pSigVals);

                                MemorySegment compSubmit = VkSubmitInfo.allocate(arena);
                                VkSubmitInfo.sType(compSubmit, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
                                VkSubmitInfo.pNext(compSubmit, compTimeline);
                                VkSubmitInfo.waitSemaphoreCount(compSubmit, 0);
                                VkSubmitInfo.pWaitSemaphores(compSubmit, MemorySegment.NULL);
                                VkSubmitInfo.pWaitDstStageMask(compSubmit, MemorySegment.NULL);
                                VkSubmitInfo.commandBufferCount(compSubmit, 1);
                                VkSubmitInfo.pCommandBuffers(compSubmit, arena.allocateFrom(ValueLayout.JAVA_LONG, cCmdAddr));
                                VkSubmitInfo.signalSemaphoreCount(compSubmit, 1);
                                VkSubmitInfo.pSignalSemaphores(compSubmit, arena.allocateFrom(ValueLayout.JAVA_LONG, computeTimelineSemaphore.address()));
                                synchronized (computeQueueLock) {
                                    int cRes = Vulkan.vkQueueSubmit(computeQueue, 1, compSubmit, MemorySegment.NULL);
                                    if (cRes == Vulkan.VK_SUCCESS()) {
                                        pendingAsyncComputeSignalVal = targetVal;
                                        computeSlotTimelineValue[currentFrame] = targetVal;
                                        if (dispatchedDh) {
                                            dhEngine.markGpuComputeSubmitted(currentFrame, targetVal, true);
                                        }
                                    } else if (cRes == -4 /* VK_ERROR_DEVICE_LOST */) {
                                        markDeviceLost("Async compute queue vkQueueSubmit (DIBSS/DH) returned VK_ERROR_DEVICE_LOST");
                                    } else {
                                        LOGGER.error("[VulkanContext] Async compute queue vkQueueSubmit (DIBSS/DH) failed: {} ({})",
                                                VulkanException.describeVkResult(cRes), cRes);
                                        if (VulkanException.isFatalVkResult(cRes) && isFailFastEnabled()) {
                                            throw failFatalVkCall(cRes, "vkQueueSubmit(AsyncCompute:DIBSS/DH)", "Async compute queue submit failed");
                                        }
                                    }
                                }
                            }
                        } else if (hasAsyncComputeWork) {
                            gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.ASYNC_COMPUTE);
                            try {
                                if (dibssGpu.hasQueuedComputeDispatch()) {
                                    dibssGpu.flushQueuedComputePass(cmd);
                                }
                                if (dhEngine.hasPendingGpuDispatch() && dhEngine.recordPendingGpuCompute(cmd, arena, currentFrame)) {
                                    dhEngine.markGpuComputeSubmitted(currentFrame, currentFrameIndex.get() + 1L, false);
                                }
                            } finally {
                                gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.ASYNC_COMPUTE);
                            }
                        }
                    } finally {
                        endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, "JZ::AsyncCompute", nvtxComp);
                    }
                        // 2. Flush all deferred chunk/entity DMA copies in ONE batched Queue 1 submit,
                        //    then run batched ZERO-STALL BLAS builds + async static BLAS compactions:
                    //    When Async Compute BLAS is enabled on a dedicated Compute Queue (Queue 2), static terrain
                    //    OMM/BLAS/Compactions execute 100% asynchronously on Queue 2 (waits GPU-to-GPU on Queue 1 DMA,
                    //    signals blasComputeTimelineSemaphore -> 0.00ms stall on Queue 0!), while Queue 0 runs ONLY
                    //    urgent 0-latency dynamic entities / local player block edits!
                        var blasMgr = net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance();
                        long flushedDmaTicket = dmaEngine.flushDeferredCopies(this);
                        if (flushedDmaTicket > 0L) {
                            blasMgr.trackPendingDmaTimeline(flushedDmaTicket);
                        }
                        boolean canAsyncBlas = isAsyncComputeBlasActive();
                        boolean hasQueue0BlasWork = canAsyncBlas ? blasMgr.hasUrgentInlineWork() : blasMgr.hasAnyWork();
                        long nvtxBlas = beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "JZ::BlasBuild", NVTX_LBL_BLAS_BUILD);
                        if (hasQueue0BlasWork) {
                        gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.BLAS_BUILD);
                        }
                    try {
                        if (canAsyncBlas) {
                            pollCompletedAsyncBlasNonBlocking(arena);
                            if (blasMgr.hasAsyncStaticWork()) {
                                MemorySegment bCmd = blasComputeCommandBuffers[currentFrame];
                                long bCmdAddr = bCmd.address();
                                VulkanFastCmd.resetCommandBuffer(bCmdAddr, 0);
                                VulkanFastCmd.beginCommandBuffer(bCmdAddr, beginInfo.address());
                                long targetBlasVal = blasComputeTimelineValue + 1L;
                                var asyncRes = blasMgr.recordAsyncComputeStaticBatch(bCmd, arena, currentFrame, targetBlasVal);
                                VulkanFastCmd.endCommandBuffer(bCmdAddr);
                                if (asyncRes.hasWork()) {
                                    long reqDmaVal = asyncRes.requiredDmaTimelineVal();
                                    MemorySegment dmaSem = (reqDmaVal > 0L && dmaEngine.isInitialized())
                                            ? dmaEngine.getTimelineSemaphore() : MemorySegment.NULL;
                                    boolean waitDmaOnQ2 = (reqDmaVal > 0L && dmaSem != null && !dmaSem.equals(MemorySegment.NULL));

                                    MemorySegment bTimeline = VkTimelineSemaphoreSubmitInfo.allocate(arena);
                                    VkTimelineSemaphoreSubmitInfo.sType(bTimeline, Vulkan.VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO());
                                    VkTimelineSemaphoreSubmitInfo.pNext(bTimeline, MemorySegment.NULL);
                                    VkTimelineSemaphoreSubmitInfo.waitSemaphoreValueCount(bTimeline, waitDmaOnQ2 ? 1 : 0);
                                    VkTimelineSemaphoreSubmitInfo.pWaitSemaphoreValues(bTimeline,
                                            waitDmaOnQ2 ? arena.allocateFrom(ValueLayout.JAVA_LONG, reqDmaVal) : MemorySegment.NULL);
                                    VkTimelineSemaphoreSubmitInfo.signalSemaphoreValueCount(bTimeline, 1);
                                    VkTimelineSemaphoreSubmitInfo.pSignalSemaphoreValues(bTimeline,
                                            arena.allocateFrom(ValueLayout.JAVA_LONG, targetBlasVal));

                                    MemorySegment bSubmit = VkSubmitInfo.allocate(arena);
                                    VkSubmitInfo.sType(bSubmit, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
                                    VkSubmitInfo.pNext(bSubmit, bTimeline);
                                    VkSubmitInfo.waitSemaphoreCount(bSubmit, waitDmaOnQ2 ? 1 : 0);
                                    VkSubmitInfo.pWaitSemaphores(bSubmit,
                                            waitDmaOnQ2 ? arena.allocateFrom(ValueLayout.JAVA_LONG, dmaSem.address()) : MemorySegment.NULL);
                                    VkSubmitInfo.pWaitDstStageMask(bSubmit,
                                            waitDmaOnQ2 ? arena.allocateFrom(ValueLayout.JAVA_INT,
                                                    0x02000000 /* AS_BUILD */ | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT())
                                                    : MemorySegment.NULL);
                                    VkSubmitInfo.commandBufferCount(bSubmit, 1);
                                    VkSubmitInfo.pCommandBuffers(bSubmit, arena.allocateFrom(ValueLayout.JAVA_LONG, bCmdAddr));
                                    VkSubmitInfo.signalSemaphoreCount(bSubmit, 1);
                                    VkSubmitInfo.pSignalSemaphores(bSubmit,
                                            arena.allocateFrom(ValueLayout.JAVA_LONG, blasComputeTimelineSemaphore.address()));

                                    synchronized (computeQueueLock) {
                                        int bRes = Vulkan.vkQueueSubmit(computeQueue, 1, bSubmit, MemorySegment.NULL);
                                        if (bRes == Vulkan.VK_SUCCESS()) {
                                            blasComputeTimelineValue = targetBlasVal;
                                            blasComputeSlotTimelineValue[currentFrame] = targetBlasVal;
                                        } else if (bRes == -4 /* VK_ERROR_DEVICE_LOST */) {
                                            markDeviceLost("Async compute BLAS queue vkQueueSubmit returned VK_ERROR_DEVICE_LOST");
                                        } else {
                                            LOGGER.error("[VulkanContext] Async compute BLAS queue vkQueueSubmit failed: {} ({})",
                                                    VulkanException.describeVkResult(bRes), bRes);
                                            if (VulkanException.isFatalVkResult(bRes) && isFailFastEnabled()) {
                                                throw failFatalVkCall(bRes, "vkQueueSubmit(AsyncCompute:BLAS)", "Async compute BLAS queue submit failed");
                                            }
                                        }
                                    }
                                }
                            }
                            // Queue 0 handles ONLY urgent 0-frame-latency local edits & dynamic entities!
                            if (hasQueue0BlasWork) {
                                blasMgr.recordBatchedBuildsAndCompactions(cmd, arena, true);
                            }
                        } else if (hasQueue0BlasWork) {
                            blasMgr.recordBatchedBuildsAndCompactions(cmd, arena, false);
                        }
                    } finally {
                        if (hasQueue0BlasWork) {
                            gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.BLAS_BUILD);
                        }
                        endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "JZ::BlasBuild", nvtxBlas);
                    }
                        // 2.5. Real 3-Mode Meshlet Pass Routing:
                        //   Mode 0 (HWRT) & Mode 1 (Compute PT): 4-MRT Hybrid Meshlet Primary G-Buffer + Sun Shadow Map
                        //   Mode 2 (Fast Rasterization): Hardware Sun Shadow Map (keeps meshlets queued for DrawBridge forward terrain pass!)
                        var ssMode = ShaderSystem.getInstance();
                        boolean runHybridGbufForRtOrPt = meshShaderEnabled && !ssMode.isFastRasterizationMode()
                                && ((rayTracingEnabled && userRayTracingEnabled) || ssMode.isComputePtActiveMode());
                        boolean runFastRasterShadow = meshShaderEnabled && ssMode.isFastRasterizationMode();
                        if (runHybridGbufForRtOrPt) {
                        var gPipe = VulkanGraphicsPipeline.getInstance();
                        long nvtxGbuf = beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, "JZ::HybridMeshletGBuf", NVTX_LBL_HYBRID_GBUF);
                        gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.MESHLET_GBUF);
                        boolean gbufDrew = false;
                        try {
                            gbufDrew = gPipe.recordHybridMeshletGbufferPass(cmd, windowWidth, windowHeight, true);
                        } finally {
                            gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.MESHLET_GBUF);
                            endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, "JZ::HybridMeshletGBuf", nvtxGbuf);
                        }
                        if (gbufDrew) {
                            gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.MESHLET_SHADOW);
                            try {
                                gPipe.recordMeshletSunShadowPass(cmd);
                            } finally {
                                gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.MESHLET_SHADOW);
                            }
                        }
                        gPipe.clearQueuedMeshlets();
                        } else if (runFastRasterShadow) {
                            var gPipe = VulkanGraphicsPipeline.getInstance();
                            if (gPipe.hasQueuedMeshlets()) {
                                gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.MESHLET_SHADOW);
                                try {
                                    gPipe.recordMeshletSunShadowPass(cmd);
                                } finally {
                                    gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.MESHLET_SHADOW);
                                }
                            }
                    }
                    // 3. Hardware Ray Tracing + A-SVGF Denoiser + Optical Glare + Upscaler
                        long nvtxRt = beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "JZ::HWRT_Trace", NVTX_LBL_HWRT);
                    try {
                        dispatchRayTracingAndDenoiser(cmd, imageIndex, arena);
                    } finally {
                        endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "JZ::HWRT_Trace", nvtxRt);
                    }
                    // 4. Coalesced Graphics DrawBridge + Zero-Stall Skia 2D Composite + PRESENT_SRC_KHR transition
                        long nvtxDraw = beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, "JZ::DrawBridge_Flush", NVTX_LBL_DRAW_BRIDGE);
                        gpuProf.beginPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.DRAWBRIDGE_2D);
                    try {
                        VulkanDrawBridge.getInstance().flush(cmd, imageIndex, windowWidth, windowHeight);
                    } finally {
                        gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.DRAWBRIDGE_2D);
                        endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, "JZ::DrawBridge_Flush", nvtxDraw);
                    }
                    }
                    gpuProf.endPass(cmd, currentFrame, VulkanGpuProfiler.GpuPass.TOTAL_FRAME);
                    if (timestampsSupported && !timestampQueryPool.equals(MemorySegment.NULL)) {
                        recordedTimestamps = true;
                    }
                } catch (VulkanException ve) {
                    throw ve;
                } catch (Throwable t) {
                    LOGGER.error("[VulkanContext] Error flushing frame in frame {}: ", currentFrame, t);
                }
            }
            VulkanBatchCallScheduler.getInstance().endFrame();

            VulkanFastCmd.endCommandBuffer(cmdAddr);

            MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
            VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());

            // 3-Queue GPU-to-GPU Synchronization:
            //   - Binary wait: imageAvailableSemaphores[currentFrame]
            //   - Optional Queue 2 Async Compute Timeline Semaphore (DIBSS / Hi-Z / DH SVO)
            //   - Optional Queue 1 Transfer DMA Timeline Semaphore (VulkanDmaEngine BLAS vertex/index uploads)
            MemorySegment dmaSem = pendingDmaWaitSemaphore;
            long dmaVal = pendingDmaWaitValue;
            int dmaStage = pendingDmaWaitStageMask;
            pendingDmaWaitSemaphore = MemorySegment.NULL;
            pendingDmaWaitValue = 0L;
            pendingDmaWaitStageMask = 0;

            boolean waitCompute = (pendingAsyncComputeSignalVal > 0L && !computeTimelineSemaphore.equals(MemorySegment.NULL));
            boolean waitDma = (dmaVal > 0L && dmaSem != null && !dmaSem.equals(MemorySegment.NULL));
            int waitCount = 1 + (waitCompute ? 1 : 0) + (waitDma ? 1 : 0);

            MemorySegment pWaitSems = arena.allocate(MemoryLayout.sequenceLayout(waitCount, ValueLayout.JAVA_LONG));
            MemorySegment pWaitStages = arena.allocate(MemoryLayout.sequenceLayout(waitCount, ValueLayout.JAVA_INT));
            MemorySegment pWaitVals = arena.allocate(MemoryLayout.sequenceLayout(waitCount, ValueLayout.JAVA_LONG));
            int wi = 0;
            pWaitSems.setAtIndex(ValueLayout.JAVA_LONG, wi, imageAvailableSemaphores[currentFrame].address());
            int swapWaitStage = net.chiretallyn.jing_zero.video.VulkanIntroVideoPlayer.getInstance().isPlaying()
                    ? (Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT() | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT())
                    : Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT();
            pWaitStages.setAtIndex(ValueLayout.JAVA_INT, wi, swapWaitStage);
            pWaitVals.setAtIndex(ValueLayout.JAVA_LONG, wi, 0L);
            wi++;
            if (waitCompute) {
                pWaitSems.setAtIndex(ValueLayout.JAVA_LONG, wi, computeTimelineSemaphore.address());
                pWaitStages.setAtIndex(ValueLayout.JAVA_INT, wi,
                        Vulkan.VK_PIPELINE_STAGE_VERTEX_INPUT_BIT()
                                | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                                | Vulkan.VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT());
                pWaitVals.setAtIndex(ValueLayout.JAVA_LONG, wi, pendingAsyncComputeSignalVal);
                wi++;
            }
            if (waitDma) {
                pWaitSems.setAtIndex(ValueLayout.JAVA_LONG, wi, dmaSem.address());
                pWaitStages.setAtIndex(ValueLayout.JAVA_INT, wi,
                        dmaStage != 0 ? dmaStage : (0x02000000 | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT()));
                pWaitVals.setAtIndex(ValueLayout.JAVA_LONG, wi, dmaVal);
                wi++;
            }

            MemorySegment submitPNext = MemorySegment.NULL;
            if (lowLatency2Enabled) {
                MemorySegment latSub = VkLatencySubmissionPresentIdNV.allocate(arena);
                VkLatencySubmissionPresentIdNV.sType(latSub, Vulkan.VK_STRUCTURE_TYPE_LATENCY_SUBMISSION_PRESENT_ID_NV());
                VkLatencySubmissionPresentIdNV.pNext(latSub, submitPNext);
                VkLatencySubmissionPresentIdNV.presentID(latSub, presentId);
                submitPNext = latSub;
            }
            if (waitCompute || waitDma) {
                MemorySegment pSigVals = arena.allocateFrom(ValueLayout.JAVA_LONG, 0L);
                MemorySegment timelineWait = VkTimelineSemaphoreSubmitInfo.allocate(arena);
                VkTimelineSemaphoreSubmitInfo.sType(timelineWait, Vulkan.VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO());
                VkTimelineSemaphoreSubmitInfo.pNext(timelineWait, submitPNext);
                VkTimelineSemaphoreSubmitInfo.waitSemaphoreValueCount(timelineWait, waitCount);
                VkTimelineSemaphoreSubmitInfo.pWaitSemaphoreValues(timelineWait, pWaitVals);
                VkTimelineSemaphoreSubmitInfo.signalSemaphoreValueCount(timelineWait, 1);
                VkTimelineSemaphoreSubmitInfo.pSignalSemaphoreValues(timelineWait, pSigVals);
                submitPNext = timelineWait;
            }
            VkSubmitInfo.pNext(submitInfo, submitPNext);
            VkSubmitInfo.waitSemaphoreCount(submitInfo, waitCount);
            VkSubmitInfo.pWaitSemaphores(submitInfo, pWaitSems);
            VkSubmitInfo.pWaitDstStageMask(submitInfo, pWaitStages);

            // Command buffer
            VkSubmitInfo.commandBufferCount(submitInfo, 1);
            MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
            pCmd.set(ValueLayout.JAVA_LONG, 0, cmd.address());
            VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

            // Signal Render Finished
            MemorySegment presentSem = (renderFinishedSemaphores.length > 0)
                    ? ((imageIndex >= 0 && imageIndex < renderFinishedSemaphores.length)
                        ? renderFinishedSemaphores[imageIndex]
                        : renderFinishedSemaphores[currentFrame % renderFinishedSemaphores.length])
                    : MemorySegment.NULL;
            if (presentSem == null || presentSem.equals(MemorySegment.NULL)) {
                LOGGER.warn("[VulkanContext] Missing renderFinished semaphore for image {}; queueing swapchain recreate.", imageIndex);
                framebufferResized = true;
                return;
            }
            VkSubmitInfo.signalSemaphoreCount(submitInfo, 1);
            MemorySegment pSignal = arena.allocate(Vulkan.C_POINTER);
            pSignal.set(ValueLayout.JAVA_LONG, 0, presentSem.address());
            VkSubmitInfo.pSignalSemaphores(submitInfo, pSignal);

            int res;
            long sbStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().begin(
                    net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_QUEUE_SUBMIT);
            synchronized (QUEUE_LOCK) {
                res = Vulkan.vkQueueSubmit(graphicsQueue, 1, submitInfo, inFlightFences[currentFrame]);
            }
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                    net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_QUEUE_SUBMIT, sbStart);
            if (lowLatency2Enabled) {
                setLowLatency2Marker(arena, presentId, 3 /* RENDERSUBMIT_END */);
            }
            if (res != Vulkan.VK_SUCCESS()) {
                if (res == Vulkan.VK_ERROR_DEVICE_LOST()) {
                    markDeviceLost("vkQueueSubmit returned VK_ERROR_DEVICE_LOST");
                } else {
                    LOGGER.error("[VulkanContext] Failed submitting graphics queue: {} ({}) (skipping present to avoid unsignaled semaphore wait).",
                            VulkanException.describeVkResult(res), res);
                    if (VulkanException.isFatalVkResult(res) && isFailFastEnabled()) {
                        throw failFatalVkCall(res, "vkQueueSubmit(Graphics)", "Graphics queue submission failed");
                    }
                }
                return;
            }
            slotFenceSubmitted[currentFrame] = true;
            long submitNowNs = System.nanoTime();
            if (recordedTimestamps) {
                slotFrameIntervalNs[currentFrame] = (prevSubmitWallNs > 0L) ? (submitNowNs - prevSubmitWallNs) : 16_666_667L;
                slotHasPendingTimestamps[currentFrame] = true;
            }
            prevSubmitWallNs = submitNowNs;
            // Swapchain image is ALWAYS already transitioned to PRESENT_SRC_KHR inside cmd;
            // ZERO post-submit vkWaitForFences stalls! Full CPU-GPU pipelining preserved!
            VulkanDrawBridge.getInstance().consumeLeftSwapchainInColorAttachment();

            // Present frame
            if (lowLatency2Enabled) {
                setLowLatency2Marker(arena, presentId, 4 /* PRESENT_START */);
            }
            long nvtxPres = beginVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, "JZ::QueuePresent", NVTX_LBL_PRESENT);
            long prStart = System.nanoTime();
            try {
                synchronized (QUEUE_LOCK) {
                    res = swapchain.present(presentQueue, presentSem, imageIndex);
                    if (res == Vulkan.VK_SUCCESS() || res == Vulkan.VK_SUBOPTIMAL_KHR()) {
                        this.lastPresentedImageIndex = imageIndex;
                    }
                }
            } finally {
                net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                        net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_PRESENT, prStart);
                endVkPhase(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, "JZ::QueuePresent", nvtxPres);
            }
            if (lowLatency2Enabled) {
                setLowLatency2Marker(arena, presentId, 5 /* PRESENT_END */);
            }
            if (res == Vulkan.VK_ERROR_DEVICE_LOST()) {
                markDeviceLost("vkQueuePresentKHR returned VK_ERROR_DEVICE_LOST");
                return;
            }
            if (res == Vulkan.VK_ERROR_OUT_OF_DATE_KHR()
                    || res == Vulkan.VK_SUBOPTIMAL_KHR()
                    || res == Vulkan.VK_ERROR_SURFACE_LOST_KHR()
                    || res == Vulkan.VK_ERROR_FULL_SCREEN_EXCLUSIVE_MODE_LOST_EXT()
                    || framebufferResized) {
                framebufferResized = true;
                recreateSwapchainAndTargetsLocked();
            }

            long totalFrames = currentFrameIndex.getAndIncrement();
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().markFramePresent();
            var pmEnd = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
            pmEnd.setCounter(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, "GpuFrameTimeMs", lastGpuFrameTimeMs);
            pmEnd.endFrame(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN);
            slotSubmittedFrame[currentFrame] = totalFrames;
            if (totalFrames > 0 && totalFrames % 300 == 0) {
                LOGGER.info("[VulkanContext] In-Flight Frame #{} presented cleanly to swapchain (Window: {}x{}, GpuTime: {} ms, GpuOverhead: {}%) | {}.",
                        totalFrames, windowWidth, windowHeight,
                        String.format("%.3f", lastGpuFrameTimeMs), String.format("%.1f", engineGpuOverheadPercent),
                        net.chiretallyn.jing_zero.memory.LwjglZeroGuard.summary());
            }
            currentFrame = (currentFrame + 1) % MAX_FRAMES_IN_FLIGHT;
            net.chiretallyn.jing_zero.memory.JZMemoryEngine.onFrameEnd();
            if (totalFrames > 0L && (totalFrames % 60L) == 0L) {
                net.chiretallyn.jing_zero.memory.VulkanVramCleaner.evaluateAdaptiveBackpressure();
            }
        }
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createImageCarrier(
            int width, int height, int format, int usageFlags, int propertyFlags) {
        return createImageCarrier(width, height, format, usageFlags, propertyFlags, 1);
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createImageCarrier(
            int width, int height, int format, int usageFlags, int propertyFlags, int mipLevels) {
        return createImageCarrierInternal(width, height, format, usageFlags, propertyFlags, mipLevels, false);
    }

    /**
     * Allocates a full-screen render target or Streamline/DLSS interop {@code VkImage} backed by
     * dedicated offset-0 {@code VkDeviceMemory} (guarantees NVIDIA DCC &amp; Streamline {@code sl::Resource} safety).
     */
    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createDedicatedImageCarrier(
            int width, int height, int format, int usageFlags, int propertyFlags, int mipLevels) {
        return createImageCarrierInternal(width, height, format, usageFlags, propertyFlags, mipLevels, true);
    }

    /**
     * Cleans up all Vulkan resources in reverse dependency order.
     */
    public synchronized void destroy() {
        if (!initialized) return;

        LOGGER.info("[VulkanContext] Shutting down Bare-Metal Vulkan subsystem...");
        if (!device.equals(MemorySegment.NULL)) {
            Vulkan.vkDeviceWaitIdle(device);
        }

        // Drain all deferred actions after vkDeviceWaitIdle
        drainAllDeferredActions();
        net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance().destroy();
        if (frameTlas != null) {
            frameTlas.destroy();
            frameTlas = null;
        }

        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            if (inFlightFences[i] != null && !inFlightFences[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyFence(device, inFlightFences[i], vkAlloc);
            }
            if (imageAvailableSemaphores[i] != null && !imageAvailableSemaphores[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySemaphore(device, imageAvailableSemaphores[i], vkAlloc);
            }
        }
        for (int i = 0; i < renderFinishedSemaphores.length; i++) {
            if (renderFinishedSemaphores[i] != null && !renderFinishedSemaphores[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySemaphore(device, renderFinishedSemaphores[i], vkAlloc);
            }
        }
        renderFinishedSemaphores = new MemorySegment[0];
        if (oneShotFence != null && !oneShotFence.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyFence(device, oneShotFence, vkAlloc);
            oneShotFence = MemorySegment.NULL;
        }
        if (computeTimelineSemaphore != null && !computeTimelineSemaphore.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySemaphore(device, computeTimelineSemaphore, vkAlloc);
            computeTimelineSemaphore = MemorySegment.NULL;
        }
        if (blasComputeTimelineSemaphore != null && !blasComputeTimelineSemaphore.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySemaphore(device, blasComputeTimelineSemaphore, vkAlloc);
            blasComputeTimelineSemaphore = MemorySegment.NULL;
        }
        if (latencySleepSemaphore != null && !latencySleepSemaphore.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySemaphore(device, latencySleepSemaphore, vkAlloc);
            latencySleepSemaphore = MemorySegment.NULL;
        }
        try {
            net.chiretallyn.jing_zero.video.VulkanIntroVideoPlayer.getInstance().stopAndRelease();
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            if (skiaGaneshTargets[i] != null) {
                try { skiaGaneshTargets[i].close(); } catch (Throwable ignored) {}
                skiaGaneshTargets[i] = null;
                skiaGaneshTargetW[i] = 0;
                skiaGaneshTargetH[i] = 0;
                skiaGaneshTargetTexId[i] = 0;
            }
        }
        VulkanGpuProfiler.getInstance().shutdown();
        if (timestampQueryPool != null && !timestampQueryPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyQueryPool(device, timestampQueryPool, vkAlloc);
            timestampQueryPool = MemorySegment.NULL;
        }
        timestampsSupported = false;
        net.chiretallyn.jing_zero.hardware.HardwareMonitor.vulkanTimestampActive = false;
        net.chiretallyn.jing_zero.hardware.HardwareMonitor.gameGpuOverhead = 0f;
        net.chiretallyn.jing_zero.hardware.HardwareMonitor.vulkanGpuFrameTimeMs = 0f;

        if (computeCommandPool != null && !computeCommandPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyCommandPool(device, computeCommandPool, vkAlloc);
            computeCommandPool = MemorySegment.NULL;
        }
        if (commandPool != null && !commandPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyCommandPool(device, commandPool, vkAlloc);
            commandPool = MemorySegment.NULL;
        }

        net.chiretallyn.skia.SkiaVulkanContext.destroy();

        if (swapchain != null) {
            swapchain.destroy();
            swapchain = null;
        }

        try {
            net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().clearAllMeshes();
            net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().clearMacroColumns();
        } catch (Throwable ignored) {
        }
        try {
            net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance().destroy();
        } catch (Throwable ignored) {
        }
        try {
            net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager.getInstance().shutdown();
        } catch (Throwable ignored) {}
        try {
            net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance().clearPendingQueues();
        } catch (Throwable ignored) {}
        if (frameTlas != null) {
            try { frameTlas.destroy(); } catch (Throwable ignored) {}
            frameTlas = null;
        }
        VulkanDrawBridge.getInstance().destroyBuffers();
        net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.getInstance().destroy();
        net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance().destroy();
        net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance().destroy();
        ShaderSystem.getInstance().destroy(device);
        net.chiretallyn.jing_zero.shader.OidnPhotoDenoiser.getInstance().destroy();
        VulkanDlssUpscaler.getInstance().destroy();
        net.chiretallyn.jing_zero.shader.ShadercCompiler.shutdown();
        VulkanGraphicsPipeline.getInstance().destroy();
        VulkanHiZPyramid.getInstance().destroy();
        VulkanPipelineCacheManager.getInstance().saveAndDestroy(device);
        net.chiretallyn.jing_zero.ui.SkiaImagePipeline.getInstance().clearCaches();
        try {
            net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance().destroy();
        } catch (Throwable ignored) {
        }
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().destroy();
        Vulkan2DRenderer.getInstance().destroyBuffer();
        dmaEngine.destroy();
        // Drain all deferred GPU cleanup actions BEFORE VMA/Slab teardown so VMA sees ~0 leaked allocations!
        drainAllDeferredActions();
        // Disarm GC Cleaner BEFORE vmaDestroyAllocator so no background Shenandoah GC thread races with VMA teardown (0xC0000409)!
        net.chiretallyn.jing_zero.memory.VulkanVramCleaner.setActiveVulkanDevice(0L);
        VulkanSlabAllocator.getInstance().destroyAll();
        VulkanVmaAllocator.getInstance().destroy();
        VulkanFastCmd.resetDeviceProcs();
        try {
            VulkanSecondaryIgpuCompute.getInstance().close();
        } catch (Throwable ignored) {
        }

        if (!device.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDevice(device, vkAlloc);
            device = MemorySegment.NULL;
        }

        if (!surface.equals(MemorySegment.NULL) && !instance.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySurfaceKHR(instance, surface, vkAlloc);
            surface = MemorySegment.NULL;
        }

        if (!instance.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyInstance(instance, vkAlloc);
            instance = MemorySegment.NULL;
        }

        this.initialized = false;
        LOGGER.info("[VulkanContext] Bare-Metal Vulkan pipeline cleanly shut down.");
    }

    public boolean isInitialized() { return initialized; }
    public boolean isRayTracingEnabled() { return rayTracingEnabled && userRayTracingEnabled; }
    public boolean isHardwareRayTracingSupported() { return rayTracingEnabled; }
    public void setUserRayTracingEnabled(boolean enabled) { this.userRayTracingEnabled = enabled; }
    public boolean isUserRayTracingEnabled() { return userRayTracingEnabled; }
    public long getWindowHandle() { return windowHandle; }
    public int getWindowWidth() { return windowWidth; }
    public int getWindowHeight() { return windowHeight; }
    public MemorySegment getVkInstance() { return instance; }

    public MemorySegment getPhysicalDevice() {
        return physicalDeviceInfo != null ? physicalDeviceInfo.device() : MemorySegment.NULL;
    }
    public MemorySegment getDevice() { return device; }

    public boolean isVideoDecodeH265Enabled() {
        return videoDecodeH265Enabled;
    }

    public MemorySegment getVideoDecodeQueue() {
        return videoDecodeQueue;
    }

    public int getVideoDecodeQueueFamily() {
        return videoDecodeQueueFamily;
    }
    public MemorySegment getGraphicsQueue() { return graphicsQueue; }
    public MemorySegment getTransferQueue() { return transferQueue; }

    public MemorySegment getComputeQueue() {
        return computeQueue;
    }

    public MemorySegment getComputeTimelineSemaphore() {
        return computeTimelineSemaphore;
    }
    public VulkanDmaEngine getDmaEngine() { return dmaEngine; }
    public int getCurrentFrame() { return currentFrame; }

    public boolean isDescriptorUpdateAfterBindEnabled() {
        return descriptorUpdateAfterBindEnabled;
    }

    private void initLowLatency2Procs(Arena arena) {
        try {
            var linker = java.lang.foreign.Linker.nativeLinker();
            MemorySegment pMode = VulkanDlssUpscaler.getInstance().invokeInterposedGetDeviceProcAddr(device, arena.allocateFrom("vkSetLatencySleepModeNV"));
            MemorySegment pSleep = VulkanDlssUpscaler.getInstance().invokeInterposedGetDeviceProcAddr(device, arena.allocateFrom("vkLatencySleepNV"));
            MemorySegment pMarker = VulkanDlssUpscaler.getInstance().invokeInterposedGetDeviceProcAddr(device, arena.allocateFrom("vkSetLatencyMarkerNV"));
            if (pMode != null && !pMode.equals(MemorySegment.NULL)
                    && pSleep != null && !pSleep.equals(MemorySegment.NULL)
                    && pMarker != null && !pMarker.equals(MemorySegment.NULL)) {
                mhSetLatencySleepModeNV = linker.downcallHandle(pMode,
                        java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                mhLatencySleepNV = linker.downcallHandle(pSleep,
                        java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                mhSetLatencyMarkerNV = linker.downcallHandle(pMarker,
                        java.lang.foreign.FunctionDescriptor.ofVoid(
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                // Create timeline semaphore required by vkLatencySleepNV
                if (timelineSemaphoreEnabled) {
                    MemorySegment typeInfo = VkSemaphoreTypeCreateInfo.allocate(arena);
                    VkSemaphoreTypeCreateInfo.sType(typeInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO());
                    VkSemaphoreTypeCreateInfo.pNext(typeInfo, MemorySegment.NULL);
                    VkSemaphoreTypeCreateInfo.semaphoreType(typeInfo, 1 /* VK_SEMAPHORE_TYPE_TIMELINE */);
                    VkSemaphoreTypeCreateInfo.initialValue(typeInfo, 0L);

                    MemorySegment semInfo = VkSemaphoreCreateInfo.allocate(arena);
                    VkSemaphoreCreateInfo.sType(semInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO());
                    VkSemaphoreCreateInfo.pNext(semInfo, typeInfo);
                    VkSemaphoreCreateInfo.flags(semInfo, 0);

                    MemorySegment pSem = arena.allocate(Vulkan.C_POINTER);
                    if (Vulkan.vkCreateSemaphore(device, semInfo,
                            net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pSem) == Vulkan.VK_SUCCESS()) {
                        this.latencySleepSemaphore = MemorySegment.ofAddress(pSem.get(ValueLayout.JAVA_LONG, 0));
                    }
                }
            } else {
                this.lowLatency2Enabled = false;
            }
        } catch (Throwable t) {
            this.lowLatency2Enabled = false;
        }
    }

    private StreamingBufferAllocation createBufferCarrierInternal(
            long sizeBytes, int usageFlags, int primaryFlags, int fallbackFlags,
            boolean tryRebar, boolean concurrentTransferGraphics) {
        if (device.equals(MemorySegment.NULL) || sizeBytes <= 0L) {
            throw new IllegalStateException("[VulkanContext] Cannot allocate buffer: device not ready or invalid size");
        }

        // Route via real VMA (vma.dll) allocator when active
        VulkanVmaAllocator vma = VulkanVmaAllocator.getInstance();
        if (vma.isAvailable()) {
            int gFam = (physicalDeviceInfo != null) ? physicalDeviceInfo.graphicsQueueFamily() : 0;
            int tFam = (physicalDeviceInfo != null) ? physicalDeviceInfo.transferQueueFamily() : -1;
            int cFam = (physicalDeviceInfo != null && physicalDeviceInfo.dedicatedComputeQueue()) ? physicalDeviceInfo.computeQueueFamily() : -1;
            boolean conc = concurrentTransferGraphics && ((dmaEngine.isInitialized() && dmaEngine.isDedicatedTransferQueue()) || cFam >= 0);
            if (tryRebar && dmaEngine.isInitialized() && dmaEngine.hasRebarBudget() && dmaEngine.tryReserveRebar(sizeBytes)) {
                var rebarCarrier = vma.allocateBuffer(sizeBytes, usageFlags, primaryFlags, conc, gFam, tFam, cFam);
                if (rebarCarrier != null) {
                    return new StreamingBufferAllocation(rebarCarrier, true, sizeBytes);
                }
                dmaEngine.releaseRebar(sizeBytes);
            }
            var vmaCarrier = vma.allocateBuffer(sizeBytes, usageFlags, fallbackFlags, conc, gFam, tFam, cFam);
            if (vmaCarrier != null) {
                return new StreamingBufferAllocation(vmaCarrier, false, 0L);
            }
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, sizeBytes);
            VkBufferCreateInfo.usage(bufInfo, usageFlags);

            int gFam = (physicalDeviceInfo != null) ? physicalDeviceInfo.graphicsQueueFamily() : 0;
            int tFam = (physicalDeviceInfo != null) ? physicalDeviceInfo.transferQueueFamily() : -1;
            int cFam = (physicalDeviceInfo != null && physicalDeviceInfo.dedicatedComputeQueue()) ? physicalDeviceInfo.computeQueueFamily() : -1;
            int[] fams = new int[3];
            int famCount = 0;
            fams[famCount++] = gFam;
            if (concurrentTransferGraphics && dmaEngine.isInitialized() && dmaEngine.isDedicatedTransferQueue()
                    && tFam >= 0 && tFam != gFam) {
                fams[famCount++] = tFam;
            }
            if (concurrentTransferGraphics && cFam >= 0 && cFam != gFam && cFam != tFam) {
                fams[famCount++] = cFam;
            }
            if (famCount >= 2) {
                MemorySegment pFamilies = arena.allocate(ValueLayout.JAVA_INT, famCount);
                for (int fi = 0; fi < famCount; fi++) {
                    pFamilies.setAtIndex(ValueLayout.JAVA_INT, fi, fams[fi]);
                }
                VkBufferCreateInfo.sharingMode(bufInfo, 1 /* VK_SHARING_MODE_CONCURRENT */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, famCount);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, pFamilies);
            } else {
                VkBufferCreateInfo.sharingMode(bufInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, 0);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, MemorySegment.NULL);
            }

            MemorySegment pBuf = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            int res = Vulkan.vkCreateBuffer(device, bufInfo, vkAlloc, pBuf);
            if (res != Vulkan.VK_SUCCESS()) {
                throw failFatalVkCall(res, "vkCreateBuffer", "sizeBytes=" + sizeBytes + ", usage=0x" + Integer.toHexString(usageFlags));
            }
            long bufferHandle = pBuf.get(ValueLayout.JAVA_LONG, 0);

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, MemorySegment.ofAddress(bufferHandle), memReqs);
            long reqSize = VkMemoryRequirements.size(memReqs);
            int typeFilter = VkMemoryRequirements.memoryTypeBits(memReqs);

            MemorySegment allocPNext = MemorySegment.NULL;
            if ((usageFlags & 0x00020000 /* VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT */) != 0) {
                MemorySegment flagsInfo = VkMemoryAllocateFlagsInfo.allocate(arena);
                VkMemoryAllocateFlagsInfo.sType(flagsInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO_KHR());
                VkMemoryAllocateFlagsInfo.pNext(flagsInfo, MemorySegment.NULL);
                VkMemoryAllocateFlagsInfo.flags(flagsInfo, Vulkan.VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT());
                VkMemoryAllocateFlagsInfo.deviceMask(flagsInfo, 0);
                allocPNext = flagsInfo;
            }

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, allocPNext);
            VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            long memoryHandle = 0L;
            boolean usedRebar = false;
            long reservedRebarBytes = 0L;

            if (tryRebar && dmaEngine.isInitialized() && dmaEngine.hasRebarBudget()) {
                int rebarTypeIdx = findMemoryType(typeFilter, primaryFlags);
                if (rebarTypeIdx != -1 && dmaEngine.tryReserveRebar(reqSize)) {
                    VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, rebarTypeIdx);
                    res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
                    if (res == Vulkan.VK_SUCCESS()) {
                        memoryHandle = pMem.get(ValueLayout.JAVA_LONG, 0);
                        usedRebar = true;
                        reservedRebarBytes = reqSize;
                    } else {
                        dmaEngine.releaseRebar(reqSize);
                    }
                }
            }

            if (memoryHandle == 0L) {
                int memTypeIndex = findMemoryType(typeFilter, fallbackFlags);
                if (memTypeIndex == -1) {
                    Vulkan.vkDestroyBuffer(device, MemorySegment.ofAddress(bufferHandle), vkAlloc);
                    throw new IllegalStateException("[VulkanContext] No suitable memory type found for buffer");
                }
                VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memTypeIndex);
                res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
                if (res != Vulkan.VK_SUCCESS()) {
                    Vulkan.vkDestroyBuffer(device, MemorySegment.ofAddress(bufferHandle), vkAlloc);
                    throw failFatalVkCall(res, "vkAllocateMemory(buffer)", "reqSize=" + reqSize + ", memType=" + memTypeIndex);
                }
                memoryHandle = pMem.get(ValueLayout.JAVA_LONG, 0);
            }

            Vulkan.vkBindBufferMemory(device, MemorySegment.ofAddress(bufferHandle), MemorySegment.ofAddress(memoryHandle), 0L);

            var carrier = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.createBufferCarrier(device, bufferHandle, memoryHandle, reqSize);
            return new StreamingBufferAllocation(carrier, usedRebar, reservedRebarBytes);
        }
    }

    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createImageCarrierInternal(
            int width, int height, int format, int usageFlags, int propertyFlags, int mipLevels, boolean dedicated) {
        if (device.equals(MemorySegment.NULL) || width <= 0 || height <= 0) {
            throw new IllegalStateException("[VulkanContext] Cannot allocate image: device not ready or invalid dimensions");
        }
        int levels = Math.max(1, mipLevels);

        VulkanVmaAllocator vma = VulkanVmaAllocator.getInstance();
        if (vma.isAvailable()) {
            var vmaImg = vma.allocateImage(width, height, format, usageFlags, propertyFlags, levels, dedicated);
            if (vmaImg != null) {
                return vmaImg;
            }
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
            VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
            VkImageCreateInfo.flags(imgInfo, 0);
            VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
            VkImageCreateInfo.format(imgInfo, format);

            MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
            VkExtent3D.width(extent, width);
            VkExtent3D.height(extent, height);
            VkExtent3D.depth(extent, 1);

            VkImageCreateInfo.mipLevels(imgInfo, levels);
            VkImageCreateInfo.arrayLayers(imgInfo, 1);
            VkImageCreateInfo.samples(imgInfo, 1 /* VK_SAMPLE_COUNT_1_BIT */);
            VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
            VkImageCreateInfo.usage(imgInfo, usageFlags);
            VkImageCreateInfo.sharingMode(imgInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);
            VkImageCreateInfo.queueFamilyIndexCount(imgInfo, 0);
            VkImageCreateInfo.pQueueFamilyIndices(imgInfo, MemorySegment.NULL);
            VkImageCreateInfo.initialLayout(imgInfo, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);

            MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            int res = Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg);
            if (res != Vulkan.VK_SUCCESS()) {
                throw failFatalVkCall(res, "vkCreateImage", width + "x" + height + ", fmt=" + format + ", mips=" + levels);
            }
            long imageHandle = pImg.get(ValueLayout.JAVA_LONG, 0);

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetImageMemoryRequirements(device, MemorySegment.ofAddress(imageHandle), memReqs);
            long reqSize = VkMemoryRequirements.size(memReqs);
            int typeFilter = VkMemoryRequirements.memoryTypeBits(memReqs);

            int memTypeIndex = findMemoryType(typeFilter, propertyFlags);
            if (memTypeIndex == -1) {
                Vulkan.vkDestroyImage(device, MemorySegment.ofAddress(imageHandle), vkAlloc);
                throw new IllegalStateException("[VulkanContext] No suitable memory type found for image");
            }

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memTypeIndex);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            int res2 = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
            if (res2 != Vulkan.VK_SUCCESS()) {
                Vulkan.vkDestroyImage(device, MemorySegment.ofAddress(imageHandle), vkAlloc);
                throw failFatalVkCall(res2, "vkAllocateMemory(image)", width + "x" + height + ", reqSize=" + reqSize + ", memType=" + memTypeIndex);
            }
            long memoryHandle = pMem.get(ValueLayout.JAVA_LONG, 0);

            Vulkan.vkBindImageMemory(device, MemorySegment.ofAddress(imageHandle), MemorySegment.ofAddress(memoryHandle), 0L);

            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
            VkImageViewCreateInfo.flags(viewInfo, 0);
            VkImageViewCreateInfo.image(viewInfo, MemorySegment.ofAddress(imageHandle));
            VkImageViewCreateInfo.viewType(viewInfo, Vulkan.VK_IMAGE_VIEW_TYPE_2D());
            VkImageViewCreateInfo.format(viewInfo, format);

            MemorySegment range = VkImageViewCreateInfo.subresourceRange(viewInfo);
            int aspectMask = (format == 126 || format == 124 || format == 125) ? 2 /* VK_IMAGE_ASPECT_DEPTH_BIT */ : Vulkan.VK_IMAGE_ASPECT_COLOR_BIT();
            VkImageSubresourceRange.aspectMask(range, aspectMask);
            VkImageSubresourceRange.baseMipLevel(range, 0);
            VkImageSubresourceRange.levelCount(range, levels);
            VkImageSubresourceRange.baseArrayLayer(range, 0);
            VkImageSubresourceRange.layerCount(range, 1);

            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView);
            long imageViewHandle = 0L;
            if (res == Vulkan.VK_SUCCESS()) {
                imageViewHandle = pView.get(ValueLayout.JAVA_LONG, 0);
            }

            return net.chiretallyn.jing_zero.memory.VulkanVramCleaner.createImageCarrier(
                    device, imageHandle, imageViewHandle, memoryHandle, reqSize);
        }
    }

    public VulkanDeviceLostException getFatalDeviceLostException() {
        return fatalDeviceLostException;
    }

    public void throwIfDeviceLostFailFast() {
        VulkanDeviceLostException ex = this.fatalDeviceLostException;
        if (ex != null && isFailFastEnabled()) {
            throw ex;
        }
    }

    public boolean isDeviceLost() {
        return deviceLost;
    }

    public VulkanException failFatalVkCall(int vkResult, String stage, String detail) {
        if (vkResult == Vulkan.VK_ERROR_DEVICE_LOST()) {
            markDeviceLost(stage + " returned VK_ERROR_DEVICE_LOST (-4): " + detail);
            VulkanDeviceLostException ex = this.fatalDeviceLostException;
            if (ex != null) {
                return ex;
            }
            return new VulkanDeviceLostException(stage, currentFrameIndex.get(), currentFrame,
                    detail, "", List.of(), List.of(), "", null);
        }
        long frame = currentFrameIndex.get();
        int slot = currentFrame;
        Thread t = Thread.currentThread();
        java.nio.file.Path reportPath = VulkanCrashReporter.writeFatalVulkanReport(
                vkResult, stage, detail, frame, slot, physicalDeviceInfo, t, t.getStackTrace());
        String fullDetail = (reportPath != null)
                ? (detail + " | CrashReport: " + reportPath.toAbsolutePath())
                : detail;
        VulkanException ex = new VulkanException(vkResult, stage, frame, slot, fullDetail);
        LOGGER.error("[VulkanContext] Fatal Vulkan error: {}", ex.getMessage());
        if (isHardCrashEnabled()) {
            System.err.println(ex.getMessage());
            ex.printStackTrace(System.err);
            System.err.flush();
            System.out.flush();
            Runtime.getRuntime().halt(Math.abs(vkResult) > 0 && Math.abs(vkResult) < 126 ? Math.abs(vkResult) : 5);
        }
        return ex;
    }

    public void markDeviceLost(String reason) {
        boolean firstLoss = false;
        VulkanDeviceLostException ex;
        synchronized (this) {
            if (!deviceLost) {
                deviceLost = true;
                firstLoss = true;
                LOGGER.error("[VulkanContext] GPU Device Lost ({}); halting all Vulkan queues & allocations.", reason);
                DeviceFaultReport report = dumpDeviceFaultInfoIfAvailable();
                long frame = currentFrameIndex.get();
                int slot = currentFrame;
                Thread t = Thread.currentThread();
                java.nio.file.Path reportPath = VulkanCrashReporter.writeDeviceLostReport(
                        reason, frame, slot, physicalDeviceInfo,
                        report.description(), report.addressFaults(), report.vendorFaults(), report.forensicsSummary(),
                        t, t.getStackTrace());
                ex = new VulkanDeviceLostException(
                        extractStageFromReason(reason),
                        frame,
                        slot,
                        reason,
                        report.description(),
                        report.addressFaults(),
                        report.vendorFaults(),
                        report.forensicsSummary(),
                        reportPath);
                this.fatalDeviceLostException = ex;
            } else {
                ex = this.fatalDeviceLostException;
            }
        }
        if (firstLoss && isHardCrashEnabled() && ex != null) {
            System.err.println("[JingZero-FailFast] " + ex.getMessage());
            ex.printStackTrace(System.err);
            System.err.flush();
            System.out.flush();
            Runtime.getRuntime().halt(4);
        }
        if (isFailFastEnabled() && ex != null) {
            throw ex;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<Long, BdaEntry> LIVE_BDAS =
            new java.util.concurrent.ConcurrentHashMap<>(1024);
    private static final BdaEntry[] FREED_BDAS = new BdaEntry[256];
    private static final java.util.concurrent.atomic.AtomicInteger FREED_BDA_CURSOR =
            new java.util.concurrent.atomic.AtomicInteger(0);

    public static String describeBdaAddress(long addr) {
        if (addr == 0L) return "NULL";
        BdaEntry nearest = null;
        long nearestDelta = Long.MAX_VALUE;
        for (BdaEntry e : LIVE_BDAS.values()) {
            if (addr >= e.start() && addr < e.end()) {
                return "LIVE:" + e.label() + "+0x" + Long.toHexString(addr - e.start()) + "/0x" + Long.toHexString(e.end() - e.start());
            }
            long d = (addr < e.start()) ? (e.start() - addr) : (addr - e.end());
            if (d < nearestDelta) {
                nearestDelta = d;
                nearest = e;
            }
        }
        BdaEntry nearestFreed = null;
        long nearestFreedDelta = Long.MAX_VALUE;
        for (BdaEntry e : FREED_BDAS) {
            if (e == null) continue;
            if (addr >= e.start() && addr < e.end()) {
                return "FREED:" + e.label() + "+0x" + Long.toHexString(addr - e.start()) + "/0x" + Long.toHexString(e.end() - e.start());
            }
            long d = (addr < e.start()) ? (e.start() - addr) : (addr - Math.max(e.start(), e.end()));
            if (d < nearestFreedDelta) {
                nearestFreedDelta = d;
                nearestFreed = e;
            }
        }
        if (nearest != null && nearestDelta < (256L * 1024L * 1024L)) {
            return "NEAR_LIVE:" + nearest.label() + "[0x" + Long.toHexString(nearest.start()) + "..0x" + Long.toHexString(nearest.end()) + "] delta=0x" + Long.toHexString(nearestDelta);
        }
        if (nearestFreed != null && nearestFreedDelta < (256L * 1024L * 1024L)) {
            return "NEAR_FREED:" + nearestFreed.label() + "[0x" + Long.toHexString(nearestFreed.start()) + "..0x" + Long.toHexString(nearestFreed.end()) + "] delta=0x" + Long.toHexString(nearestFreedDelta);
        }
        return "UNKNOWN(no range within 256MB)";
    }

    public void registerBdaRange(long start, long sizeBytes, String label) {
        if (start == 0L || sizeBytes <= 0L) return;
        LIVE_BDAS.put(start, new BdaEntry(start, start + sizeBytes, label, currentFrameIndex.get()));
    }

    public void unregisterBdaRange(long start, String label) {
        if (start == 0L) return;
        BdaEntry removed = LIVE_BDAS.remove(start);
        if (removed != null) {
            int idx = Math.floorMod(FREED_BDA_CURSOR.getAndIncrement(), FREED_BDAS.length);
            FREED_BDAS[idx] = new BdaEntry(removed.start(), removed.end(), removed.label() + "->FREED@" + currentFrameIndex.get(), removed.frame());
        } else if (label != null) {
            int idx = Math.floorMod(FREED_BDA_CURSOR.getAndIncrement(), FREED_BDAS.length);
            FREED_BDAS[idx] = new BdaEntry(start, start, label + "->FREED@" + currentFrameIndex.get(), currentFrameIndex.get());
        }
    }

    private DeviceFaultReport dumpDeviceFaultInfoIfAvailable() {
        if (!deviceFaultEnabled || device == null || device.equals(MemorySegment.NULL)) {
            return DeviceFaultReport.EMPTY;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            if (pfnGetDeviceFaultInfoExt.equals(MemorySegment.NULL)) {
                pfnGetDeviceFaultInfoExt = getDeviceProc("vkGetDeviceFaultInfoEXT");
            }
            if (pfnGetDeviceFaultInfoExt == null || pfnGetDeviceFaultInfoExt.equals(MemorySegment.NULL)) {
                return DeviceFaultReport.EMPTY;
            }
            MemorySegment counts = VkDeviceFaultCountsEXT.allocate(arena);
            counts.fill((byte) 0);
            VkDeviceFaultCountsEXT.sType(counts, Vulkan.VK_STRUCTURE_TYPE_DEVICE_FAULT_COUNTS_EXT());
            int res1 = PFN_vkGetDeviceFaultInfoEXT.invoke(pfnGetDeviceFaultInfoExt, device, counts, MemorySegment.NULL);
            if (res1 != Vulkan.VK_SUCCESS() && res1 != Vulkan.VK_INCOMPLETE()) {
                LOGGER.error("[VK_EXT_device_fault] vkGetDeviceFaultInfoEXT count query returned {} ({}).",
                        VulkanException.describeVkResult(res1), res1);
                return DeviceFaultReport.EMPTY;
            }
            int addrCount = VkDeviceFaultCountsEXT.addressInfoCount(counts);
            int vendorCount = VkDeviceFaultCountsEXT.vendorInfoCount(counts);
            MemorySegment info = VkDeviceFaultInfoEXT.allocate(arena);
            info.fill((byte) 0);
            VkDeviceFaultInfoEXT.sType(info, Vulkan.VK_STRUCTURE_TYPE_DEVICE_FAULT_INFO_EXT());
            MemorySegment addrArr = addrCount > 0 ? VkDeviceFaultAddressInfoKHR.allocateArray(addrCount, arena) : MemorySegment.NULL;
            MemorySegment vendorArr = vendorCount > 0 ? VkDeviceFaultVendorInfoKHR.allocateArray(vendorCount, arena) : MemorySegment.NULL;
            VkDeviceFaultInfoEXT.pAddressInfos(info, addrArr);
            VkDeviceFaultInfoEXT.pVendorInfos(info, vendorArr);
            VkDeviceFaultInfoEXT.pVendorBinaryData(info, MemorySegment.NULL);
            VkDeviceFaultCountsEXT.vendorBinarySize(counts, 0L);
            int res2 = PFN_vkGetDeviceFaultInfoEXT.invoke(pfnGetDeviceFaultInfoExt, device, counts, info);
            String desc = VkDeviceFaultInfoEXT.description(info).getString(0L);
            LOGGER.error("[VK_EXT_device_fault] res={} ({}) | description='{}' | addrFaults={} | vendorFaults={}",
                    VulkanException.describeVkResult(res2), res2, desc, addrCount, vendorCount);
            List<String> addrFaultLines = new ArrayList<>(addrCount);
            for (int i = 0; i < addrCount; i++) {
                MemorySegment a = VkDeviceFaultAddressInfoKHR.asSlice(addrArr, i);
                long repAddr = VkDeviceFaultAddressInfoKHR.reportedAddress(a);
                int addrType = VkDeviceFaultAddressInfoKHR.addressType(a);
                long precision = VkDeviceFaultAddressInfoKHR.addressPrecision(a);
                String line = String.format("AddressFault[%d]: type=%d reportedAddr=0x%x precision=0x%x -> %s",
                        i, addrType, repAddr, precision, describeBdaAddress(repAddr));
                addrFaultLines.add(line);
                LOGGER.error("[VK_EXT_device_fault] {}", line);
                if (addrType == 1 || addrType == 2 || addrType == 3) {
                    ShaderSystem.getInstance().dumpLastFaultInstanceDiagnostics(repAddr);
                }
            }
            long liveMin = Long.MAX_VALUE, liveMax = Long.MIN_VALUE;
            for (BdaEntry e : LIVE_BDAS.values()) {
                if (e.start() < liveMin) liveMin = e.start();
                if (e.end() > liveMax) liveMax = e.end();
            }
            var blasMgrF = net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance();
            String forensics = String.format(
                    "[FaultForensics] frame=%d slot=%d liveBdas=%d range=[0x%s..0x%s] static=%d dyn=%d pendingBlas=%d asyncInFlight=%d deferredQ=%d dmaDone=%d/%d",
                    currentFrameIndex.get(), currentFrame, LIVE_BDAS.size(),
                    liveMin == Long.MAX_VALUE ? "0" : Long.toHexString(liveMin),
                    liveMax == Long.MIN_VALUE ? "0" : Long.toHexString(liveMax),
                    frameTlas != null ? frameTlas.getStaticInstanceCount() : -1,
                    frameTlas != null ? frameTlas.getDynamicInstanceCount() : -1,
                    blasMgrF.getPendingBuildCount(), blasMgrF.getInFlightAsyncBatchCount(), deferredQueue.size(),
                    dmaEngine.getCompletedTimelineValue(), dmaEngine.getSubmittedTimelineValue());
            LOGGER.error("{}", forensics);
            List<String> vendorFaultLines = new ArrayList<>(vendorCount);
            for (int i = 0; i < vendorCount; i++) {
                MemorySegment v = VkDeviceFaultVendorInfoKHR.asSlice(vendorArr, i);
                String vLine = String.format("VendorFault[%d]: code=0x%x data=0x%x desc='%s'",
                        i,
                        VkDeviceFaultVendorInfoKHR.vendorFaultCode(v),
                        VkDeviceFaultVendorInfoKHR.vendorFaultData(v),
                        VkDeviceFaultVendorInfoKHR.description(v).getString(0L));
                vendorFaultLines.add(vLine);
                LOGGER.error("[VK_EXT_device_fault] {}", vLine);
            }
            return new DeviceFaultReport(desc, addrFaultLines, vendorFaultLines, forensics);
        } catch (Throwable t) {
            LOGGER.error("[VK_EXT_device_fault] Failed querying device fault info: {}", t.toString());
            return DeviceFaultReport.EMPTY;
        }
    }

    public MemorySegment getDeviceProc(String name) {
        if (device.equals(MemorySegment.NULL)) return MemorySegment.NULL;
        return deviceProcCache.computeIfAbsent(name, n -> {
            try (Arena a = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment pfn = VulkanDlssUpscaler.getInstance().invokeInterposedGetDeviceProcAddr(device, a.allocateFrom(n));
                return (pfn != null) ? pfn : MemorySegment.NULL;
            }
        });
    }

    private record BdaEntry(long start, long end, String label, long frame) {
    }
    public long getSubmittedFrameCounter() { return currentFrameIndex.get(); }
    public boolean isTimelineSemaphoreEnabled() { return timelineSemaphoreEnabled; }

    public boolean isDynamicRenderingEnabled() {
        return dynamicRenderingEnabled;
    }

    public boolean isInvocationReorderEnabled() {
        return invocationReorderEnabled;
    }

    public boolean isOpacityMicromapEnabled() {
        return opacityMicromapEnabled;
    }

    public boolean isMeshShaderEnabled() {
        return meshShaderEnabled;
    }

    public int getSubgroupSize() {
        return subgroupSize;
    }

    public int getSubgroupSupportedOperations() {
        return subgroupSupportedOperations;
    }
    public MemorySegment getCommandPool() { return commandPool; }
    public VulkanSwapchain getSwapchain() { return swapchain; }

    public boolean isCooperativeMatrixEnabled() {
        return cooperativeMatrixEnabled;
    }

    /**
     * Captures the last presented Vulkan swapchain frame (already GPU-denoised + composited with HUD/Skia UI)
     * as packed top-down {@code 0xAABBGGRR} pixels suitable for {@code NativeImage.setPixelRGBA}.
     */
    public synchronized int[] captureLastPresentedFrameAbgr(int[] outSize2) {
        if (!initialized || swapchain == null || deviceLost) {
            return null;
        }
        int imgIdx = this.lastPresentedImageIndex;
        if (imgIdx < 0 || imgIdx >= swapchain.getImages().size()) {
            return null;
        }
        int w = swapchain.getWidth();
        int h = swapchain.getHeight();
        if (w <= 0 || h <= 0) {
            return null;
        }
        MemorySegment srcImg = swapchain.getImage(imgIdx);
        if (srcImg == null || srcImg.equals(MemorySegment.NULL)) {
            return null;
        }
        long byteSize = (long) w * (long) h * 4L;
        int imgFmt = swapchain.getImageFormat();
        boolean isBgra = (imgFmt == 44 /* B8G8R8A8_UNORM */ || imgFmt == 50 /* B8G8R8A8_SRGB */);

        try (var staging = createBufferCarrier(
                byteSize,
                2 /* VK_BUFFER_USAGE_TRANSFER_DST_BIT */,
                2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);
             Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {

            submitOneShotCommand((cmd, cmdArena) -> {
                MemorySegment bar = VkImageMemoryBarrier.allocate(cmdArena);
                VkImageMemoryBarrier.sType(bar, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
                VkImageMemoryBarrier.pNext(bar, MemorySegment.NULL);
                VkImageMemoryBarrier.srcQueueFamilyIndex(bar, -1);
                VkImageMemoryBarrier.dstQueueFamilyIndex(bar, -1);
                VkImageMemoryBarrier.image(bar, srcImg);
                MemorySegment sub = VkImageMemoryBarrier.subresourceRange(bar);
                VkImageSubresourceRange.aspectMask(sub, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
                VkImageSubresourceRange.baseMipLevel(sub, 0);
                VkImageSubresourceRange.levelCount(sub, 1);
                VkImageSubresourceRange.baseArrayLayer(sub, 0);
                VkImageSubresourceRange.layerCount(sub, 1);

                // PRESENT_SRC_KHR -> TRANSFER_SRC_OPTIMAL
                VkImageMemoryBarrier.oldLayout(bar, 1000001002);
                VkImageMemoryBarrier.newLayout(bar, 6);
                VkImageMemoryBarrier.srcAccessMask(bar, 0);
                VkImageMemoryBarrier.dstAccessMask(bar, 0x00000800 /* TRANSFER_READ */);
                VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                        Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                        0x00001000 /* TRANSFER */,
                        0, 0, 0L, 0, 0L, 1, bar.address());

                MemorySegment region = VkBufferImageCopy.allocate(cmdArena);
                VkBufferImageCopy.bufferOffset(region, 0L);
                VkBufferImageCopy.bufferRowLength(region, 0);
                VkBufferImageCopy.bufferImageHeight(region, 0);
                MemorySegment imgSub = VkBufferImageCopy.imageSubresource(region);
                VkImageSubresourceLayers.aspectMask(imgSub, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
                VkImageSubresourceLayers.mipLevel(imgSub, 0);
                VkImageSubresourceLayers.baseArrayLayer(imgSub, 0);
                VkImageSubresourceLayers.layerCount(imgSub, 1);
                MemorySegment imgOff = VkBufferImageCopy.imageOffset(region);
                VkOffset3D.x(imgOff, 0);
                VkOffset3D.y(imgOff, 0);
                VkOffset3D.z(imgOff, 0);
                MemorySegment imgExt = VkBufferImageCopy.imageExtent(region);
                VkExtent3D.width(imgExt, w);
                VkExtent3D.height(imgExt, h);
                VkExtent3D.depth(imgExt, 1);

                Vulkan.vkCmdCopyImageToBuffer(cmd, srcImg, 6 /* TRANSFER_SRC_OPTIMAL */, staging.buffer(), 1, region);

                // TRANSFER_SRC_OPTIMAL -> PRESENT_SRC_KHR
                VkImageMemoryBarrier.oldLayout(bar, 6);
                VkImageMemoryBarrier.newLayout(bar, 1000001002);
                VkImageMemoryBarrier.srcAccessMask(bar, 0x00000800 /* TRANSFER_READ */);
                VkImageMemoryBarrier.dstAccessMask(bar, 0);
                VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                        0x00001000 /* TRANSFER */,
                        Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT(),
                        0, 0, 0L, 0, 0L, 1, bar.address());
            });

            MemorySegment mapped = staging.mapPersistent(device, byteSize, arena);
            if (mapped.equals(MemorySegment.NULL)) {
                return null;
            }
            try {
                int pixelCount = w * h;
                int[] abgr = new int[pixelCount];
                for (int i = 0; i < pixelCount; i++) {
                    long off = (long) i * 4L;
                    int c0 = mapped.get(ValueLayout.JAVA_BYTE, off) & 0xFF;
                    int c1 = mapped.get(ValueLayout.JAVA_BYTE, off + 1L) & 0xFF;
                    int c2 = mapped.get(ValueLayout.JAVA_BYTE, off + 2L) & 0xFF;
                    int r = isBgra ? c2 : c0;
                    int g = c1;
                    int b = isBgra ? c0 : c2;
                    abgr[i] = (0xFF << 24) | (b << 16) | (g << 8) | r;
                }
                if (outSize2 != null && outSize2.length >= 2) {
                    outSize2[0] = w;
                    outSize2[1] = h;
                }
                return abgr;
            } finally {
                staging.unmapIfNeeded(device);
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanContext] Screenshot capture failed: {}", t.getMessage());
            return null;
        }
    }

    public int getSwapchainFormat() {
        return swapchain != null ? swapchain.getImageFormat() : 44 /* VK_FORMAT_B8G8R8A8_UNORM */;
    }

    public MemorySegment getSwapchainImage(int imageIndex) {
        return (swapchain != null) ? swapchain.getImage(imageIndex) : MemorySegment.NULL;
    }

    private void transitionSwapchainImageToPresent(MemorySegment vkImage) {
        transitionSwapchainImage(vkImage, 2 /* COLOR_ATTACHMENT_OPTIMAL */, 1000001002 /* PRESENT_SRC_KHR */,
                0x00000100 /* COLOR_ATTACHMENT_WRITE */, 0,
                Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT(),
                Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT());
    }

    public void transitionSwapchainImage(MemorySegment vkImage, int oldLayout, int newLayout,
                                         int srcAccess, int dstAccess, int srcStage, int dstStage) {
        if (vkImage == null || vkImage.equals(MemorySegment.NULL)) return;
        submitOneShotCommand((cmd, arena) -> {
            MemorySegment barrier = VkImageMemoryBarrier.allocate(arena);
            VkImageMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
            VkImageMemoryBarrier.pNext(barrier, MemorySegment.NULL);
            VkImageMemoryBarrier.oldLayout(barrier, oldLayout);
            VkImageMemoryBarrier.newLayout(barrier, newLayout);
            VkImageMemoryBarrier.srcAccessMask(barrier, srcAccess);
            VkImageMemoryBarrier.dstAccessMask(barrier, dstAccess);
            VkImageMemoryBarrier.srcQueueFamilyIndex(barrier, -1 /* VK_QUEUE_FAMILY_IGNORED */);
            VkImageMemoryBarrier.dstQueueFamilyIndex(barrier, -1 /* VK_QUEUE_FAMILY_IGNORED */);
            VkImageMemoryBarrier.image(barrier, vkImage);

            MemorySegment subres = VkImageMemoryBarrier.subresourceRange(barrier);
            VkImageSubresourceRange.aspectMask(subres, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
            VkImageSubresourceRange.baseMipLevel(subres, 0);
            VkImageSubresourceRange.levelCount(subres, 1);
            VkImageSubresourceRange.baseArrayLayer(subres, 0);
            VkImageSubresourceRange.layerCount(subres, 1);

            VulkanFastCmd.cmdPipelineBarrier(
                    cmd.address(),
                    srcStage,
                    dstStage,
                    0, 0, 0L, 0, 0L, 1, barrier.address()
            );
        });
    }
    public VulkanDeviceSelector.PhysicalDeviceInfo getPhysicalDeviceInfo() { return physicalDeviceInfo; }

    private record DeferredAction(
            long frameIndex,
            long dmaTimelineVal,
            long blasComputeTimelineVal,
            long computeTimelineVal,
            Runnable action
    ) {
    }

    private void pollCompletedAsyncBlasNonBlocking(Arena arena) {
        if (!timelineSemaphoreEnabled || blasComputeTimelineSemaphore.equals(MemorySegment.NULL)) {
            return;
        }
        MemorySegment pCounter = arena.allocate(ValueLayout.JAVA_LONG);
        if (VulkanFastCmd.getSemaphoreCounterValue(
                device.address(), blasComputeTimelineSemaphore.address(), pCounter.address()) == Vulkan.VK_SUCCESS()) {
            long completed = pCounter.get(ValueLayout.JAVA_LONG, 0L);
            if (completed > 0L) {
                net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance()
                        .pollCompletedAsyncBuilds(completed, this);
            }
        }
    }

    public MemorySegment createFence(boolean signaled) {
        if (device.equals(MemorySegment.NULL)) return MemorySegment.NULL;
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment fenceInfo = VkFenceCreateInfo.allocate(arena);
            VkFenceCreateInfo.sType(fenceInfo, Vulkan.VK_STRUCTURE_TYPE_FENCE_CREATE_INFO());
            VkFenceCreateInfo.pNext(fenceInfo, MemorySegment.NULL);
            VkFenceCreateInfo.flags(fenceInfo, signaled ? Vulkan.VK_FENCE_CREATE_SIGNALED_BIT() : 0);
            MemorySegment pFence = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateFence(device, fenceInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pFence) == Vulkan.VK_SUCCESS()) {
                return MemorySegment.ofAddress(pFence.get(ValueLayout.JAVA_LONG, 0));
            }
        }
        return MemorySegment.NULL;
    }

    public void destroyFence(MemorySegment fence) {
        if (!device.equals(MemorySegment.NULL) && fence != null && !fence.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyFence(device, fence, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment());
        }
    }

    /**
     * Submits work to a queue and waits on a reusable fence (or falls back to vkQueueWaitIdle if fence is null).
     * Returns {@code true} only when the GPU has actually retired the command buffer so callers NEVER reset
     * an in-flight command buffer or free staging memory on transient GPU timeouts (prevents VK_ERROR_DEVICE_LOST).
     */
    public boolean submitAndWaitFence(MemorySegment queue, MemorySegment submitInfo, MemorySegment fence, Arena arena) {
        if (deviceLost || device.equals(MemorySegment.NULL) || queue == null || queue.equals(MemorySegment.NULL))
            return false;
        if (fence != null && !fence.equals(MemorySegment.NULL)) {
            MemorySegment pFence = arena.allocateFrom(ValueLayout.JAVA_LONG, fence.address());
            VulkanFastCmd.resetFences(device.address(), 1, pFence.address());
            int submitRes;
            synchronized (QUEUE_LOCK) {
                submitRes = Vulkan.vkQueueSubmit(queue, 1, submitInfo, fence);
            }
            if (submitRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                markDeviceLost("submitAndWaitFence vkQueueSubmit returned VK_ERROR_DEVICE_LOST");
                return false;
            }
            if (submitRes != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanContext] submitAndWaitFence vkQueueSubmit failed (res={}).", submitRes);
                return false;
            }
            // Retry up to 4x 2s (8s total) on transient heavy-burst VK_TIMEOUT before giving up cleanly.
            for (int attempt = 1; attempt <= 4; attempt++) {
                int wRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 2_000_000_000L);
                if (wRes == Vulkan.VK_SUCCESS()) {
                    return true;
                }
                if (wRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                    markDeviceLost("submitAndWaitFence vkWaitForFences returned VK_ERROR_DEVICE_LOST");
                    return false;
                }
                LOGGER.warn("[VulkanContext] submitAndWaitFence waiting (attempt {}/4, res={}).", attempt, wRes);
            }
            return false;
        } else {
            synchronized (QUEUE_LOCK) {
                int sRes = Vulkan.vkQueueSubmit(queue, 1, submitInfo, MemorySegment.NULL);
                if (sRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                    markDeviceLost("submitAndWaitFence(null fence) vkQueueSubmit returned VK_ERROR_DEVICE_LOST");
                    return false;
                }
                if (sRes != Vulkan.VK_SUCCESS()) {
                    return false;
                }
                int wRes = Vulkan.vkQueueWaitIdle(queue);
                if (wRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                    markDeviceLost("submitAndWaitFence vkQueueWaitIdle returned VK_ERROR_DEVICE_LOST");
                    return false;
                }
                return wRes == Vulkan.VK_SUCCESS();
            }
        }
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier allocateBuffer(
            long sizeBytes, int usageFlags, int propertyFlags) {
        return createBufferCarrier(sizeBytes, usageFlags, propertyFlags);
    }

    /**
     * Queries the 64-bit GPU device address of a VkBuffer (requires bufferDeviceAddress feature).
     */
    public long getBufferDeviceAddress(MemorySegment buffer) {
        if (device.equals(MemorySegment.NULL) || buffer == null || buffer.equals(MemorySegment.NULL)) return 0L;
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment addrInfo = VkBufferDeviceAddressInfo.allocate(arena);
            VkBufferDeviceAddressInfo.sType(addrInfo, 1000244001 /* VK_STRUCTURE_TYPE_BUFFER_DEVICE_ADDRESS_INFO */);
            VkBufferDeviceAddressInfo.pNext(addrInfo, MemorySegment.NULL);
            VkBufferDeviceAddressInfo.buffer(addrInfo, buffer);
            return VulkanFastCmd.getBufferDeviceAddress(device.address(), addrInfo.address());
        }
    }

    private final java.util.concurrent.ConcurrentHashMap<String, MemorySegment> deviceProcCache = new java.util.concurrent.ConcurrentHashMap<>();

    private record DeviceFaultReport(
            String description,
            List<String> addressFaults,
            List<String> vendorFaults,
            String forensicsSummary
    ) {
        static final DeviceFaultReport EMPTY = new DeviceFaultReport("", List.of(), List.of(), "");
    }

    /**
     * Records and executes a synchronized one-shot command buffer on the graphics queue
     * using a dedicated fence wait instead of stalling the entire queue with vkQueueWaitIdle.
     */
    public void submitOneShotCommand(java.util.function.BiConsumer<MemorySegment, Arena> recorder) {
        if (device.equals(MemorySegment.NULL) || commandPool.equals(MemorySegment.NULL)) return;
        synchronized (oneShotLock) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment allocInfo = VkCommandBufferAllocateInfo.allocate(arena);
                VkCommandBufferAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
                VkCommandBufferAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                VkCommandBufferAllocateInfo.commandPool(allocInfo, commandPool);
                VkCommandBufferAllocateInfo.level(allocInfo, 0);
                VkCommandBufferAllocateInfo.commandBufferCount(allocInfo, 1);

                MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkAllocateCommandBuffers(device, allocInfo, pCmd) != Vulkan.VK_SUCCESS()) return;
                MemorySegment cmd = MemorySegment.ofAddress(pCmd.get(ValueLayout.JAVA_LONG, 0));

                MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
                VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
                VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
                VkCommandBufferBeginInfo.flags(beginInfo, 1 /* ONE_TIME_SUBMIT */);
                VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);
                VulkanFastCmd.beginCommandBuffer(cmd.address(), beginInfo.address());

                recorder.accept(cmd, arena);

                VulkanFastCmd.endCommandBuffer(cmd.address());

                MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
                VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
                VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);
                VkSubmitInfo.waitSemaphoreCount(submitInfo, 0);
                VkSubmitInfo.pWaitSemaphores(submitInfo, MemorySegment.NULL);
                VkSubmitInfo.pWaitDstStageMask(submitInfo, MemorySegment.NULL);
                VkSubmitInfo.commandBufferCount(submitInfo, 1);
                VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);
                VkSubmitInfo.signalSemaphoreCount(submitInfo, 0);
                VkSubmitInfo.pSignalSemaphores(submitInfo, MemorySegment.NULL);

                submitAndWaitFence(graphicsQueue, submitInfo, oneShotFence, arena);
                Vulkan.vkFreeCommandBuffers(device, commandPool, 1, pCmd);
            }
        }
    }
}
