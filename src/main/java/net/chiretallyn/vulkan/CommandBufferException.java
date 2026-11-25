package net.chiretallyn.vulkan;

/**
 * net.chiretallyn.vulkan native exception: CommandBufferException.
 */
public class CommandBufferException extends VulkanException {

    private final int nativeErrorCode;

    public CommandBufferException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public CommandBufferException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public CommandBufferException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public CommandBufferException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}