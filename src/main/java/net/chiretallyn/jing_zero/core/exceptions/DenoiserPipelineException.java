package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code DenoiserPipelineException}. */
public class DenoiserPipelineException extends JingZeroException {
    public DenoiserPipelineException(String message) { super("jing_zero_core", 0, "DenoiserPipelineException", message, null); }
    public DenoiserPipelineException(String message, Throwable cause) { super("jing_zero_core", 0, "DenoiserPipelineException", message, cause); }
    public DenoiserPipelineException(int code, String message) { super("jing_zero_core", code, "DenoiserPipelineException", message, null); }
    public DenoiserPipelineException(int code, String message, Throwable cause) { super("jing_zero_core", code, "DenoiserPipelineException", message, cause); }
}