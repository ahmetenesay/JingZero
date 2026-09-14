package net.chiretallyn.xess;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import net.chiretallyn.xess.core.*;
import net.chiretallyn.xess.vulkan.*;

/**
 * High-level Vulkan wrapper for Intel XeSS (Xe Super Sampling) in JingZero.
 * <p>
 * Handles context lifecycle, pipeline compilation, resolution negotiation,
 * and command buffer recording for AI-accelerated upscaling.
 */
public class XessContext implements AutoCloseable {

    private final MemorySegment hContext;
    private final Arena arena;
    private boolean initialized = false;
    private boolean destroyed = false;

    static {
        XessLoader.load();
    }

    private XessContext(MemorySegment hContext, Arena arena) {
        this.hContext = hContext;
        this.arena = arena;
    }

    /**
     * Creates a new XeSS Vulkan context for the given Vulkan instance, physical device, and logical device.
     *
     * @param vkInstance       Vulkan instance handle (VkInstance)
     * @param vkPhysicalDevice Vulkan physical device handle (VkPhysicalDevice)
     * @param vkDevice         Vulkan logical device handle (VkDevice)
     * @return a new XessContext instance
     */
    public static XessContext create(MemorySegment vkInstance, MemorySegment vkPhysicalDevice, MemorySegment vkDevice) {
        Arena arena = Arena.ofShared();
        MemorySegment phContext = arena.allocate(ValueLayout.ADDRESS);
        
        int result = XeSS.xessVKCreateContext(vkInstance, vkPhysicalDevice, vkDevice, phContext);
        if (result != XeSS.XESS_RESULT_SUCCESS()) {
            arena.close();
            throw new RuntimeException("xessVKCreateContext failed with code: " + result);
        }

        MemorySegment contextHandle = phContext.get(ValueLayout.ADDRESS, 0);
        return new XessContext(contextHandle, arena);
    }

    /**
     * Queries the optimal input render resolution for a target output resolution and quality setting.
     *
     * @param targetWidth  target display width (e.g. 1920 or 3840)
     * @param targetHeight target display height (e.g. 1080 or 2160)
     * @param quality      quality setting (e.g. {@link XeSS#XESS_QUALITY_SETTING_PERFORMANCE()})
     * @return int array of [inputWidth, inputHeight]
     */
    public int[] getOptimalInputResolution(int targetWidth, int targetHeight, int quality) {
        try (Arena local = Arena.ofConfined()) {
            MemorySegment targetRes = xess_2d_t.allocate(local);
            xess_2d_t.x(targetRes, targetWidth);
            xess_2d_t.y(targetRes, targetHeight);

            MemorySegment inputRes = xess_2d_t.allocate(local);
            int result = XeSS.xessGetInputResolution(hContext, targetRes, quality, inputRes);
            if (result != XeSS.XESS_RESULT_SUCCESS()) {
                throw new RuntimeException("xessGetInputResolution failed with code: " + result);
            }

            return new int[]{xess_2d_t.x(inputRes), xess_2d_t.y(inputRes)};
        }
    }

    /**
     * Compiles Vulkan compute pipelines for XeSS.
     *
     * @param pipelineCache Vulkan pipeline cache handle (or 0L)
     * @param blocking      whether to block until compilation finishes
     * @param initFlags     initialization flags (e.g. 0)
     */
    public void buildPipelines(MemorySegment pipelineCache, boolean blocking, int initFlags) {
        int result = XeSS.xessVKBuildPipelines(hContext, pipelineCache != null ? pipelineCache : MemorySegment.NULL, blocking, initFlags);
        if (result != XeSS.XESS_RESULT_SUCCESS()) {
            throw new RuntimeException("xessVKBuildPipelines failed with code: " + result);
        }
    }

    public void buildPipelines(long pipelineCache, boolean blocking, int initFlags) {
        buildPipelines(pipelineCache != 0L ? MemorySegment.ofAddress(pipelineCache) : MemorySegment.NULL, blocking, initFlags);
    }

    /**
     * Initializes XeSS for Vulkan with the specified parameters.
     *
     * @param outputWidth    target output resolution width
     * @param outputHeight   target output resolution height
     * @param qualitySetting XeSS quality preset
     * @param initFlags      initialization flags (e.g. XESS_INIT_FLAG_NONE)
     */
    public void init(int outputWidth, int outputHeight, int qualitySetting, int initFlags) {
        try (Arena local = Arena.ofConfined()) {
            MemorySegment params = xess_vk_init_params_t.allocate(local);
            MemorySegment outputRes = xess_vk_init_params_t.outputResolution(params);
            xess_2d_t.x(outputRes, outputWidth);
            xess_2d_t.y(outputRes, outputHeight);
            xess_vk_init_params_t.qualitySetting(params, qualitySetting);
            xess_vk_init_params_t.initFlags(params, initFlags);
            xess_vk_init_params_t.creationNodeMask(params, 0);
            xess_vk_init_params_t.visibleNodeMask(params, 0);
            xess_vk_init_params_t.tempBufferHeap(params, MemorySegment.NULL);
            xess_vk_init_params_t.bufferHeapOffset(params, 0L);
            xess_vk_init_params_t.tempTextureHeap(params, MemorySegment.NULL);
            xess_vk_init_params_t.textureHeapOffset(params, 0L);
            xess_vk_init_params_t.pipelineCache(params, MemorySegment.NULL);

            int result = XeSS.xessVKInit(hContext, params);
            if (result != XeSS.XESS_RESULT_SUCCESS()) {
                throw new RuntimeException("xessVKInit failed with code: " + result);
            }
            this.initialized = true;
        }
    }

    /**
     * Records XeSS upscaling commands into a Vulkan command buffer.
     *
     * @param commandBuffer Vulkan command buffer handle (VkCommandBuffer)
     * @param execParams    pre-populated execution parameters structure
     */
    public void execute(MemorySegment commandBuffer, MemorySegment execParams) {
        if (!initialized) {
            throw new IllegalStateException("XeSS context must be initialized before execution");
        }
        int result = XeSS.xessVKExecute(hContext, commandBuffer, execParams);
        if (result != XeSS.XESS_RESULT_SUCCESS()) {
            throw new RuntimeException("xessVKExecute failed with code: " + result);
        }
    }

    /**
     * Returns the underlying native XeSS context handle (xess_context_handle_t).
     */
    public MemorySegment handle() {
        return hContext;
    }

    public boolean isInitialized() {
        return initialized;
    }

    @Override
    public synchronized void close() {
        if (!destroyed) {
            destroyed = true;
            try {
                XeSS.xessDestroyContext(hContext);
            } finally {
                arena.close();
            }
        }
    }
}
