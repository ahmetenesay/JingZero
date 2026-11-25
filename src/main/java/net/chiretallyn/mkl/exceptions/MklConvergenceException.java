package net.chiretallyn.mkl.exceptions;

/** Specialized {@code mkl} exception {@code MklConvergenceException}. */
public class MklConvergenceException extends MklException {
    public MklConvergenceException(String message) { super(0, "MklConvergenceException", message, null); }
    public MklConvergenceException(String message, Throwable cause) { super(0, "MklConvergenceException", message, cause); }
    public MklConvergenceException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public MklConvergenceException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}