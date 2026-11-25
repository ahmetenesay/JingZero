package net.chiretallyn.shaderc;

/**
 * net.chiretallyn.shaderc native exception: SpirvLinkException.
 */
public class SpirvLinkException extends ShaderCompileException {

    private final int nativeErrorCode;

    public SpirvLinkException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SpirvLinkException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SpirvLinkException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SpirvLinkException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}