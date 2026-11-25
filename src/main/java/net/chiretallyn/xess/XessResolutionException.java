package net.chiretallyn.xess;

/**
 * net.chiretallyn.xess native exception: XessResolutionException.
 */
public class XessResolutionException extends XessException {

    private final int nativeErrorCode;

    public XessResolutionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public XessResolutionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public XessResolutionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public XessResolutionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}