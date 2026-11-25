package net.chiretallyn.jing_zero;

/**
 * JingZero FFM / Engine exception: AlignmentMismatchException.
 */
public class AlignmentMismatchException extends JingZeroException {

    private final int nativeErrorCode;

    public AlignmentMismatchException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public AlignmentMismatchException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public AlignmentMismatchException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public AlignmentMismatchException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}