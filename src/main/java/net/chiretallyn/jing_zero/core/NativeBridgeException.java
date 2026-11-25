package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: NativeBridgeException.
 */
public class NativeBridgeException extends RuntimeException {

    private final int nativeErrorCode;

    public NativeBridgeException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public NativeBridgeException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public NativeBridgeException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public NativeBridgeException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}