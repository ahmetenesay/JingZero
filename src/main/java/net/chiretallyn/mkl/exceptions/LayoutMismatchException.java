package net.chiretallyn.mkl.exceptions;

/** Specialized {@code mkl} exception {@code LayoutMismatchException}. */
public class LayoutMismatchException extends MklException {
    public LayoutMismatchException(String message) { super(0, "LayoutMismatchException", message, null); }
    public LayoutMismatchException(String message, Throwable cause) { super(0, "LayoutMismatchException", message, cause); }
    public LayoutMismatchException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public LayoutMismatchException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}