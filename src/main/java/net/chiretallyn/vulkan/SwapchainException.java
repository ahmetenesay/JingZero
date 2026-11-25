package net.chiretallyn.vulkan;

/**
 * net.chiretallyn.vulkan native exception: SwapchainException.
 */
public class SwapchainException extends VulkanException {

    private final int nativeErrorCode;

    public SwapchainException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SwapchainException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SwapchainException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SwapchainException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}