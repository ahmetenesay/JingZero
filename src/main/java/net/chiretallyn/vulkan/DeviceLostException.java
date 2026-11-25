package net.chiretallyn.vulkan;

/**
 * net.chiretallyn.vulkan native exception: DeviceLostException.
 */
public class DeviceLostException extends VulkanException {

    private final int nativeErrorCode;

    public DeviceLostException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DeviceLostException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DeviceLostException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DeviceLostException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}