package net.chiretallyn.jing_zero;

/**
 * JingZero FFM / Engine exception: NativeLibraryLoadException.
 */
public class NativeLibraryLoadException extends JingZeroException {

    private final int nativeErrorCode;

    public NativeLibraryLoadException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public NativeLibraryLoadException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public NativeLibraryLoadException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public NativeLibraryLoadException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}