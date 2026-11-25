package net.chiretallyn.ktx;

/**
 * net.chiretallyn.ktx native exception: KtxHeaderException.
 */
public class KtxHeaderException extends KtxException {

    private final int nativeErrorCode;

    public KtxHeaderException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public KtxHeaderException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public KtxHeaderException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public KtxHeaderException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}