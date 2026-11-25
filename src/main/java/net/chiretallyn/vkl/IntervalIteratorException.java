package net.chiretallyn.vkl;

/**
 * net.chiretallyn.vkl native exception: IntervalIteratorException.
 */
public class IntervalIteratorException extends OpenVklException {

    private final int nativeErrorCode;

    public IntervalIteratorException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public IntervalIteratorException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public IntervalIteratorException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public IntervalIteratorException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}