package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: InvariantViolationException.
 */
public class InvariantViolationException extends RuntimeException {

    private final int nativeErrorCode;

    public InvariantViolationException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public InvariantViolationException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public InvariantViolationException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public InvariantViolationException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}