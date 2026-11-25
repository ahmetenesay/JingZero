package net.chiretallyn.tbb;

/**
 * net.chiretallyn.tbb native exception: FlowGraphException.
 */
public class FlowGraphException extends TbbException {

    private final int nativeErrorCode;

    public FlowGraphException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public FlowGraphException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public FlowGraphException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public FlowGraphException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}