package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code RenderGraphException}. */
public class RenderGraphException extends JingZeroException {
    public RenderGraphException(String message) { super("jing_zero_core", 0, "RenderGraphException", message, null); }
    public RenderGraphException(String message, Throwable cause) { super("jing_zero_core", 0, "RenderGraphException", message, cause); }
    public RenderGraphException(int code, String message) { super("jing_zero_core", code, "RenderGraphException", message, null); }
    public RenderGraphException(int code, String message, Throwable cause) { super("jing_zero_core", code, "RenderGraphException", message, cause); }
}