package net.chiretallyn.mkl.exceptions;

/** Specialized {@code mkl} exception {@code WorkspaceAllocationException}. */
public class WorkspaceAllocationException extends MklException {
    public WorkspaceAllocationException(String message) { super(0, "WorkspaceAllocationException", message, null); }
    public WorkspaceAllocationException(String message, Throwable cause) { super(0, "WorkspaceAllocationException", message, cause); }
    public WorkspaceAllocationException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public WorkspaceAllocationException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}