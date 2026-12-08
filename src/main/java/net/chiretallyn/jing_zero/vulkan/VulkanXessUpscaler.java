package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.xess.XeSS;
import net.chiretallyn.xess.XessLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Experimental Intel XeSS Vulkan 1.4 Upscaler Bridge.
 * <p>
 * Wraps {@link XeSS#xessVKCreateContext}, {@link XeSS#xessVKInit}, and {@link XeSS#xessVKExecute}
 * via Panama FFM. Falls back cleanly to standard spatial/temporal output if XeSS is unavailable
 * or returns a non-zero status code.
 */
public final class VulkanXessUpscaler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-XeSS");
    private static final VulkanXessUpscaler INSTANCE = new VulkanXessUpscaler();

    private static final int XESS_RESULT_SUCCESS = 0;
    private static final int XESS_INIT_FLAG_NONE = 0;

    private MemorySegment xessContext = MemorySegment.NULL;
    private boolean initAttempted = false;
    private boolean initialized = false;
    private int activeOutW = 0;
    private int activeOutH = 0;
    private int activeQuality = -1;

    private VulkanXessUpscaler() {
    }

    public static VulkanXessUpscaler getInstance() {
        return INSTANCE;
    }

    private static void writeImageInfo(
            MemorySegment buf, long base,
            MemorySegment view, MemorySegment image,
            int vkFormat, int w, int h) {
        buf.set(ValueLayout.JAVA_LONG, base, view.address());
        buf.set(ValueLayout.JAVA_LONG, base + 8L, image.address());
        buf.set(ValueLayout.JAVA_INT, base + 16L, 1); // VK_IMAGE_ASPECT_COLOR_BIT
        buf.set(ValueLayout.JAVA_INT, base + 20L, 0);
        buf.set(ValueLayout.JAVA_INT, base + 24L, 1);
        buf.set(ValueLayout.JAVA_INT, base + 28L, 0);
        buf.set(ValueLayout.JAVA_INT, base + 32L, 1);
        buf.set(ValueLayout.JAVA_INT, base + 36L, vkFormat);
        buf.set(ValueLayout.JAVA_INT, base + 40L, w);
        buf.set(ValueLayout.JAVA_INT, base + 44L, h);
    }

    private static int mapQualitySetting(int upscalingMode) {
        return switch (upscalingMode) {
            case 0, 2 -> XeSS.XESS_QUALITY_SETTING_QUALITY();
            case 1 -> XeSS.XESS_QUALITY_SETTING_BALANCED();
            case 3 -> XeSS.XESS_QUALITY_SETTING_PERFORMANCE();
            case 4 -> XeSS.XESS_QUALITY_SETTING_ULTRA_PERFORMANCE();
            case 5 -> XeSS.XESS_QUALITY_SETTING_ULTRA_QUALITY();
            default -> XeSS.XESS_QUALITY_SETTING_AA();
        };
    }

    public synchronized boolean ensureInitialized(
            MemorySegment vkInstance,
            MemorySegment vkPhysicalDevice,
            MemorySegment vkDevice,
            int outputWidth,
            int outputHeight,
            int upscalingMode) {
        if (outputWidth <= 0 || outputHeight <= 0) return false;
        int quality = mapQualitySetting(upscalingMode);
        if (initialized && activeOutW == outputWidth && activeOutH == outputHeight && activeQuality == quality) {
            return true;
        }
        if (initAttempted && xessContext.equals(MemorySegment.NULL)) {
            return false;
        }

        try {
            if (!XessLoader.isAvailable()) {
                initAttempted = true;
                LOGGER.warn("[VulkanXessUpscaler] libxess native library unavailable; falling back.");
                return false;
            }
            initAttempted = true;

            try (Arena arena = Arena.ofConfined()) {
                if (xessContext.equals(MemorySegment.NULL)) {
                    MemorySegment pCtx = arena.allocate(ValueLayout.JAVA_LONG);
                    int res = XeSS.xessVKCreateContext(vkInstance, vkPhysicalDevice, vkDevice, pCtx);
                    if (res != XESS_RESULT_SUCCESS) {
                        LOGGER.warn("[VulkanXessUpscaler] xessVKCreateContext failed (code={}); falling back.", res);
                        return false;
                    }
                    xessContext = MemorySegment.ofAddress(pCtx.get(ValueLayout.JAVA_LONG, 0L));
                }

                // xess_vk_init_params_t layout (xess_vk.h):
                // offset 0:  xess_2d_t outputResolution (uint32 x, uint32 y) [8 bytes]
                // offset 8:  xess_quality_settings_t qualitySetting (int32) [4 bytes]
                // offset 12: uint32_t initFlags [4 bytes]
                // offset 16: uint32_t creationNodeMask [4 bytes]
                // offset 20: uint32_t visibleNodeMask [4 bytes]
                // offset 24: VkBuffer tempBufferHeap (uint64) [8 bytes]
                // offset 32: uint32_t bufferHeapOffset [4 bytes]
                // offset 36: uint32_t pad [4 bytes]
                // offset 40: VkImage tempTextureHeap (uint64) [8 bytes]
                // offset 48: uint32_t textureHeapOffset [4 bytes]
                // offset 52: uint32_t pad [4 bytes]
                // offset 56: VkPipelineCache pipelineCache (uint64) [8 bytes]
                MemorySegment initParams = arena.allocate(64L, 8L);
                initParams.set(ValueLayout.JAVA_INT, 0L, outputWidth);
                initParams.set(ValueLayout.JAVA_INT, 4L, outputHeight);
                initParams.set(ValueLayout.JAVA_INT, 8L, quality);
                initParams.set(ValueLayout.JAVA_INT, 12L, XESS_INIT_FLAG_NONE);
                initParams.set(ValueLayout.JAVA_INT, 16L, 0);
                initParams.set(ValueLayout.JAVA_INT, 20L, 0);

                int initRes = XeSS.xessVKInit(xessContext, initParams);
                if (initRes != XESS_RESULT_SUCCESS) {
                    LOGGER.warn("[VulkanXessUpscaler] xessVKInit({}x{}, q={}) failed (code={}); falling back.",
                            outputWidth, outputHeight, quality, initRes);
                    initialized = false;
                    return false;
                }

                this.activeOutW = outputWidth;
                this.activeOutH = outputHeight;
                this.activeQuality = quality;
                this.initialized = true;
                LOGGER.info("[VulkanXessUpscaler] Intel XeSS initialized ({}x{}, quality={}).",
                        outputWidth, outputHeight, quality);
                return true;
            }
        } catch (Throwable t) {
            initAttempted = true;
            initialized = false;
            LOGGER.warn("[VulkanXessUpscaler] XeSS init exception: {}", t.getMessage());
            return false;
        }
    }

    public synchronized boolean execute(
            MemorySegment cmd,
            MemorySegment colorImage, MemorySegment colorView, int colorW, int colorH, int colorFormat,
            MemorySegment motionImage, MemorySegment motionView, int motionFormat,
            MemorySegment depthImage, MemorySegment depthView, int depthFormat,
            MemorySegment outputImage, MemorySegment outputView, int outW, int outH, int outFormat,
            float jitterX, float jitterY, boolean resetHistory) {
        if (!initialized || xessContext.equals(MemorySegment.NULL)) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            // xess_vk_image_view_info = 32 bytes:
            // +0: VkImageView imageView (8B), +8: VkImage image (8B), +16: VkImageSubresourceRange (aspectMask=1, baseMip=0, levelCount=1, baseLayer=0, layerCount=1 -> 20B), +36: VkFormat format (4B), +40: uint32 width, +44: uint32 height = 48B
            // xess_vk_execute_params_t:
            // colorTexture (48B @0), velocityTexture (48B @48), depthTexture (48B @96),
            // exposureScaleTexture (48B @144), responsivePixelMaskTexture (48B @192),
            // outputTexture (48B @240),
            // jitterOffsetX (f32 @288), jitterOffsetY (f32 @292), exposureScale (f32 @296),
            // resetHistory (u32 @300), inputWidth (u32 @304), inputHeight (u32 @308),
            // inputColorBaseCoord (2x u32 @312), inputMotionVectorBaseCoord (2x u32 @320),
            // inputDepthBaseCoord (2x u32 @328), inputResponsiveMaskBaseCoord (2x u32 @336),
            // reserved (2x u32 @344), outputColorBaseCoord (2x u32 @352)
            MemorySegment execParams = arena.allocate(368L, 8L);
            writeImageInfo(execParams, 0L, colorView, colorImage, colorFormat, colorW, colorH);
            writeImageInfo(execParams, 48L, motionView, motionImage, motionFormat, colorW, colorH);
            writeImageInfo(execParams, 96L, depthView, depthImage, depthFormat, colorW, colorH);
            writeImageInfo(execParams, 240L, outputView, outputImage, outFormat, outW, outH);

            execParams.set(ValueLayout.JAVA_FLOAT, 288L, jitterX);
            execParams.set(ValueLayout.JAVA_FLOAT, 292L, jitterY);
            execParams.set(ValueLayout.JAVA_FLOAT, 296L, 1.0f);
            execParams.set(ValueLayout.JAVA_INT, 300L, resetHistory ? 1 : 0);
            execParams.set(ValueLayout.JAVA_INT, 304L, colorW);
            execParams.set(ValueLayout.JAVA_INT, 308L, colorH);

            int res = XeSS.xessVKExecute(xessContext, cmd, execParams);
            if (res != XESS_RESULT_SUCCESS) {
                LOGGER.warn("[VulkanXessUpscaler] xessVKExecute failed (code={}); falling back.", res);
                return false;
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanXessUpscaler] xessVKExecute exception: {}", t.getMessage());
            return false;
        }
    }

    public synchronized void destroy() {
        if (!xessContext.equals(MemorySegment.NULL)) {
            try {
                XeSS.xessDestroyContext(xessContext);
            } catch (Throwable ignored) {
            }
            xessContext = MemorySegment.NULL;
        }
        initialized = false;
        initAttempted = false;
    }
}
