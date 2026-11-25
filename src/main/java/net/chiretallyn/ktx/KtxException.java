package net.chiretallyn.ktx;

/**
 * Root native binding exception for net.chiretallyn.ktx.
 */
public class KtxException extends RuntimeException {

    private final int nativeErrorCode;

    public KtxException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public KtxException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public KtxException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public KtxException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}