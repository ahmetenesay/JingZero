package net.chiretallyn.jing_zero.core;

/**
 * JingZero core subsystem exception: SoundStreamException.
 */
public class SoundStreamException extends RuntimeException {

    private final int nativeErrorCode;

    public SoundStreamException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SoundStreamException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SoundStreamException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SoundStreamException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}