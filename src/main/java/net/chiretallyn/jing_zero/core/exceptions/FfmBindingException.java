package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code FfmBindingException}. */
public class FfmBindingException extends JingZeroException {
    public FfmBindingException(String message) { super("jing_zero_core", 0, "FfmBindingException", message, null); }
    public FfmBindingException(String message, Throwable cause) { super("jing_zero_core", 0, "FfmBindingException", message, cause); }
    public FfmBindingException(int code, String message) { super("jing_zero_core", code, "FfmBindingException", message, null); }
    public FfmBindingException(int code, String message, Throwable cause) { super("jing_zero_core", code, "FfmBindingException", message, cause); }
}