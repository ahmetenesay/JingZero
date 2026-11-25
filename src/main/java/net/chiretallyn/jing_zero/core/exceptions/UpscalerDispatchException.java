package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code UpscalerDispatchException}. */
public class UpscalerDispatchException extends JingZeroException {
    public UpscalerDispatchException(String message) { super("jing_zero_core", 0, "UpscalerDispatchException", message, null); }
    public UpscalerDispatchException(String message, Throwable cause) { super("jing_zero_core", 0, "UpscalerDispatchException", message, cause); }
    public UpscalerDispatchException(int code, String message) { super("jing_zero_core", code, "UpscalerDispatchException", message, null); }
    public UpscalerDispatchException(int code, String message, Throwable cause) { super("jing_zero_core", code, "UpscalerDispatchException", message, cause); }
}