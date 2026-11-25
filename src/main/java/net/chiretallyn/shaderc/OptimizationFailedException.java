package net.chiretallyn.shaderc;

/**
 * net.chiretallyn.shaderc native exception: OptimizationFailedException.
 */
public class OptimizationFailedException extends ShaderCompileException {

    private final int nativeErrorCode;

    public OptimizationFailedException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public OptimizationFailedException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public OptimizationFailedException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public OptimizationFailedException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}