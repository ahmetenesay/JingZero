package net.chiretallyn.xess;

/**
 * net.chiretallyn.xess native exception: XessContextException.
 */
public class XessContextException extends XessException {

    private final int nativeErrorCode;

    public XessContextException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public XessContextException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public XessContextException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public XessContextException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}