package net.chiretallyn.skia;

/**
 * net.chiretallyn.skia native exception: PathConstructionException.
 */
public class PathConstructionException extends SkiaException {

    private final int nativeErrorCode;

    public PathConstructionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public PathConstructionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public PathConstructionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public PathConstructionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}