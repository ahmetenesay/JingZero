package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: InferenceSessionException.
 */
public class InferenceSessionException extends RuntimeException {

    private final int nativeErrorCode;

    public InferenceSessionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public InferenceSessionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public InferenceSessionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public InferenceSessionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}