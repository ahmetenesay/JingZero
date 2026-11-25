package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code CommandQueueException}. */
public class CommandQueueException extends JingZeroException {
    public CommandQueueException(String message) { super("jing_zero_core", 0, "CommandQueueException", message, null); }
    public CommandQueueException(String message, Throwable cause) { super("jing_zero_core", 0, "CommandQueueException", message, cause); }
    public CommandQueueException(int code, String message) { super("jing_zero_core", code, "CommandQueueException", message, null); }
    public CommandQueueException(int code, String message, Throwable cause) { super("jing_zero_core", code, "CommandQueueException", message, cause); }
}