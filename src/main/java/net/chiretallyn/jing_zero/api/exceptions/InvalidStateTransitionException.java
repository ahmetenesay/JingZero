package net.chiretallyn.jing_zero.api.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Modding API / Core boundary exception {@code InvalidStateTransitionException}. */
public class InvalidStateTransitionException extends JingZeroException {
    public InvalidStateTransitionException(String message) { super("jing_zero_api", 0, "InvalidStateTransitionException", message, null); }
    public InvalidStateTransitionException(String message, Throwable cause) { super("jing_zero_api", 0, "InvalidStateTransitionException", message, cause); }
    public InvalidStateTransitionException(int code, String message) { super("jing_zero_api", code, "InvalidStateTransitionException", message, null); }
}