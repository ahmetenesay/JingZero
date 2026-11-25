package net.chiretallyn.dlss;

/**
 * net.chiretallyn.dlss native exception: StreamlineContextException.
 */
public class StreamlineContextException extends DlssException {

    private final int nativeErrorCode;

    public StreamlineContextException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public StreamlineContextException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public StreamlineContextException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public StreamlineContextException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}