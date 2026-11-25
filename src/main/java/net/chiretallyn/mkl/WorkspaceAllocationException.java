package net.chiretallyn.mkl;

/**
 * net.chiretallyn.mkl native exception: WorkspaceAllocationException.
 */
public class WorkspaceAllocationException extends MklException {

    private final int nativeErrorCode;

    public WorkspaceAllocationException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public WorkspaceAllocationException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public WorkspaceAllocationException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public WorkspaceAllocationException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}