package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code WorkerPoolException}. */
public class WorkerPoolException extends JingZeroException {
    public WorkerPoolException(String message) { super("jing_zero_core", 0, "WorkerPoolException", message, null); }
    public WorkerPoolException(String message, Throwable cause) { super("jing_zero_core", 0, "WorkerPoolException", message, cause); }
    public WorkerPoolException(int code, String message) { super("jing_zero_core", code, "WorkerPoolException", message, null); }
    public WorkerPoolException(int code, String message, Throwable cause) { super("jing_zero_core", code, "WorkerPoolException", message, cause); }
}