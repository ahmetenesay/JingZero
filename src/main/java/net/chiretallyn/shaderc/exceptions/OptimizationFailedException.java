package net.chiretallyn.shaderc.exceptions;

/** Specialized {@code shaderc} exception {@code OptimizationFailedException}. */
public class OptimizationFailedException extends ShaderCompileException {
    public OptimizationFailedException(String message) { super(0, "OptimizationFailedException", message, null); }
    public OptimizationFailedException(String message, Throwable cause) { super(0, "OptimizationFailedException", message, cause); }
    public OptimizationFailedException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public OptimizationFailedException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}