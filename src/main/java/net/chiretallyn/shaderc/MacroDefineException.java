package net.chiretallyn.shaderc;

/**
 * net.chiretallyn.shaderc native exception: MacroDefineException.
 */
public class MacroDefineException extends ShaderCompileException {

    private final int nativeErrorCode;

    public MacroDefineException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MacroDefineException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MacroDefineException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MacroDefineException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}