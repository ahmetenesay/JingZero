package net.chiretallyn.tbb;

/**
 * Root native binding exception for net.chiretallyn.tbb.
 */
public class TbbException extends RuntimeException {

    private final int nativeErrorCode;

    public TbbException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public TbbException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public TbbException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public TbbException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}