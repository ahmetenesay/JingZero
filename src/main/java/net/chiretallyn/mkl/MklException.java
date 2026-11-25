package net.chiretallyn.mkl;

/**
 * Root native binding exception for net.chiretallyn.mkl.
 */
public class MklException extends RuntimeException {

    private final int nativeErrorCode;

    public MklException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MklException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MklException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MklException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}