package net.chiretallyn.xess;

/**
 * net.chiretallyn.xess native exception: XessDispatchException.
 */
public class XessDispatchException extends XessException {

    private final int nativeErrorCode;

    public XessDispatchException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public XessDispatchException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public XessDispatchException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public XessDispatchException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}