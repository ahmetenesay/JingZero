package net.chiretallyn.mkl;

/**
 * net.chiretallyn.mkl native exception: SingularMatrixException.
 */
public class SingularMatrixException extends MklException {

    private final int nativeErrorCode;

    public SingularMatrixException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SingularMatrixException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SingularMatrixException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SingularMatrixException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}