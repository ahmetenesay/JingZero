package net.chiretallyn.tbb;

/**
 * net.chiretallyn.tbb native exception: ConcurrentContainerException.
 */
public class ConcurrentContainerException extends TbbException {

    private final int nativeErrorCode;

    public ConcurrentContainerException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ConcurrentContainerException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ConcurrentContainerException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ConcurrentContainerException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}