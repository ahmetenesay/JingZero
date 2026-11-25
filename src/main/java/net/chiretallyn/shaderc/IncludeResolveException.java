package net.chiretallyn.shaderc;

/**
 * net.chiretallyn.shaderc native exception: IncludeResolveException.
 */
public class IncludeResolveException extends ShaderCompileException {

    private final int nativeErrorCode;

    public IncludeResolveException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public IncludeResolveException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public IncludeResolveException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public IncludeResolveException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}