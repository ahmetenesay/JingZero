package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code UpscalerInitException}. */
public class UpscalerInitException extends JingZeroException {
    public UpscalerInitException(String message) { super("jing_zero_core", 0, "UpscalerInitException", message, null); }
    public UpscalerInitException(String message, Throwable cause) { super("jing_zero_core", 0, "UpscalerInitException", message, cause); }
    public UpscalerInitException(int code, String message) { super("jing_zero_core", code, "UpscalerInitException", message, null); }
    public UpscalerInitException(int code, String message, Throwable cause) { super("jing_zero_core", code, "UpscalerInitException", message, cause); }
}