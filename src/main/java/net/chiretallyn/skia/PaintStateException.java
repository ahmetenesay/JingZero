package net.chiretallyn.skia;

/**
 * net.chiretallyn.skia native exception: PaintStateException.
 */
public class PaintStateException extends SkiaException {

    private final int nativeErrorCode;

    public PaintStateException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public PaintStateException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public PaintStateException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public PaintStateException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}