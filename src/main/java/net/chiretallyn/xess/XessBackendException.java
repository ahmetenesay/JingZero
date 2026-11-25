package net.chiretallyn.xess;

/**
 * net.chiretallyn.xess native exception: XessBackendException.
 */
public class XessBackendException extends XessException {

    private final int nativeErrorCode;

    public XessBackendException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public XessBackendException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public XessBackendException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public XessBackendException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}