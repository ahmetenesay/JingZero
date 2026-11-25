package net.chiretallyn.dlss;

/**
 * net.chiretallyn.dlss native exception: MotionVectorInvalidException.
 */
public class MotionVectorInvalidException extends DlssException {

    private final int nativeErrorCode;

    public MotionVectorInvalidException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public MotionVectorInvalidException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public MotionVectorInvalidException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public MotionVectorInvalidException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}