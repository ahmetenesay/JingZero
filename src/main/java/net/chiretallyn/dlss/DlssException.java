package net.chiretallyn.dlss;

/**
 * Root native binding exception for net.chiretallyn.dlss.
 */
public class DlssException extends RuntimeException {

    private final int nativeErrorCode;

    public DlssException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DlssException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DlssException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DlssException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}