package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: SubsystemInitException.
 */
public class SubsystemInitException extends RuntimeException {

    private final int nativeErrorCode;

    public SubsystemInitException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SubsystemInitException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SubsystemInitException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SubsystemInitException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}