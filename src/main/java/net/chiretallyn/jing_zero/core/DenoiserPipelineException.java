package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: DenoiserPipelineException.
 */
public class DenoiserPipelineException extends RuntimeException {

    private final int nativeErrorCode;

    public DenoiserPipelineException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DenoiserPipelineException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DenoiserPipelineException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DenoiserPipelineException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}