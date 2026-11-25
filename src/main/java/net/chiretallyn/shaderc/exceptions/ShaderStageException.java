package net.chiretallyn.shaderc.exceptions;

/** Specialized {@code shaderc} exception {@code ShaderStageException}. */
public class ShaderStageException extends ShaderCompileException {
    public ShaderStageException(String message) { super(0, "ShaderStageException", message, null); }
    public ShaderStageException(String message, Throwable cause) { super(0, "ShaderStageException", message, cause); }
    public ShaderStageException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public ShaderStageException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}