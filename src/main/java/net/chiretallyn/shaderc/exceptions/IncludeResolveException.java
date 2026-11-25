package net.chiretallyn.shaderc.exceptions;

/** Specialized {@code shaderc} exception {@code IncludeResolveException}. */
public class IncludeResolveException extends ShaderCompileException {
    public IncludeResolveException(String message) { super(0, "IncludeResolveException", message, null); }
    public IncludeResolveException(String message, Throwable cause) { super(0, "IncludeResolveException", message, cause); }
    public IncludeResolveException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public IncludeResolveException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}