package net.chiretallyn.vulkan;

/**
 * Root native binding exception for net.chiretallyn.vulkan.
 */
public class VulkanException extends RuntimeException {

    private final int nativeErrorCode;

    public VulkanException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public VulkanException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public VulkanException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public VulkanException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}