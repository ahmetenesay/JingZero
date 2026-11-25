package net.chiretallyn.jing_zero;

/**
 * Root runtime exception for JingZero engine & Panama FFM native layer.
 */
public class JingZeroException extends RuntimeException {

    private final int nativeErrorCode;

    public JingZeroException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public JingZeroException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public JingZeroException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public JingZeroException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}