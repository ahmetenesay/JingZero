package net.chiretallyn.shaderc;

/**
 * Root native binding exception for net.chiretallyn.shaderc.
 */
public class ShaderCompileException extends RuntimeException {

    private final int nativeErrorCode;

    public ShaderCompileException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ShaderCompileException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ShaderCompileException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ShaderCompileException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}