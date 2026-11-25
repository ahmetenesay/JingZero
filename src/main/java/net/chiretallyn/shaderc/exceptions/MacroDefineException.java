package net.chiretallyn.shaderc.exceptions;

/** Specialized {@code shaderc} exception {@code MacroDefineException}. */
public class MacroDefineException extends ShaderCompileException {
    public MacroDefineException(String message) { super(0, "MacroDefineException", message, null); }
    public MacroDefineException(String message, Throwable cause) { super(0, "MacroDefineException", message, cause); }
    public MacroDefineException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public MacroDefineException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}