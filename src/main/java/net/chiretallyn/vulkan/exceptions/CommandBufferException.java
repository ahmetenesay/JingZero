package net.chiretallyn.vulkan.exceptions;

/** Specialized {@code vulkan} exception {@code CommandBufferException}. */
public class CommandBufferException extends VulkanException {
    public CommandBufferException(String message) { super(0, "CommandBufferException", message, null); }
    public CommandBufferException(String message, Throwable cause) { super(0, "CommandBufferException", message, cause); }
    public CommandBufferException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public CommandBufferException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}