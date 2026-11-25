package net.chiretallyn.vulkan.exceptions;

/** Specialized {@code vulkan} exception {@code QueueSubmitException}. */
public class QueueSubmitException extends VulkanException {
    public QueueSubmitException(String message) { super(0, "QueueSubmitException", message, null); }
    public QueueSubmitException(String message, Throwable cause) { super(0, "QueueSubmitException", message, cause); }
    public QueueSubmitException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public QueueSubmitException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}