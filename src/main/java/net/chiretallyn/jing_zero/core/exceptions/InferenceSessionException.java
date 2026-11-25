package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code InferenceSessionException}. */
public class InferenceSessionException extends JingZeroException {
    public InferenceSessionException(String message) { super("jing_zero_core", 0, "InferenceSessionException", message, null); }
    public InferenceSessionException(String message, Throwable cause) { super("jing_zero_core", 0, "InferenceSessionException", message, cause); }
    public InferenceSessionException(int code, String message) { super("jing_zero_core", code, "InferenceSessionException", message, null); }
    public InferenceSessionException(int code, String message, Throwable cause) { super("jing_zero_core", code, "InferenceSessionException", message, cause); }
}