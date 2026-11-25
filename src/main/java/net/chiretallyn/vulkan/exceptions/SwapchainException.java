package net.chiretallyn.vulkan.exceptions;

/** Specialized {@code vulkan} exception {@code SwapchainException}. */
public class SwapchainException extends VulkanException {
    public SwapchainException(String message) { super(0, "SwapchainException", message, null); }
    public SwapchainException(String message, Throwable cause) { super(0, "SwapchainException", message, cause); }
    public SwapchainException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SwapchainException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}