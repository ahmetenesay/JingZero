package net.chiretallyn.dlss;

/**
 * net.chiretallyn.dlss native exception: DlssEvaluationException.
 */
public class DlssEvaluationException extends DlssException {

    private final int nativeErrorCode;

    public DlssEvaluationException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public DlssEvaluationException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public DlssEvaluationException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public DlssEvaluationException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}