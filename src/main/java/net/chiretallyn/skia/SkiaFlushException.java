package net.chiretallyn.skia;

/**
 * net.chiretallyn.skia native exception: SkiaFlushException.
 */
public class SkiaFlushException extends SkiaException {

    private final int nativeErrorCode;

    public SkiaFlushException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SkiaFlushException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SkiaFlushException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SkiaFlushException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}