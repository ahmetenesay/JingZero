package net.chiretallyn.tbb.exceptions;

/** Specialized {@code tbb} exception {@code FlowGraphException}. */
public class FlowGraphException extends TbbException {
    public FlowGraphException(String message) { super(0, "FlowGraphException", message, null); }
    public FlowGraphException(String message, Throwable cause) { super(0, "FlowGraphException", message, cause); }
    public FlowGraphException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public FlowGraphException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}