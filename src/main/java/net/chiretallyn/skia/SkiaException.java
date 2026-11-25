package net.chiretallyn.skia;

/**
 * Root native binding exception for net.chiretallyn.skia.
 */
public class SkiaException extends RuntimeException {

    private final int nativeErrorCode;

    public SkiaException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SkiaException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SkiaException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SkiaException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}