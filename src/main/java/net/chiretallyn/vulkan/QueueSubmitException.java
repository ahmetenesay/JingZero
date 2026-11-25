package net.chiretallyn.vulkan;

/**
 * net.chiretallyn.vulkan native exception: QueueSubmitException.
 */
public class QueueSubmitException extends VulkanException {

    private final int nativeErrorCode;

    public QueueSubmitException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public QueueSubmitException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public QueueSubmitException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public QueueSubmitException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}