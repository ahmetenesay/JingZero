package net.chiretallyn.skia;

/**
 * net.chiretallyn.skia native exception: FontTypefaceException.
 */
public class FontTypefaceException extends SkiaException {

    private final int nativeErrorCode;

    public FontTypefaceException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public FontTypefaceException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public FontTypefaceException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public FontTypefaceException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}