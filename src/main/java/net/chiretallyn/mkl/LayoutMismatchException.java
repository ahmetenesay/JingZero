package net.chiretallyn.mkl;

/**
 * net.chiretallyn.mkl native exception: LayoutMismatchException.
 */
public class LayoutMismatchException extends MklException {

    private final int nativeErrorCode;

    public LayoutMismatchException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public LayoutMismatchException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public LayoutMismatchException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public LayoutMismatchException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}