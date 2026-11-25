package net.chiretallyn.skia;

/**
 * net.chiretallyn.skia native exception: SurfaceCreationException.
 */
public class SurfaceCreationException extends SkiaException {

    private final int nativeErrorCode;

    public SurfaceCreationException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SurfaceCreationException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SurfaceCreationException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SurfaceCreationException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}