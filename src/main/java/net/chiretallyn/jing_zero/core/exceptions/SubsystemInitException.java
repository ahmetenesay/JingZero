package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code SubsystemInitException}. */
public class SubsystemInitException extends JingZeroException {
    public SubsystemInitException(String message) { super("jing_zero_core", 0, "SubsystemInitException", message, null); }
    public SubsystemInitException(String message, Throwable cause) { super("jing_zero_core", 0, "SubsystemInitException", message, cause); }
    public SubsystemInitException(int code, String message) { super("jing_zero_core", code, "SubsystemInitException", message, null); }
    public SubsystemInitException(int code, String message, Throwable cause) { super("jing_zero_core", code, "SubsystemInitException", message, cause); }
}