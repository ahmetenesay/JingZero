package net.chiretallyn.miniaudio;

/**
 * net.chiretallyn.miniaudio native exception: SpatializerException.
 */
public class SpatializerException extends MiniaudioException {

    private final int nativeErrorCode;

    public SpatializerException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SpatializerException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SpatializerException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SpatializerException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}