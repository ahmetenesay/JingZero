package net.chiretallyn.vkl.exceptions;

/** Specialized {@code vkl} exception {@code IntervalIteratorException}. */
public class IntervalIteratorException extends OpenVklException {
    public IntervalIteratorException(String message) { super(0, "IntervalIteratorException", message, null); }
    public IntervalIteratorException(String message, Throwable cause) { super(0, "IntervalIteratorException", message, cause); }
    public IntervalIteratorException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public IntervalIteratorException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}