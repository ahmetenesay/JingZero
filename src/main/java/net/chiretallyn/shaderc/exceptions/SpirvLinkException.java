package net.chiretallyn.shaderc.exceptions;

/** Specialized {@code shaderc} exception {@code SpirvLinkException}. */
public class SpirvLinkException extends ShaderCompileException {
    public SpirvLinkException(String message) { super(0, "SpirvLinkException", message, null); }
    public SpirvLinkException(String message, Throwable cause) { super(0, "SpirvLinkException", message, cause); }
    public SpirvLinkException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SpirvLinkException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}