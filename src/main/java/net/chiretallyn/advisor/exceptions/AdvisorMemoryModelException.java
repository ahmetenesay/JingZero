package net.chiretallyn.advisor.exceptions;

/**
 * Specialized {@code advisor} exception {@code AdvisorMemoryModelException}.
 */
public class AdvisorMemoryModelException extends AdvisorException {
    public AdvisorMemoryModelException(String message) {
        super(0, "AdvisorMemoryModelException", message, null);
    }

    public AdvisorMemoryModelException(String message, Throwable cause) {
        super(0, "AdvisorMemoryModelException", message, cause);
    }

    public AdvisorMemoryModelException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public AdvisorMemoryModelException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
