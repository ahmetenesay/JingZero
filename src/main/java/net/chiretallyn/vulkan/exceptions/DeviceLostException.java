package net.chiretallyn.vulkan.exceptions;

/** Specialized {@code vulkan} exception {@code DeviceLostException}. */
public class DeviceLostException extends VulkanException {
    public DeviceLostException(String message) { super(0, "DeviceLostException", message, null); }
    public DeviceLostException(String message, Throwable cause) { super(0, "DeviceLostException", message, cause); }
    public DeviceLostException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DeviceLostException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}