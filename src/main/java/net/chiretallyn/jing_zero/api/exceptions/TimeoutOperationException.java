package net.chiretallyn.jing_zero.api.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Modding API / Core boundary exception {@code TimeoutOperationException}. */
public class TimeoutOperationException extends JingZeroException {
    public TimeoutOperationException(String message) { super("jing_zero_api", 0, "TimeoutOperationException", message, null); }
    public TimeoutOperationException(String message, Throwable cause) { super("jing_zero_api", 0, "TimeoutOperationException", message, cause); }
    public TimeoutOperationException(int code, String message) { super("jing_zero_api", code, "TimeoutOperationException", message, null); }
}