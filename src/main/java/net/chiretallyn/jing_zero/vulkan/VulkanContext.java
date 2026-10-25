package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import net.chiretallyn.vulkan.VulkanLoader;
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

    // Subsystems
    private VulkanSwapchain swapchain = null;
    private MemorySegment commandPool = MemorySegment.NULL;
    private final MemorySegment[] commandBuffers = new MemorySegment[MAX_FRAMES_IN_FLIGHT];

    // Synchronization Objects
    private final MemorySegment[] imageAvailableSemaphores = new MemorySegment[MAX_FRAMES_IN_FLIGHT];
    private final MemorySegment[] renderFinishedSemaphores = new MemorySegment[MAX_FRAMES_IN_FLIGHT];
    private final MemorySegment[] inFlightFences = new MemorySegment[MAX_FRAMES_IN_FLIGHT];

    private int currentFrame = 0;
    private boolean framebufferResized = false;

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

            // 9. Initialize Native Texture Subsystem
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().init(
                this.device,
                this.physicalDeviceInfo,
                this.graphicsQueue,
                this.commandPool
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
            
            // Adaptively negotiate Vulkan 1.1 - 1.4 based on host loader and driver capabilities
            int targetApiVersion = Vulkan.VK_API_VERSION_1_4();
            try {
                MemorySegment pApi = arena.allocate(Vulkan.C_INT);
                int verRes = Vulkan.vkEnumerateInstanceVersion(pApi);
                if (verRes == Vulkan.VK_SUCCESS()) {
                    int driverVersion = pApi.get(ValueLayout.JAVA_INT, 0);
                    if (driverVersion < targetApiVersion) {
                        targetApiVersion = driverVersion;
                    }
                    int maj = (targetApiVersion >> 22) & 0x7F;
                    int min = (targetApiVersion >> 12) & 0x3FF;
                    LOGGER.info("[VulkanContext] Negotiated Instance API Version: {}.{}", maj, min);
                }
            } catch (Throwable t) {
                targetApiVersion = Vulkan.VK_API_VERSION_1_1();
                LOGGER.info("[VulkanContext] Legacy loader detected, falling back to Vulkan 1.1");
            }
            VkApplicationInfo.apiVersion(appInfo, targetApiVersion);

            List<MemorySegment> extensions = new ArrayList<>();
            extensions.add(Vulkan.VK_KHR_SURFACE_EXTENSION_NAME());

            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                extensions.add(Vulkan.VK_KHR_WIN32_SURFACE_EXTENSION_NAME());
            }

            MemorySegment pExtNames = arena.allocate(MemoryLayout.sequenceLayout(extensions.size(), Vulkan.C_POINTER));
            for (int i = 0; i < extensions.size(); i++) {
                pExtNames.setAtIndex(Vulkan.C_POINTER, i, extensions.get(i));
            }

            MemorySegment instInfo = VkInstanceCreateInfo.allocate(arena);
            VkInstanceCreateInfo.sType(instInfo, Vulkan.VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO());
            VkInstanceCreateInfo.pNext(instInfo, MemorySegment.NULL);
            VkInstanceCreateInfo.flags(instInfo, 0);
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

    private void createLogicalDevice() {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            int gFamily = physicalDeviceInfo.graphicsQueueFamily();
            int pFamily = physicalDeviceInfo.presentQueueFamily();

            int queueCount = (gFamily == pFamily) ? 1 : 2;
            MemorySegment queueInfos = VkDeviceQueueCreateInfo.allocateArray(queueCount, arena);

            MemorySegment pPriority = arena.allocateFrom(ValueLayout.JAVA_FLOAT, 1.0f);

            // Graphics Queue Info
            MemorySegment gSlice = VkDeviceQueueCreateInfo.asSlice(queueInfos, 0);
            VkDeviceQueueCreateInfo.sType(gSlice, Vulkan.VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO());
            VkDeviceQueueCreateInfo.pNext(gSlice, MemorySegment.NULL);
            VkDeviceQueueCreateInfo.flags(gSlice, 0);
            VkDeviceQueueCreateInfo.queueFamilyIndex(gSlice, gFamily);
            VkDeviceQueueCreateInfo.queueCount(gSlice, 1);
            VkDeviceQueueCreateInfo.pQueuePriorities(gSlice, pPriority);

            // Present Queue Info (if different)
            if (gFamily != pFamily) {
                MemorySegment pSlice = VkDeviceQueueCreateInfo.asSlice(queueInfos, 1);
                VkDeviceQueueCreateInfo.sType(pSlice, Vulkan.VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO());
                VkDeviceQueueCreateInfo.pNext(pSlice, MemorySegment.NULL);
                VkDeviceQueueCreateInfo.flags(pSlice, 0);
                VkDeviceQueueCreateInfo.queueFamilyIndex(pSlice, pFamily);
                VkDeviceQueueCreateInfo.queueCount(pSlice, 1);
                VkDeviceQueueCreateInfo.pQueuePriorities(pSlice, pPriority);
            }

            // Extensions: VK_KHR_swapchain
            MemorySegment pExtensions = arena.allocate(MemoryLayout.sequenceLayout(1, Vulkan.C_POINTER));
            pExtensions.setAtIndex(Vulkan.C_POINTER, 0, Vulkan.VK_KHR_SWAPCHAIN_EXTENSION_NAME());

            // Features
            MemorySegment deviceFeatures = VkPhysicalDeviceFeatures.allocate(arena);
            if (physicalDeviceInfo.supportsAnisotropy()) {
                VkPhysicalDeviceFeatures.samplerAnisotropy(deviceFeatures, Vulkan.VK_TRUE());
            }

            MemorySegment devInfo = VkDeviceCreateInfo.allocate(arena);
            VkDeviceCreateInfo.sType(devInfo, Vulkan.VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO());
            VkDeviceCreateInfo.pNext(devInfo, MemorySegment.NULL);
            VkDeviceCreateInfo.flags(devInfo, 0);
            VkDeviceCreateInfo.queueCreateInfoCount(devInfo, queueCount);
            VkDeviceCreateInfo.pQueueCreateInfos(devInfo, queueInfos);
            VkDeviceCreateInfo.enabledLayerCount(devInfo, 0);
            VkDeviceCreateInfo.ppEnabledLayerNames(devInfo, MemorySegment.NULL);
            VkDeviceCreateInfo.enabledExtensionCount(devInfo, 1);
            VkDeviceCreateInfo.ppEnabledExtensionNames(devInfo, pExtensions);
            VkDeviceCreateInfo.pEnabledFeatures(devInfo, deviceFeatures);

            MemorySegment pDevice = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateDevice(physicalDeviceInfo.device(), devInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pDevice);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanContext] vkCreateDevice failed with code: " + res);
            }

            this.device = MemorySegment.ofAddress(pDevice.get(ValueLayout.JAVA_LONG, 0));
            LOGGER.info("[VulkanContext] VkDevice created: 0x{}", Long.toHexString(this.device.address()));

            // Retrieve Queues
            MemorySegment pGQueue = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkGetDeviceQueue(this.device, gFamily, 0, pGQueue);
            this.graphicsQueue = MemorySegment.ofAddress(pGQueue.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pPQueue = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkGetDeviceQueue(this.device, pFamily, 0, pPQueue);
            this.presentQueue = MemorySegment.ofAddress(pPQueue.get(ValueLayout.JAVA_LONG, 0));

            LOGGER.info("[VulkanContext] Queues obtained: GraphicsQueue=0x{} | PresentQueue=0x{}",
                    Long.toHexString(this.graphicsQueue.address()), Long.toHexString(this.presentQueue.address()));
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

            LOGGER.info("[VulkanContext] Command Pool and {} Primary Command Buffers allocated.", MAX_FRAMES_IN_FLIGHT);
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

                Vulkan.vkCreateSemaphore(device, semInfo, vkAlloc, pHandle);
                renderFinishedSemaphores[i] = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));

                Vulkan.vkCreateFence(device, fenceInfo, vkAlloc, pHandle);
                inFlightFences[i] = MemorySegment.ofAddress(pHandle.get(ValueLayout.JAVA_LONG, 0));
            }

            LOGGER.info("[VulkanContext] In-Flight Synchronization Semaphores and Fences primed.");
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
        if (!initialized || swapchain == null) return -1;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pFence = arena.allocate(Vulkan.C_POINTER);
            pFence.set(ValueLayout.JAVA_LONG, 0, inFlightFences[currentFrame].address());

            // 1. Wait for previous frame using this slot (2 seconds timeout to prevent indefinite hang)
            int waitRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 2_000_000_000L /* 2 seconds */);
            if (waitRes != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanContext] vkWaitForFences returned code {}, resetting fence for slot {}", waitRes, currentFrame);
                Vulkan.vkResetFences(device, 1, pFence);
            }

            // 1.1 Drain deferred destruction actions for this frame slot (fence retired)
            long retiredFrame = slotSubmittedFrame[currentFrame];
            drainDeferredActionsUpTo(retiredFrame);

            // 2. Acquire Next Image
            int[] imageIndex = new int[]{-1};
            int res = swapchain.acquireNextImage(imageAvailableSemaphores[currentFrame], MemorySegment.NULL, imageIndex);

            if (res == 1000001004 /* VK_ERROR_OUT_OF_DATE_KHR */ || framebufferResized) {
                framebufferResized = false;
                swapchain.recreate(windowWidth, windowHeight);
                VulkanGraphicsPipeline.getInstance().createFramebuffers(
                    swapchain.getImageViews(),
                    windowWidth,
                    windowHeight
                );
                return -1;
            }

            // 3. Reset fence only if image acquisition succeeded
            Vulkan.vkResetFences(device, 1, pFence);
            return imageIndex[0];
        }
    }

    /**
     * Submits rendering commands and presents the rendered frame to the swapchain.
     */
    public synchronized void endFrame(int imageIndex) {
        if (!initialized || swapchain == null || imageIndex < 0) return;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment cmd = commandBuffers[currentFrame];
            Vulkan.vkResetCommandBuffer(cmd, 0);

            MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
            VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
            VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
            VkCommandBufferBeginInfo.flags(beginInfo, 1 /* VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT */);
            VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);
            Vulkan.vkBeginCommandBuffer(cmd, beginInfo);

            if (imageIndex < swapchain.getImages().size()) {
                try {
                    VulkanDrawBridge.getInstance().flush(cmd, imageIndex, windowWidth, windowHeight);
                } catch (Throwable t) {
                    LOGGER.error("[VulkanContext] Error flushing VulkanDrawBridge in frame {}: ", currentFrame, t);
                }
            }

            Vulkan.vkEndCommandBuffer(cmd);

            MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
            VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
            VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);

            // Wait on Image Available
            VkSubmitInfo.waitSemaphoreCount(submitInfo, 1);
            MemorySegment pWait = arena.allocate(Vulkan.C_POINTER);
            pWait.set(ValueLayout.JAVA_LONG, 0, imageAvailableSemaphores[currentFrame].address());
            VkSubmitInfo.pWaitSemaphores(submitInfo, pWait);

            MemorySegment pWaitStage = arena.allocateFrom(ValueLayout.JAVA_INT,
                    Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT() | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT());
            VkSubmitInfo.pWaitDstStageMask(submitInfo, pWaitStage);

            // Command buffer
            VkSubmitInfo.commandBufferCount(submitInfo, 1);
            MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
            pCmd.set(ValueLayout.JAVA_LONG, 0, cmd.address());
            VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

            // Signal Render Finished
            VkSubmitInfo.signalSemaphoreCount(submitInfo, 1);
            MemorySegment pSignal = arena.allocate(Vulkan.C_POINTER);
            pSignal.set(ValueLayout.JAVA_LONG, 0, renderFinishedSemaphores[currentFrame].address());
            VkSubmitInfo.pSignalSemaphores(submitInfo, pSignal);

            int res;
            synchronized (QUEUE_LOCK) {
                res = Vulkan.vkQueueSubmit(graphicsQueue, 1, submitInfo, inFlightFences[currentFrame]);
            }
            if (res != Vulkan.VK_SUCCESS()) {
                LOGGER.error("[VulkanContext] Failed submitting graphics queue: {}", res);
            }

            // Present frame
            synchronized (QUEUE_LOCK) {
                res = swapchain.present(presentQueue, renderFinishedSemaphores[currentFrame], imageIndex);
            }
            if (res == 1000001004 /* VK_ERROR_OUT_OF_DATE_KHR */ || res == 1000001003 /* VK_SUBOPTIMAL_KHR */ || framebufferResized) {
                framebufferResized = false;
                swapchain.recreate(windowWidth, windowHeight);
                VulkanGraphicsPipeline.getInstance().createFramebuffers(
                    swapchain.getImageViews(),
                    windowWidth,
                    windowHeight
                );
            }

            long totalFrames = currentFrameIndex.getAndIncrement();
            slotSubmittedFrame[currentFrame] = totalFrames;
            if (totalFrames > 0 && totalFrames % 300 == 0) {
                LOGGER.info("[VulkanContext] In-Flight Frame #{} presented cleanly to swapchain (Window: {}x{}).",
                        totalFrames, windowWidth, windowHeight);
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

        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

        for (int i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            if (inFlightFences[i] != null && !inFlightFences[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyFence(device, inFlightFences[i], vkAlloc);
            }
            if (imageAvailableSemaphores[i] != null && !imageAvailableSemaphores[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySemaphore(device, imageAvailableSemaphores[i], vkAlloc);
            }
            if (renderFinishedSemaphores[i] != null && !renderFinishedSemaphores[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySemaphore(device, renderFinishedSemaphores[i], vkAlloc);
            }
        }

        if (commandPool != null && !commandPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyCommandPool(device, commandPool, vkAlloc);
            commandPool = MemorySegment.NULL;
        }

        if (swapchain != null) {
            swapchain.destroy();
            swapchain = null;
        }

        VulkanDrawBridge.getInstance().destroyBuffers();
        VulkanGraphicsPipeline.getInstance().destroy();
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().destroy();
        Vulkan2DRenderer.getInstance().destroyBuffer();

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

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier createBufferCarrier(
            long sizeBytes, int usageFlags, int propertyFlags) {
        if (!initialized || device.equals(MemorySegment.NULL) || sizeBytes <= 0L) {
            throw new IllegalStateException("[VulkanContext] Cannot allocate buffer: context not ready or invalid size");
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, sizeBytes);
            VkBufferCreateInfo.usage(bufInfo, usageFlags);
            VkBufferCreateInfo.sharingMode(bufInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);
            VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, 0);
            VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, MemorySegment.NULL);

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

            int memTypeIndex = findMemoryType(typeFilter, propertyFlags);
            if (memTypeIndex == -1) {
                Vulkan.vkDestroyBuffer(device, MemorySegment.ofAddress(bufferHandle), vkAlloc);
                throw new IllegalStateException("[VulkanContext] No suitable memory type found for buffer");
            }

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memTypeIndex);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
            if (res != Vulkan.VK_SUCCESS()) {
                Vulkan.vkDestroyBuffer(device, MemorySegment.ofAddress(bufferHandle), vkAlloc);
                throw new IllegalStateException("[VulkanContext] Failed to allocate device memory: " + res);
            }
            long memoryHandle = pMem.get(ValueLayout.JAVA_LONG, 0);

            Vulkan.vkBindBufferMemory(device, MemorySegment.ofAddress(bufferHandle), MemorySegment.ofAddress(memoryHandle), 0L);

            return net.chiretallyn.jing_zero.memory.VulkanVramCleaner.createBufferCarrier(device, bufferHandle, memoryHandle, reqSize);
        }
    }

    public net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier createImageCarrier(
            int width, int height, int format, int usageFlags, int propertyFlags) {
        if (!initialized || device.equals(MemorySegment.NULL) || width <= 0 || height <= 0) {
            throw new IllegalStateException("[VulkanContext] Cannot allocate image: context not ready or invalid dimensions");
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

            VkImageCreateInfo.mipLevels(imgInfo, 1);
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
    public long getWindowHandle() { return windowHandle; }
    public int getWindowWidth() { return windowWidth; }
    public int getWindowHeight() { return windowHeight; }
    public MemorySegment getVkInstance() { return instance; }
    public MemorySegment getDevice() { return device; }
    public MemorySegment getGraphicsQueue() { return graphicsQueue; }
    public VulkanSwapchain getSwapchain() { return swapchain; }
    public VulkanDeviceSelector.PhysicalDeviceInfo getPhysicalDeviceInfo() { return physicalDeviceInfo; }
}
