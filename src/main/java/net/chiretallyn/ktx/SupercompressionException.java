package net.chiretallyn.ktx;

/**
 * net.chiretallyn.ktx native exception: SupercompressionException.
 */
public class SupercompressionException extends KtxException {

    private final int nativeErrorCode;

    public SupercompressionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public SupercompressionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public SupercompressionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public SupercompressionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}