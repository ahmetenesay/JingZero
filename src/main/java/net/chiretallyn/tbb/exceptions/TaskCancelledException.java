package net.chiretallyn.tbb.exceptions;

/** Specialized {@code tbb} exception {@code TaskCancelledException}. */
public class TaskCancelledException extends TbbException {
    public TaskCancelledException(String message) { super(0, "TaskCancelledException", message, null); }
    public TaskCancelledException(String message, Throwable cause) { super(0, "TaskCancelledException", message, cause); }
    public TaskCancelledException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public TaskCancelledException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}