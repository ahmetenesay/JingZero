package net.chiretallyn.xess;

/**
 * net.chiretallyn.xess native exception: XessVelocityException.
 */
public class XessVelocityException extends XessException {

    private final int nativeErrorCode;

    public XessVelocityException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public XessVelocityException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public XessVelocityException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public XessVelocityException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}