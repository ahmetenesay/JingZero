package net.chiretallyn.dlss;

/**
 * net.chiretallyn.dlss native exception: JitterPhaseException.
 */
public class JitterPhaseException extends DlssException {

    private final int nativeErrorCode;

    public JitterPhaseException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public JitterPhaseException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public JitterPhaseException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public JitterPhaseException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}