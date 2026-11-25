package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: RenderGraphException.
 */
public class RenderGraphException extends RuntimeException {

    private final int nativeErrorCode;

    public RenderGraphException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public RenderGraphException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public RenderGraphException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public RenderGraphException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}