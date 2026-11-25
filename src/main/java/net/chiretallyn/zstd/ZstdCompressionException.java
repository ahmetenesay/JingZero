package net.chiretallyn.zstd;

/**
 * net.chiretallyn.zstd native exception: ZstdCompressionException.
 */
public class ZstdCompressionException extends ZstdException {

    private final int nativeErrorCode;

    public ZstdCompressionException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ZstdCompressionException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ZstdCompressionException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ZstdCompressionException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}