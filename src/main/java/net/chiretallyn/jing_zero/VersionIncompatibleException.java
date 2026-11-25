package net.chiretallyn.jing_zero;

/**
 * JingZero FFM / Engine exception: VersionIncompatibleException.
 */
public class VersionIncompatibleException extends JingZeroException {

    private final int nativeErrorCode;

    public VersionIncompatibleException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public VersionIncompatibleException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public VersionIncompatibleException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public VersionIncompatibleException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}