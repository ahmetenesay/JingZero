package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code DeadlockDetectedException}. */
public class DeadlockDetectedException extends JingZeroException {
    public DeadlockDetectedException(String message) { super("jing_zero_core", 0, "DeadlockDetectedException", message, null); }
    public DeadlockDetectedException(String message, Throwable cause) { super("jing_zero_core", 0, "DeadlockDetectedException", message, cause); }
    public DeadlockDetectedException(int code, String message) { super("jing_zero_core", code, "DeadlockDetectedException", message, null); }
    public DeadlockDetectedException(int code, String message, Throwable cause) { super("jing_zero_core", code, "DeadlockDetectedException", message, cause); }
}