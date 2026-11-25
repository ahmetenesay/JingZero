package net.chiretallyn.vkl;

/**
 * net.chiretallyn.vkl native exception: SamplerException.
 */
public class SamplerException extends OpenVklException {

    private final int nativeErrorCode;

    public SamplerException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SamplerException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SamplerException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SamplerException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}