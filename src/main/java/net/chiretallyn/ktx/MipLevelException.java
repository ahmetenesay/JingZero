package net.chiretallyn.ktx;

/**
 * net.chiretallyn.ktx native exception: MipLevelException.
 */
public class MipLevelException extends KtxException {

    private final int nativeErrorCode;

    public MipLevelException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MipLevelException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MipLevelException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MipLevelException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}