package net.chiretallyn.advisor.exceptions;

/**
 * Specialized {@code advisor} exception {@code AdvisorCollectorException}.
 */
public class AdvisorCollectorException extends AdvisorException {
    public AdvisorCollectorException(String message) {
        super(0, "AdvisorCollectorException", message, null);
    }

    public AdvisorCollectorException(String message, Throwable cause) {
        super(0, "AdvisorCollectorException", message, cause);
    }

    public AdvisorCollectorException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public AdvisorCollectorException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
