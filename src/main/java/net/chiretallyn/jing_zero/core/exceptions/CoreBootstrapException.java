package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code CoreBootstrapException}. */
public class CoreBootstrapException extends JingZeroException {
    public CoreBootstrapException(String message) { super("jing_zero_core", 0, "CoreBootstrapException", message, null); }
    public CoreBootstrapException(String message, Throwable cause) { super("jing_zero_core", 0, "CoreBootstrapException", message, cause); }
    public CoreBootstrapException(int code, String message) { super("jing_zero_core", code, "CoreBootstrapException", message, null); }
    public CoreBootstrapException(int code, String message, Throwable cause) { super("jing_zero_core", code, "CoreBootstrapException", message, cause); }
}