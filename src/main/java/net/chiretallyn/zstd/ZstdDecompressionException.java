package net.chiretallyn.zstd;

/**
 * net.chiretallyn.zstd native exception: ZstdDecompressionException.
 */
public class ZstdDecompressionException extends ZstdException {

    private final int nativeErrorCode;

    public ZstdDecompressionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ZstdDecompressionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ZstdDecompressionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ZstdDecompressionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}