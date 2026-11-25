package net.chiretallyn.vulkan.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.vulkan.Vulkan;
import net.chiretallyn.vulkan.VulkanLoader;

/** Base Khronos Vulkan 1.4 / HWRT exception directly bound to {@link Vulkan} {@code VkResult} codes. */
public class VulkanException extends JingZeroException {
    public VulkanException(String message) { super("vulkan", 0, "VK_ERROR", message, null); }
    public VulkanException(String message, Throwable cause) { super("vulkan", 0, "VK_ERROR", message, cause); }
    public VulkanException(int vkResult, String message) { super("vulkan", vkResult, describeError(vkResult), message, null); }
    public VulkanException(int vkResult, String errName, String message, Throwable cause) { super("vulkan", vkResult, errName, message, cause); }

    public static void check(int vkResult, String operation) {
        if (vkResult == Vulkan.VK_SUCCESS() || vkResult == Vulkan.VK_SUBOPTIMAL_KHR()) return;
        if (vkResult == Vulkan.VK_ERROR_DEVICE_LOST()) throw new DeviceLostException(vkResult, operation + " GPU device lost (TDR/reset)");
        if (vkResult == Vulkan.VK_ERROR_OUT_OF_DATE_KHR()) throw new SwapchainException(vkResult, operation + " swapchain out of date");
        if (vkResult == Vulkan.VK_ERROR_OUT_OF_POOL_MEMORY()) throw new DescriptorPoolException(vkResult, operation + " descriptor pool exhausted");
        throw new VulkanException(vkResult, operation + " failed");
    }

    public static boolean isNativeAvailable() { return VulkanLoader.isLoaded(); }

    public static String describeError(int vkResult) {
        if (vkResult == Vulkan.VK_SUCCESS()) return "VK_SUCCESS";
        if (vkResult == Vulkan.VK_SUBOPTIMAL_KHR()) return "VK_SUBOPTIMAL_KHR";
        if (vkResult == Vulkan.VK_ERROR_OUT_OF_DATE_KHR()) return "VK_ERROR_OUT_OF_DATE_KHR";
        if (vkResult == Vulkan.VK_ERROR_DEVICE_LOST()) return "VK_ERROR_DEVICE_LOST";
        if (vkResult == Vulkan.VK_ERROR_OUT_OF_POOL_MEMORY()) return "VK_ERROR_OUT_OF_POOL_MEMORY";
        if (vkResult == Vulkan.VK_ERROR_OUT_OF_HOST_MEMORY()) return "VK_ERROR_OUT_OF_HOST_MEMORY";
        if (vkResult == Vulkan.VK_ERROR_OUT_OF_DEVICE_MEMORY()) return "VK_ERROR_OUT_OF_DEVICE_MEMORY";
        return "VkResult(" + vkResult + ")";
    }
}