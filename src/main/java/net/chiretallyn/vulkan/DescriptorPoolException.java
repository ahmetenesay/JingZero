package net.chiretallyn.vulkan;

/**
 * net.chiretallyn.vulkan native exception: DescriptorPoolException.
 */
public class DescriptorPoolException extends VulkanException {

    private final int nativeErrorCode;

    public DescriptorPoolException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DescriptorPoolException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DescriptorPoolException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DescriptorPoolException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}