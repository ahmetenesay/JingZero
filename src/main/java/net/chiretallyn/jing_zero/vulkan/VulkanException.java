package net.chiretallyn.jing_zero.vulkan;

import java.util.Locale;

/**
 * Unchecked exception wrapping fatal Vulkan {@code VkResult} error codes with human-readable
 * names, pipeline stage context, and active frame/slot metadata.
 * <p>
 * Replaces opaque numeric logs (e.g. {@code returned -4}) with structured Java diagnostics
 * that unwind cleanly into Forge/Minecraft crash reports when {@code -Djz.vkFailFast=true}.
 */
public class VulkanException extends RuntimeException {

    private final int vkResult;
    private final String vkResultName;
    private final String stage;
    private final long frameIndex;
    private final int slotIndex;

    public VulkanException(int vkResult, String stage, long frameIndex, int slotIndex, String detail) {
        this(vkResult, stage, frameIndex, slotIndex, detail, null);
    }

    public VulkanException(int vkResult, String stage, long frameIndex, int slotIndex, String detail, Throwable cause) {
        super(formatMessage(vkResult, stage, frameIndex, slotIndex, detail), cause);
        this.vkResult = vkResult;
        this.vkResultName = describeVkResult(vkResult);
        this.stage = (stage != null && !stage.isBlank()) ? stage : "unknown";
        this.frameIndex = frameIndex;
        this.slotIndex = slotIndex;
    }

    private static String formatMessage(int vkResult, String stage, long frameIndex, int slotIndex, String detail) {
        String name = describeVkResult(vkResult);
        String safeStage = (stage != null && !stage.isBlank()) ? stage : "unknown";
        StringBuilder sb = new StringBuilder(160);
        sb.append('[').append(name).append(" (").append(vkResult).append(")] stage='").append(safeStage).append('\'');
        if (frameIndex >= 0L) {
            sb.append(" | frame=").append(frameIndex);
        }
        if (slotIndex >= 0) {
            sb.append(" | slot=").append(slotIndex);
        }
        if (detail != null && !detail.isBlank()) {
            sb.append(" | ").append(detail.trim());
        }
        return sb.toString();
    }

    /**
     * Throws a {@link VulkanException} (or {@link VulkanDeviceLostException} for {@code -4})
     * when {@code vkResult < 0} and the code is considered fatal (not recoverable swapchain resize).
     */
    public static void checkSuccess(int vkResult, String stage, long frameIndex, int slotIndex) {
        if (vkResult == 0 /* VK_SUCCESS */) {
            return;
        }
        if (vkResult == -4 /* VK_ERROR_DEVICE_LOST */) {
            VulkanContext ctx = VulkanContext.getInstance();
            ctx.markDeviceLost(stage + " returned VK_ERROR_DEVICE_LOST (-4)");
            VulkanDeviceLostException existing = ctx.getFatalDeviceLostException();
            if (existing != null) {
                throw existing;
            }
            throw new VulkanDeviceLostException(stage, frameIndex, slotIndex,
                    "GPU device lost during " + stage, null, java.util.List.of(), java.util.List.of(), "", null);
        }
        if (vkResult < 0) {
            throw new VulkanException(vkResult, stage, frameIndex, slotIndex, "Vulkan call failed");
        }
    }

    /**
     * Returns {@code true} for negative Vulkan error codes that cannot be recovered by a swapchain recreate.
     */
    public static boolean isFatalVkResult(int code) {
        return code < 0
                && code != -1000001004 /* VK_ERROR_OUT_OF_DATE_KHR */
                && code != -1000000000 /* VK_ERROR_SURFACE_LOST_KHR */
                && code != -1000255000 /* VK_ERROR_FULL_SCREEN_EXCLUSIVE_MODE_LOST_EXT */;
    }

    /**
     * Translates standard Vulkan 1.0–1.4, KHR, EXT, and NV {@code VkResult} codes into readable names.
     */
    public static String describeVkResult(int code) {
        return switch (code) {
            case 0 -> "VK_SUCCESS";
            case 1 -> "VK_NOT_READY";
            case 2 -> "VK_TIMEOUT";
            case 3 -> "VK_EVENT_SET";
            case 4 -> "VK_EVENT_RESET";
            case 5 -> "VK_INCOMPLETE";
            case -1 -> "VK_ERROR_OUT_OF_HOST_MEMORY";
            case -2 -> "VK_ERROR_OUT_OF_DEVICE_MEMORY";
            case -3 -> "VK_ERROR_INITIALIZATION_FAILED";
            case -4 -> "VK_ERROR_DEVICE_LOST";
            case -5 -> "VK_ERROR_MEMORY_MAP_FAILED";
            case -6 -> "VK_ERROR_LAYER_NOT_PRESENT";
            case -7 -> "VK_ERROR_EXTENSION_NOT_PRESENT";
            case -8 -> "VK_ERROR_FEATURE_NOT_PRESENT";
            case -9 -> "VK_ERROR_INCOMPATIBLE_DRIVER";
            case -10 -> "VK_ERROR_TOO_MANY_OBJECTS";
            case -11 -> "VK_ERROR_FORMAT_NOT_SUPPORTED";
            case -12 -> "VK_ERROR_FRAGMENTED_POOL";
            case -13 -> "VK_ERROR_UNKNOWN";
            case -1000000000 -> "VK_ERROR_SURFACE_LOST_KHR";
            case -1000000001 -> "VK_ERROR_NATIVE_WINDOW_IN_USE_KHR";
            case 1000001003 -> "VK_SUBOPTIMAL_KHR";
            case -1000001004 -> "VK_ERROR_OUT_OF_DATE_KHR";
            case -1000003001 -> "VK_ERROR_INCOMPATIBLE_DISPLAY_KHR";
            case -1000011001 -> "VK_ERROR_VALIDATION_FAILED_EXT";
            case -1000012000 -> "VK_ERROR_INVALID_SHADER_NV";
            case -1000069000 -> "VK_ERROR_OUT_OF_POOL_MEMORY";
            case -1000072003 -> "VK_ERROR_INVALID_EXTERNAL_HANDLE";
            case -1000161000 -> "VK_ERROR_FRAGMENTATION";
            case -1000255000 -> "VK_ERROR_FULL_SCREEN_EXCLUSIVE_MODE_LOST_EXT";
            case -1000257000 -> "VK_ERROR_INVALID_OPAQUE_CAPTURE_ADDRESS";
            case -1000338000 -> "VK_ERROR_COMPRESSION_EXHAUSTED_EXT";
            case 1000268000 -> "VK_THREAD_IDLE_KHR";
            case 1000268001 -> "VK_THREAD_DONE_KHR";
            case 1000268002 -> "VK_OPERATION_DEFERRED_KHR";
            case 1000268003 -> "VK_OPERATION_NOT_DEFERRED_KHR";
            case 1000297000 -> "VK_PIPELINE_COMPILE_REQUIRED";
            default -> String.format(Locale.ROOT, "VK_RESULT_%d (0x%08X)", code, code);
        };
    }

    public int getVkResult() {
        return vkResult;
    }

    public String getVkResultName() {
        return vkResultName;
    }

    public String getStage() {
        return stage;
    }

    public long getFrameIndex() {
        return frameIndex;
    }

    public int getSlotIndex() {
        return slotIndex;
    }
}
