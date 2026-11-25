package net.chiretallyn.xess;

/**
 * Root native binding exception for net.chiretallyn.xess.
 */
public class XessException extends RuntimeException {

    private final int nativeErrorCode;

    public XessException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public XessException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public XessException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public XessException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}