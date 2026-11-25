package net.chiretallyn.mkl;

/**
 * net.chiretallyn.mkl native exception: MatrixDimensionException.
 */
public class MatrixDimensionException extends MklException {

    private final int nativeErrorCode;

    public MatrixDimensionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MatrixDimensionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MatrixDimensionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MatrixDimensionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}