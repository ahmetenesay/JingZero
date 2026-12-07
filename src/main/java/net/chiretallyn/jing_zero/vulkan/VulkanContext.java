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

    public static final int MAX_FRAMES_IN_FLIGHT = 2;
    public static final Object QUEUE_LOCK = new Object();

    private boolean initialized = false;
    private long windowHandle = 0L;
    private int windowWidth = 0;
    private int windowHeight = 0;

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
    private MemorySegment oneShotFence = MemorySegment.NULL;
    private final Object oneShotLock = new Object();

    private int currentFrame = 0;
    private boolean framebufferResized = false;
    private volatile boolean deviceLost = false;
    private boolean rayTracingEnabled = false;
    private volatile boolean userRayTracingEnabled = true;
    private boolean timelineSemaphoreEnabled = false;
    private boolean dynamicRenderingEnabled = false;
    private boolean invocationReorderEnabled = false;
    private boolean opacityMicromapEnabled = false;
    private boolean meshShaderEnabled = false;
    private int subgroupSize = 32;
    private int subgroupSupportedOperations = 0;
    private MemorySegment pfnVkCmdTraceRaysKHR = null;

    // Vulkan GPU Timestamp Profiler (per in-flight frame slot: start + end timestamp)
    private static final int TIMESTAMPS_PER_FRAME = 2;
    private MemorySegment timestampQueryPool = MemorySegment.NULL;
    private float timestampPeriodNs = 0.0f;
    private long timestampValidMask = -1L;
    private boolean timestampsSupported = false;
    private final boolean[] slotHasPendingTimestamps = new boolean[MAX_FRAMES_IN_FLIGHT];
    private final long[] slotFrameIntervalNs = new long[MAX_FRAMES_IN_FLIGHT];
    private long prevSubmitWallNs = 0L;
    private volatile float lastGpuFrameTimeMs = 0.0f;
    private volatile float engineGpuOverheadPercent = 0.0f;

    // Deferred destruction monotonic frame ring (MAX_FRAMES_IN_FLIGHT = 2)
    private final AtomicLong currentFrameIndex = new AtomicLong(0L);
    private final long[] slotSubmittedFrame = new long[MAX_FRAMES_IN_FLIGHT];
    private final java.util.concurrent.ConcurrentLinkedQueue<DeferredAction> deferredQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();

    private record DeferredAction(long frameIndex, Runnable action) {}

    private VulkanContext() {
        java.util.Arrays.fill(slotSubmittedFrame, -1L);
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

        try {
            // 0. Promote process out of Windows 11 EcoQoS and pin RenderThread to primary P-Cores (HighQoS)
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.disableProcessPowerThrottling();
            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForRender();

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

            // 5.5 Initialize Real VMA (vma.dll) Allocator
            boolean bdaSupported = VulkanCapabilityLadder.supportsVulkan12Core(
                    physicalDeviceInfo.apiMajor(), physicalDeviceInfo.apiMinor());
            int heapCount = 2;
            long dedicatedLocalVramBytes = 0L;
            long sharedSystemRamBytes = 0L;
            try (Arena hArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(hArena);
                Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDeviceInfo.device(), memProps);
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
            net.chiretallyn.jing_zero.memory.VulkanVramCleaner.configureHardwareVramBudget(
                    dedicatedLocalVramBytes, sharedSystemRamBytes);
            VulkanVmaAllocator.getInstance().init(
                    this.instance,
                    this.physicalDeviceInfo.device(),
                    this.device,
                    this.physicalDeviceInfo.apiMajor(),
                    this.physicalDeviceInfo.apiMinor(),
                    bdaSupported,
                    heapCount
            );

            // 6. Create Swapchain
            this.swapchain = new VulkanSwapchain(
                    this.device,
                    this.physicalDeviceInfo.device(),
                    this.surface,
                    this.physicalDeviceInfo.graphicsQueueFamily(),
                    this.physicalDeviceInfo.presentQueueFamily(),
                    this.windowWidth,
                    this.windowHeight
            );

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

        } catch (Throwable t) {
            LOGGER.error("[VulkanContext] Fatal error during Vulkan initialization:", t);
            destroy();
            throw new RuntimeException("[VulkanContext] Initialization failed", t);
        }
    }

    private void createInstance() {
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
            for (String glfwExt : VulkanWindowBridge.getRequiredGlfwInstanceExtensions()) {
                addInstanceExtIfSupported(glfwExt, availableExts, addedExts, extensions, arena);
            }

            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            int instanceFlags = 0;
            if (os.contains("win")) {
                addInstanceExtIfSupported("VK_KHR_win32_surface", availableExts, addedExts, extensions, arena);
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

            MemorySegment pExtNames = arena.allocate(MemoryLayout.sequenceLayout(Math.max(1, extensions.size()), Vulkan.C_POINTER));
            for (int i = 0; i < extensions.size(); i++) {
                pExtNames.setAtIndex(Vulkan.C_POINTER, i, extensions.get(i));
            }

            MemorySegment instInfo = VkInstanceCreateInfo.allocate(arena);
            VkInstanceCreateInfo.sType(instInfo, Vulkan.VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO());
            VkInstanceCreateInfo.pNext(instInfo, MemorySegment.NULL);
            VkInstanceCreateInfo.flags(instInfo, instanceFlags);
            VkInstanceCreateInfo.pApplicationInfo(instInfo, appInfo);
            VkInstanceCreateInfo.enabledLayerCount(instInfo, 0);
            VkInstanceCreateInfo.ppEnabledLayerNames(instInfo, MemorySegment.NULL);
            VkInstanceCreateInfo.enabledExtensionCount(instInfo, extensions.size());
            VkInstanceCreateInfo.ppEnabledExtensionNames(instInfo, pExtNames);

            MemorySegment pInstance = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateInstance(instInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pInstance);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanContext] vkCreateInstance failed with code: " + res);
            }

            this.instance = MemorySegment.ofAddress(pInstance.get(ValueLayout.JAVA_LONG, 0));
            LOGGER.info("[VulkanContext] VkInstance created: 0x{}", Long.toHexString(this.instance.address()));
        }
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

    private void createLogicalDevice() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            int gFamily = physicalDeviceInfo.graphicsQueueFamily();
            int pFamily = physicalDeviceInfo.presentQueueFamily();
            int tFamily = physicalDeviceInfo.transferQueueFamily();
            int cFamily = physicalDeviceInfo.computeQueueFamily();

            int[] uniqueFamilies = new int[4];
            int queueCount = 0;
            for (int fam : new int[]{gFamily, pFamily, tFamily, cFamily}) {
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

            boolean hasRT = supportedExts.contains("VK_KHR_acceleration_structure")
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

            if (hasSerExt) extNames.add(Vulkan.VK_NV_RAY_TRACING_INVOCATION_REORDER_EXTENSION_NAME());
            if (hasOmmExt) {
                extNames.add(Vulkan.VK_EXT_OPACITY_MICROMAP_EXTENSION_NAME());
            }
            if (hasMeshExt) {
                extNames.add(Vulkan.VK_EXT_MESH_SHADER_EXTENSION_NAME());
            }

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
                enableTail = vk14Features;
                if (hasSerExt && serQuery != null
                        && VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.rayTracingInvocationReorder(serQuery) != 0) {
                    MemorySegment serFeatures = VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.allocate(arena);
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.sType(serFeatures,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_TRACING_INVOCATION_REORDER_FEATURES_NV());
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.pNext(serFeatures, enableTail);
                    VkPhysicalDeviceRayTracingInvocationReorderFeaturesNV.rayTracingInvocationReorder(serFeatures, Vulkan.VK_TRUE());
                    this.invocationReorderEnabled = true;
                    enableTail = serFeatures;
                }
                if (hasOmmExt && ommQuery != null
                        && VkPhysicalDeviceOpacityMicromapFeaturesEXT.micromap(ommQuery) != 0) {
                    MemorySegment ommFeatures = VkPhysicalDeviceOpacityMicromapFeaturesEXT.allocate(arena);
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.sType(ommFeatures,
                            Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_OPACITY_MICROMAP_FEATURES_EXT());
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.pNext(ommFeatures, enableTail);
                    VkPhysicalDeviceOpacityMicromapFeaturesEXT.micromap(ommFeatures, Vulkan.VK_TRUE());
                    this.opacityMicromapEnabled = true;
                    enableTail = ommFeatures;
                }
                if (hasMeshExt && meshQuery != null
                        && VkPhysicalDeviceMeshShaderFeaturesEXT.meshShader(meshQuery) != 0) {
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
            int res = Vulkan.vkCreateDevice(physicalDeviceInfo.device(), devInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pDevice);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanContext] vkCreateDevice failed with code: " + res);
            }

            this.device = MemorySegment.ofAddress(pDevice.get(ValueLayout.JAVA_LONG, 0));
            int icdBound = VulkanFastCmd.bindDeviceProcs(this.device, arena);
            LOGGER.info("[VulkanContext] VkDevice created: 0x{} (Direct ICD fast-path bound {} procs)",
                    Long.toHexString(this.device.address()), icdBound);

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

            LOGGER.info("[VulkanContext] Queues: Gfx=0x{} | Present=0x{} | Transfer=0x{} (dedicated={}) | AsyncCompute=0x{} (dedicated={}) | timeline={}, dynRender={}, subgroup={}, SER={}, OMM={}, MeshShader={}, vk{}.{}",
                    Long.toHexString(this.graphicsQueue.address()),
                    Long.toHexString(this.presentQueue.address()),
                    Long.toHexString(this.transferQueue.address()),
                    physicalDeviceInfo.dedicatedTransferQueue(),
                    Long.toHexString(this.computeQueue.address()),
                    physicalDeviceInfo.dedicatedComputeQueue(),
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
            }

            LOGGER.info("[VulkanContext] In-Flight Synchronization Semaphores and Fences primed (ComputeTimeline={}).",
                    !computeTimelineSemaphore.equals(MemorySegment.NULL));
        }
    }

    private void recreateRenderFinishedSemaphoresLocked() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment semInfo = VkSemaphoreCreateInfo.allocate(arena);
            VkSemaphoreCreateInfo.sType(semInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO());
            VkSemaphoreCreateInfo.pNext(semInfo, MemorySegment.NULL);
            VkSemaphoreCreateInfo.flags(semInfo, 0);
            MemorySegment pHandle = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            recreateRenderFinishedSemaphoresLocked(arena, semInfo, pHandle, vkAlloc);
        }
    }

    private void recreateRenderFinishedSemaphoresLocked(
            Arena arena, MemorySegment semInfo, MemorySegment pHandle, MemorySegment vkAlloc) {
        if (device.equals(MemorySegment.NULL)) return;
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
            Vulkan.vkCreateSemaphore(device, semInfo, vkAlloc, pHandle);
            renderFinishedSemaphores[i] = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
        }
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
                    LOGGER.info("[VulkanContext] GPU Timestamp Query Pool armed (period={}ns, validBits={}).", periodNs, validBits);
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
        MemorySegment pResults = arena.allocate(MemoryLayout.sequenceLayout(TIMESTAMPS_PER_FRAME, ValueLayout.JAVA_LONG));
        int res = VulkanFastCmd.getQueryPoolResults(
                device.address(),
                timestampQueryPool.address(),
                slot * TIMESTAMPS_PER_FRAME,
                TIMESTAMPS_PER_FRAME,
                (long) TIMESTAMPS_PER_FRAME * 8L,
                pResults.address(),
                8L,
                Vulkan.VK_QUERY_RESULT_64_BIT()
        );
        if (res != Vulkan.VK_SUCCESS()) {
            return;
        }
        long tStart = pResults.getAtIndex(ValueLayout.JAVA_LONG, 0);
        long tEnd = pResults.getAtIndex(ValueLayout.JAVA_LONG, 1);
        long deltaTicks = (tEnd - tStart) & timestampValidMask;
        double gpuNs = (double) deltaTicks * (double) timestampPeriodNs;
        if (gpuNs >= 0.0 && gpuNs < 1_000_000_000.0) {
            float gpuMs = (float) (gpuNs * 1e-6);
            long wallNs = Math.max(500_000L, Math.min(250_000_000L, slotFrameIntervalNs[slot]));
            float rawPct = (float) Math.max(0.0, Math.min(100.0, (gpuNs / (double) wallNs) * 100.0));
            this.lastGpuFrameTimeMs = (this.lastGpuFrameTimeMs == 0.0f) ? gpuMs : (this.lastGpuFrameTimeMs * 0.85f + gpuMs * 0.15f);
            this.engineGpuOverheadPercent = (this.engineGpuOverheadPercent == 0.0f) ? rawPct : (this.engineGpuOverheadPercent * 0.85f + rawPct * 0.15f);

            net.chiretallyn.jing_zero.hardware.HardwareMonitor.vulkanGpuFrameTimeMs = this.lastGpuFrameTimeMs;
            net.chiretallyn.jing_zero.hardware.HardwareMonitor.gameGpuOverhead = this.engineGpuOverheadPercent;
            net.chiretallyn.jing_zero.hardware.HardwareMonitor.vulkanTimestampActive = true;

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

    /**
     * Resizes the swapchain to match new window dimensions.
     */
    public synchronized void resize(int newWidth, int newHeight) {
        if (!initialized || swapchain == null) return;
        this.windowWidth = newWidth;
        this.windowHeight = newHeight;
        this.framebufferResized = true;
        LOGGER.info("[VulkanContext] Window resized to {}x{}. Queueing swapchain recreate.", newWidth, newHeight);
    }

    /**
     * Acquires the next swapchain image for rendering.
     *
     * @return Swapchain image index, or -1 if recreation is needed
     */
    public synchronized int beginFrame() {
        if (!initialized || swapchain == null || deviceLost) return -1;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pFence = arena.allocate(Vulkan.C_POINTER);
            pFence.set(ValueLayout.JAVA_LONG, 0, inFlightFences[currentFrame].address());

            // 1. Wait for previous frame using this slot without ever resetting an in-use fence!
            int waitRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 2_000_000_000L /* 2 seconds */);
            if (waitRes == 2 /* VK_TIMEOUT */) {
                LOGGER.warn("[VulkanContext] vkWaitForFences timed out (2s) on slot {}, waiting extra 5s without resetting fence.", currentFrame);
                waitRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 5_000_000_000L /* 5 seconds */);
            }
            if (waitRes != Vulkan.VK_SUCCESS()) {
                if (waitRes == -4 /* VK_ERROR_DEVICE_LOST */) {
                    deviceLost = true;
                    LOGGER.error("[VulkanContext] VK_ERROR_DEVICE_LOST while waiting on fence for slot {}; halting Vulkan submissions.", currentFrame);
                } else {
                    LOGGER.warn("[VulkanContext] vkWaitForFences still incomplete (code={}) for slot {}, skipping frame safely.", waitRes, currentFrame);
                }
                return -1;
            }

            // 1.1 Drain deferred destruction actions for this frame slot (fence retired)
            long retiredFrame = slotSubmittedFrame[currentFrame];
            drainDeferredActionsUpTo(retiredFrame);

            // 1.2 Collect previous GPU timestamp delta for this retired frame slot (non-blocking)
            readFrameTimestamps(currentFrame, arena);

            // 2. Acquire Next Image
            int[] imageIndex = new int[]{-1};
            int res = swapchain.acquireNextImage(imageAvailableSemaphores[currentFrame], MemorySegment.NULL, imageIndex);

            if (res == 1000001004 /* VK_ERROR_OUT_OF_DATE_KHR */ || framebufferResized) {
                framebufferResized = false;
                swapchain.recreate(windowWidth, windowHeight);
                recreateRenderFinishedSemaphoresLocked();
                int sw = Math.max(1, swapchain.getWidth());
                int sh = Math.max(1, swapchain.getHeight());
                this.windowWidth = sw;
                this.windowHeight = sh;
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
                return -1;
            }

            // 3. Reset fence only if image acquisition succeeded
            VulkanFastCmd.resetFences(device.address(), 1, pFence.address());
            return imageIndex[0];
        }
    }

    private MemorySegment getOrQueryTraceRaysPfn(Arena arena) {
        if (pfnVkCmdTraceRaysKHR != null) return pfnVkCmdTraceRaysKHR;
        try {
            MemorySegment pName = arena.allocateFrom("vkCmdTraceRaysKHR");
            MemorySegment pfn = Vulkan.vkGetDeviceProcAddr(device, pName);
            if (pfn != null && !pfn.equals(MemorySegment.NULL) && pfn.address() != 0L) {
                pfnVkCmdTraceRaysKHR = pfn;
            }
        } catch (Throwable ignored) {}
        return pfnVkCmdTraceRaysKHR;
    }

    private VulkanTLAS frameTlas = null;

    public synchronized VulkanTLAS getOrCreateFrameTlas() {
        if (frameTlas == null && device != null && !device.equals(MemorySegment.NULL)) {
            frameTlas = new VulkanTLAS(device);
        }
        return frameTlas;
    }

    private void dispatchRayTracingAndDenoiser(MemorySegment cmd, int imageIndex, Arena arena) {
        try {
            if (!rayTracingEnabled || !userRayTracingEnabled) return;
            VulkanTLAS tlas = GpuEntityModelCompiler.getInstance().getActiveFrameTlas();
            ShaderSystem shaderSys = ShaderSystem.getInstance();
            if (tlas != null && shaderSys.isRtReady()) {
                shaderSys.dispatchRayTracingAndDenoiser(cmd, tlas, arena);
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanContext] Ray tracing dispatch skipped: {}", t.getMessage());
        }
    }

    /**
     * Submits rendering commands and presents the rendered frame to the swapchain.
     */
    public synchronized void endFrame(int imageIndex) {
        if (!initialized || swapchain == null || imageIndex < 0 || deviceLost) return;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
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
            int qBase = currentFrame * TIMESTAMPS_PER_FRAME;
            if (imageIndex < swapchain.getImages().size()) {
                try {
                    if (timestampsSupported && !timestampQueryPool.equals(MemorySegment.NULL)) {
                        VulkanFastCmd.cmdResetQueryPool(cmdAddr, timestampQueryPool.address(), qBase, TIMESTAMPS_PER_FRAME);
                        VulkanFastCmd.cmdWriteTimestamp(cmdAddr, Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(), timestampQueryPool.address(), qBase);
                    }
                    // 1. Batched ZERO-STALL deferred texture uploads (1 pre-barrier + N copies + 1 post-barrier)
                    net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().recordPendingUploads(cmd);
                    // 1.5. Async DIBSS Compute Shader visibility pass: dispatch on dedicated Compute Queue + Timeline Semaphore when available!
                    var dibssGpu = net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.getInstance();
                    if (dibssGpu.hasQueuedComputeDispatch()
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
                        boolean dispatched = dibssGpu.flushQueuedComputePass(cCmd);
                        VulkanFastCmd.endCommandBuffer(cCmdAddr);
                        if (dispatched) {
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
                                if (Vulkan.vkQueueSubmit(computeQueue, 1, compSubmit, MemorySegment.NULL) == Vulkan.VK_SUCCESS()) {
                                    pendingAsyncComputeSignalVal = targetVal;
                                }
                            }
                        }
                    } else {
                        dibssGpu.flushQueuedComputePass(cmd);
                    }
                    // 2. Batched ZERO-STALL BLAS builds + async static BLAS compactions BEFORE TLAS & Ray Tracing
                    net.chiretallyn.jing_zero.vulkan.rt.VulkanBlasBatchManager.getInstance().recordBatchedBuildsAndCompactions(cmd, arena);
                    // 3. Hardware Ray Tracing + A-SVGF Denoiser + Optical Glare
                    dispatchRayTracingAndDenoiser(cmd, imageIndex, arena);
                    // 4. Coalesced Graphics DrawBridge + Skia 2D Composite
                    VulkanDrawBridge.getInstance().flush(cmd, imageIndex, windowWidth, windowHeight);
                    if (timestampsSupported && !timestampQueryPool.equals(MemorySegment.NULL)) {
                        VulkanFastCmd.cmdWriteTimestamp(cmdAddr, Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT(), timestampQueryPool.address(), qBase + 1);
                        recordedTimestamps = true;
                    }
                } catch (Throwable t) {
                    LOGGER.error("[VulkanContext] Error flushing frame in frame {}: ", currentFrame, t);
                }
            }
            VulkanBatchCallScheduler.getInstance().endFrame();

            VulkanFastCmd.endCommandBuffer(cmdAddr);

            MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
            VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());

            // Wait on Image Available (+ Async Compute Timeline Semaphore when Compute Queue ran)
            if (pendingAsyncComputeSignalVal > 0L) {
                MemorySegment pWaitVals = arena.allocateFrom(ValueLayout.JAVA_LONG, 0L, pendingAsyncComputeSignalVal);
                MemorySegment pSigVals = arena.allocateFrom(ValueLayout.JAVA_LONG, 0L);
                MemorySegment timelineWait = VkTimelineSemaphoreSubmitInfo.allocate(arena);
                VkTimelineSemaphoreSubmitInfo.sType(timelineWait, Vulkan.VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO());
                VkTimelineSemaphoreSubmitInfo.pNext(timelineWait, MemorySegment.NULL);
                VkTimelineSemaphoreSubmitInfo.waitSemaphoreValueCount(timelineWait, 2);
                VkTimelineSemaphoreSubmitInfo.pWaitSemaphoreValues(timelineWait, pWaitVals);
                VkTimelineSemaphoreSubmitInfo.signalSemaphoreValueCount(timelineWait, 1);
                VkTimelineSemaphoreSubmitInfo.pSignalSemaphoreValues(timelineWait, pSigVals);
                VkSubmitInfo.pNext(submitInfo, timelineWait);

                VkSubmitInfo.waitSemaphoreCount(submitInfo, 2);
                VkSubmitInfo.pWaitSemaphores(submitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG,
                        imageAvailableSemaphores[currentFrame].address(),
                        computeTimelineSemaphore.address()));
                VkSubmitInfo.pWaitDstStageMask(submitInfo, arena.allocateFrom(ValueLayout.JAVA_INT,
                        Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT() | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_VERTEX_INPUT_BIT() | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()));
            } else {
                VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);
                VkSubmitInfo.waitSemaphoreCount(submitInfo, 1);
                MemorySegment pWait = arena.allocate(Vulkan.C_POINTER);
                pWait.set(ValueLayout.JAVA_LONG, 0, imageAvailableSemaphores[currentFrame].address());
                VkSubmitInfo.pWaitSemaphores(submitInfo, pWait);
                MemorySegment pWaitStage = arena.allocateFrom(ValueLayout.JAVA_INT,
                        Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT() | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT());
                VkSubmitInfo.pWaitDstStageMask(submitInfo, pWaitStage);
            }

            // Command buffer
            VkSubmitInfo.commandBufferCount(submitInfo, 1);
            MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
            pCmd.set(ValueLayout.JAVA_LONG, 0, cmd.address());
            VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

            // Signal Render Finished
            VkSubmitInfo.signalSemaphoreCount(submitInfo, 1);
            MemorySegment pSignal = arena.allocate(Vulkan.C_POINTER);
            MemorySegment presentSem = (imageIndex >= 0 && imageIndex < renderFinishedSemaphores.length)
                    ? renderFinishedSemaphores[imageIndex]
                    : renderFinishedSemaphores[currentFrame % Math.max(1, renderFinishedSemaphores.length)];
            pSignal.set(ValueLayout.JAVA_LONG, 0, presentSem.address());
            VkSubmitInfo.pSignalSemaphores(submitInfo, pSignal);

            int res;
            synchronized (QUEUE_LOCK) {
                res = Vulkan.vkQueueSubmit(graphicsQueue, 1, submitInfo, inFlightFences[currentFrame]);
            }
            if (res != Vulkan.VK_SUCCESS()) {
                if (res == -4 /* VK_ERROR_DEVICE_LOST */) {
                    deviceLost = true;
                    LOGGER.error("[VulkanContext] VK_ERROR_DEVICE_LOST on vkQueueSubmit; halting further Vulkan submissions.");
                } else {
                    LOGGER.error("[VulkanContext] Failed submitting graphics queue: {}", res);
                }
            } else {
                long submitNowNs = System.nanoTime();
                if (recordedTimestamps) {
                    slotFrameIntervalNs[currentFrame] = (prevSubmitWallNs > 0L) ? (submitNowNs - prevSubmitWallNs) : 16_666_667L;
                    slotHasPendingTimestamps[currentFrame] = true;
                }
                prevSubmitWallNs = submitNowNs;

                // Direct Ganesh GPU Skia swapchain composite when GPU-backed Skia overlay is pending
                boolean leftColorAtt = VulkanDrawBridge.getInstance().consumeLeftSwapchainInColorAttachment();
                net.chiretallyn.skia.SkiaSurface skiaOverlay = net.chiretallyn.skia.SkiaVulkanContext.consumePendingSwapchainOverlay();
                if (skiaOverlay != null && net.chiretallyn.skia.SkiaVulkanContext.isSwapchainWrapped(imageIndex)) {
                    MemorySegment pInFlight = arena.allocateFrom(ValueLayout.JAVA_LONG, inFlightFences[currentFrame].address());
                    Vulkan.vkWaitForFences(device, 1, pInFlight, Vulkan.VK_TRUE(), -1L);
                    MemorySegment swapImg = swapchain.getImage(imageIndex);
                    if (!leftColorAtt) {
                        transitionSwapchainImage(swapImg, 1000001002 /* PRESENT_SRC_KHR */, 2 /* COLOR_ATTACHMENT_OPTIMAL */,
                                0, 0x00000100 | 0x00000080 /* WRITE | READ */,
                                Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                                Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT());
                    }
                    boolean drewSkia;
                    synchronized (QUEUE_LOCK) {
                        drewSkia = net.chiretallyn.skia.SkiaVulkanContext.compositeSwapchainFrame(imageIndex, skiaOverlay);
                    }
                    if (drewSkia || leftColorAtt) {
                        transitionSwapchainImageToPresent(swapImg);
                    }
                } else if (leftColorAtt) {
                    MemorySegment pInFlight = arena.allocateFrom(ValueLayout.JAVA_LONG, inFlightFences[currentFrame].address());
                    Vulkan.vkWaitForFences(device, 1, pInFlight, Vulkan.VK_TRUE(), -1L);
                    transitionSwapchainImageToPresent(swapchain.getImage(imageIndex));
                }
            }

            // Present frame
            synchronized (QUEUE_LOCK) {
                res = swapchain.present(presentQueue, presentSem, imageIndex);
            }
            if (res == 1000001004 /* VK_ERROR_OUT_OF_DATE_KHR */ || res == 1000001003 /* VK_SUBOPTIMAL_KHR */ || framebufferResized) {
                framebufferResized = false;
                swapchain.recreate(windowWidth, windowHeight);
                recreateRenderFinishedSemaphoresLocked();
                int sw = Math.max(1, swapchain.getWidth());
                int sh = Math.max(1, swapchain.getHeight());
                this.windowWidth = sw;
                this.windowHeight = sh;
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
            }

            long totalFrames = currentFrameIndex.getAndIncrement();
            slotSubmittedFrame[currentFrame] = totalFrames;
            if (totalFrames > 0 && totalFrames % 300 == 0) {
                LOGGER.info("[VulkanContext] In-Flight Frame #{} presented cleanly to swapchain (Window: {}x{}, GpuTime: {} ms, GpuOverhead: {}%) | {}.",
                        totalFrames, windowWidth, windowHeight,
                        String.format("%.3f", lastGpuFrameTimeMs), String.format("%.1f", engineGpuOverheadPercent),
                        net.chiretallyn.jing_zero.memory.LwjglZeroGuard.summary());
            }
            currentFrame = (currentFrame + 1) % MAX_FRAMES_IN_FLIGHT;
        }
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

        VulkanDrawBridge.getInstance().destroyBuffers();
        net.chiretallyn.jing_zero.terrain.DIBSSGpuPipeline.getInstance().destroy();
        net.chiretallyn.jing_zero.terrain.DistantHorizonsSvoEngine.getInstance().destroy();
        ShaderSystem.getInstance().destroy(device);
        net.chiretallyn.jing_zero.shader.ShadercCompiler.shutdown();
        VulkanGraphicsPipeline.getInstance().destroy();
        VulkanHiZPyramid.getInstance().destroy();
        VulkanPipelineCacheManager.getInstance().saveAndDestroy(device);
        net.chiretallyn.jing_zero.ui.SkiaImagePipeline.getInstance().clearCaches();
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().destroy();
        Vulkan2DRenderer.getInstance().destroyBuffer();
        dmaEngine.destroy();
        VulkanSlabAllocator.getInstance().destroyAll();
        VulkanVmaAllocator.getInstance().destroy();
        VulkanFastCmd.resetDeviceProcs();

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

    private void drainDeferredActionsUpTo(long retiredFrame) {
        if (retiredFrame < 0L) return;
        VarHandle.acquireFence();
        DeferredAction da;
        while ((da = deferredQueue.peek()) != null) {
            if (da.frameIndex <= retiredFrame) {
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
    public void deferCleanup(Runnable cleanupAction) {
        enqueueDeferredDestruction(cleanupAction);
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
        deferredQueue.offer(new DeferredAction(frame, cleanupAction));
        VarHandle.fullFence();
    }

    public int findMemoryType(int typeFilter, int properties) {
        if (physicalDeviceInfo == null || physicalDeviceInfo.device() == null) return -1;
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDeviceInfo.device(), memProps);

            int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
            MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);

            for (int i = 0; i < typeCount; i++) {
                if ((typeFilter & (1 << i)) != 0) {
                    MemorySegment typeSlice = VkMemoryType.asSlice(memTypes, i);
                    int flags = VkMemoryType.propertyFlags(typeSlice);
                    if ((flags & properties) == properties) {
                        return i;
                    }
                }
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
            boolean conc = concurrentTransferGraphics && dmaEngine.isInitialized() && dmaEngine.isDedicatedTransferQueue();
            if (tryRebar && dmaEngine.isInitialized() && dmaEngine.hasRebarBudget() && dmaEngine.tryReserveRebar(sizeBytes)) {
                var rebarCarrier = vma.allocateBuffer(sizeBytes, usageFlags, primaryFlags, conc, gFam, tFam);
                if (rebarCarrier != null) {
                    return new StreamingBufferAllocation(rebarCarrier, true, sizeBytes);
                }
                dmaEngine.releaseRebar(sizeBytes);
            }
            var vmaCarrier = vma.allocateBuffer(sizeBytes, usageFlags, fallbackFlags, conc, gFam, tFam);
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
            if (concurrentTransferGraphics && dmaEngine.isInitialized() && dmaEngine.isDedicatedTransferQueue()
                    && tFam >= 0 && tFam != gFam) {
                MemorySegment pFamilies = arena.allocateFrom(ValueLayout.JAVA_INT, gFam, tFam);
                VkBufferCreateInfo.sharingMode(bufInfo, 1 /* VK_SHARING_MODE_CONCURRENT */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, 2);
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
                throw new IllegalStateException("[VulkanContext] Failed to create VkBuffer: " + res);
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
                    throw new IllegalStateException("[VulkanContext] Failed to allocate device memory: " + res);
                }
                memoryHandle = pMem.get(ValueLayout.JAVA_LONG, 0);
            }

            Vulkan.vkBindBufferMemory(device, MemorySegment.ofAddress(bufferHandle), MemorySegment.ofAddress(memoryHandle), 0L);

            var carrier = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.createBufferCarrier(device, bufferHandle, memoryHandle, reqSize);
            return new StreamingBufferAllocation(carrier, usedRebar, reservedRebarBytes);
        }
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createImageCarrier(
            int width, int height, int format, int usageFlags, int propertyFlags) {
        return createImageCarrier(width, height, format, usageFlags, propertyFlags, 1);
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createImageCarrier(
            int width, int height, int format, int usageFlags, int propertyFlags, int mipLevels) {
        if (device.equals(MemorySegment.NULL) || width <= 0 || height <= 0) {
            throw new IllegalStateException("[VulkanContext] Cannot allocate image: device not ready or invalid dimensions");
        }
        int levels = Math.max(1, mipLevels);

        VulkanVmaAllocator vma = VulkanVmaAllocator.getInstance();
        if (vma.isAvailable()) {
            var vmaImg = vma.allocateImage(width, height, format, usageFlags, propertyFlags, levels);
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
                throw new IllegalStateException("[VulkanContext] Failed to create VkImage: " + res);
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
            res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
            if (res != Vulkan.VK_SUCCESS()) {
                Vulkan.vkDestroyImage(device, MemorySegment.ofAddress(imageHandle), vkAlloc);
                throw new IllegalStateException("[VulkanContext] Failed to allocate device memory for image: " + res);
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
            VkImageSubresourceRange.aspectMask(range, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
            VkImageSubresourceRange.baseMipLevel(range, 0);
            VkImageSubresourceRange.levelCount(range, 1);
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

    public boolean isInitialized() { return initialized; }
    public boolean isRayTracingEnabled() { return rayTracingEnabled && userRayTracingEnabled; }
    public boolean isHardwareRayTracingSupported() { return rayTracingEnabled; }
    public void setUserRayTracingEnabled(boolean enabled) { this.userRayTracingEnabled = enabled; }
    public boolean isUserRayTracingEnabled() { return userRayTracingEnabled; }
    public long getWindowHandle() { return windowHandle; }
    public int getWindowWidth() { return windowWidth; }
    public int getWindowHeight() { return windowHeight; }
    public MemorySegment getVkInstance() { return instance; }
    public MemorySegment getDevice() { return device; }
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

    private void transitionSwapchainImage(MemorySegment vkImage, int oldLayout, int newLayout,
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
     */
    public void submitAndWaitFence(MemorySegment queue, MemorySegment submitInfo, MemorySegment fence, Arena arena) {
        if (device.equals(MemorySegment.NULL) || queue == null || queue.equals(MemorySegment.NULL)) return;
        if (fence != null && !fence.equals(MemorySegment.NULL)) {
            MemorySegment pFence = arena.allocateFrom(ValueLayout.JAVA_LONG, fence.address());
            VulkanFastCmd.resetFences(device.address(), 1, pFence.address());
            int submitRes;
            synchronized (QUEUE_LOCK) {
                submitRes = Vulkan.vkQueueSubmit(queue, 1, submitInfo, fence);
            }
            if (submitRes == Vulkan.VK_SUCCESS()) {
                Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 5_000_000_000L);
            }
        } else {
            synchronized (QUEUE_LOCK) {
                Vulkan.vkQueueSubmit(queue, 1, submitInfo, MemorySegment.NULL);
                Vulkan.vkQueueWaitIdle(queue);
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

    public MemorySegment getDeviceProc(String name) {
        if (device.equals(MemorySegment.NULL)) return MemorySegment.NULL;
        return deviceProcCache.computeIfAbsent(name, n -> {
            try (Arena a = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment pfn = Vulkan.vkGetDeviceProcAddr(device, a.allocateFrom(n));
                return (pfn != null) ? pfn : MemorySegment.NULL;
            }
        });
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
