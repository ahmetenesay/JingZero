package net.chiretallyn.tbb.exceptions;

/** Specialized {@code tbb} exception {@code TaskArenaException}. */
public class TaskArenaException extends TbbException {
    public TaskArenaException(String message) { super(0, "TaskArenaException", message, null); }
    public TaskArenaException(String message, Throwable cause) { super(0, "TaskArenaException", message, cause); }
    public TaskArenaException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public TaskArenaException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}