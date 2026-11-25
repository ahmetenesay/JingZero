package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: AudioEngineException.
 */
public class AudioEngineException extends RuntimeException {

    private final int nativeErrorCode;

    public AudioEngineException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public AudioEngineException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public AudioEngineException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public AudioEngineException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}