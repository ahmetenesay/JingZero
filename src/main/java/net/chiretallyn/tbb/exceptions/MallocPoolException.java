package net.chiretallyn.tbb.exceptions;

/** Specialized {@code tbb} exception {@code MallocPoolException}. */
public class MallocPoolException extends TbbException {
    public MallocPoolException(String message) { super(0, "MallocPoolException", message, null); }
    public MallocPoolException(String message, Throwable cause) { super(0, "MallocPoolException", message, cause); }
    public MallocPoolException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public MallocPoolException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}