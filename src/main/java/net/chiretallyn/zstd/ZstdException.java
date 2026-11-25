package net.chiretallyn.zstd;

/**
 * Root native binding exception for net.chiretallyn.zstd.
 */
public class ZstdException extends RuntimeException {

    private final int nativeErrorCode;

    public ZstdException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ZstdException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ZstdException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ZstdException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}