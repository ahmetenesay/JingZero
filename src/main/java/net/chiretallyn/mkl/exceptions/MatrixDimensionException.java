package net.chiretallyn.mkl.exceptions;

/** Specialized {@code mkl} exception {@code MatrixDimensionException}. */
public class MatrixDimensionException extends MklException {
    public MatrixDimensionException(String message) { super(0, "MatrixDimensionException", message, null); }
    public MatrixDimensionException(String message, Throwable cause) { super(0, "MatrixDimensionException", message, cause); }
    public MatrixDimensionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public MatrixDimensionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}