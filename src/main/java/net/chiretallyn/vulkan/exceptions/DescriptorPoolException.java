package net.chiretallyn.vulkan.exceptions;

/** Specialized {@code vulkan} exception {@code DescriptorPoolException}. */
public class DescriptorPoolException extends VulkanException {
    public DescriptorPoolException(String message) { super(0, "DescriptorPoolException", message, null); }
    public DescriptorPoolException(String message, Throwable cause) { super(0, "DescriptorPoolException", message, cause); }
    public DescriptorPoolException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DescriptorPoolException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}