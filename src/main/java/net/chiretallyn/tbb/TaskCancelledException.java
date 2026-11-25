package net.chiretallyn.tbb;

/**
 * net.chiretallyn.tbb native exception: TaskCancelledException.
 */
public class TaskCancelledException extends TbbException {

    private final int nativeErrorCode;

    public TaskCancelledException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public TaskCancelledException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public TaskCancelledException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public TaskCancelledException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}