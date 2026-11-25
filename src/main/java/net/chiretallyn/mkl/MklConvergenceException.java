package net.chiretallyn.mkl;

/**
 * net.chiretallyn.mkl native exception: MklConvergenceException.
 */
public class MklConvergenceException extends MklException {

    private final int nativeErrorCode;

    public MklConvergenceException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MklConvergenceException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MklConvergenceException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MklConvergenceException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}