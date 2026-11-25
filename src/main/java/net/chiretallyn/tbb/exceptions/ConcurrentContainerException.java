package net.chiretallyn.tbb.exceptions;

/** Specialized {@code tbb} exception {@code ConcurrentContainerException}. */
public class ConcurrentContainerException extends TbbException {
    public ConcurrentContainerException(String message) { super(0, "ConcurrentContainerException", message, null); }
    public ConcurrentContainerException(String message, Throwable cause) { super(0, "ConcurrentContainerException", message, cause); }
    public ConcurrentContainerException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public ConcurrentContainerException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}