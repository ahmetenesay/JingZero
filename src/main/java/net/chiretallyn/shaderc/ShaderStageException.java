package net.chiretallyn.shaderc;

/**
 * net.chiretallyn.shaderc native exception: ShaderStageException.
 */
public class ShaderStageException extends ShaderCompileException {

    private final int nativeErrorCode;

    public ShaderStageException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ShaderStageException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ShaderStageException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ShaderStageException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}