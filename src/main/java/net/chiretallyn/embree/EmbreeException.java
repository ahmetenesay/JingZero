package net.chiretallyn.embree;

/**
 * Root native binding exception for net.chiretallyn.embree.
 */
public class EmbreeException extends RuntimeException {

    private final int nativeErrorCode;

    public EmbreeException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public EmbreeException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public EmbreeException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public EmbreeException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}