package net.chiretallyn.miniaudio;

/**
 * Root native binding exception for net.chiretallyn.miniaudio.
 */
public class MiniaudioException extends RuntimeException {

    private final int nativeErrorCode;

    public MiniaudioException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MiniaudioException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MiniaudioException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MiniaudioException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}