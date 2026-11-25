package net.chiretallyn.dlss;

/**
 * net.chiretallyn.dlss native exception: DlssFeatureUnsupportedException.
 */
public class DlssFeatureUnsupportedException extends DlssException {

    private final int nativeErrorCode;

    public DlssFeatureUnsupportedException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DlssFeatureUnsupportedException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DlssFeatureUnsupportedException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DlssFeatureUnsupportedException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}