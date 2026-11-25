package net.chiretallyn.mkl.exceptions;

/** Specialized {@code mkl} exception {@code SingularMatrixException}. */
public class SingularMatrixException extends MklException {
    public SingularMatrixException(String message) { super(0, "SingularMatrixException", message, null); }
    public SingularMatrixException(String message, Throwable cause) { super(0, "SingularMatrixException", message, cause); }
    public SingularMatrixException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SingularMatrixException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}