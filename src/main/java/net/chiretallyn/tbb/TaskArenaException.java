package net.chiretallyn.tbb;

/**
 * net.chiretallyn.tbb native exception: TaskArenaException.
 */
public class TaskArenaException extends TbbException {

    private final int nativeErrorCode;

    public TaskArenaException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public TaskArenaException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public TaskArenaException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public TaskArenaException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}