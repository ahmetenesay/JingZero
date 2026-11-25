package net.chiretallyn.miniaudio;

/**
 * net.chiretallyn.miniaudio native exception: RingBufferOverflowException.
 */
public class RingBufferOverflowException extends MiniaudioException {

    private final int nativeErrorCode;

    public RingBufferOverflowException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public RingBufferOverflowException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public RingBufferOverflowException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public RingBufferOverflowException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}