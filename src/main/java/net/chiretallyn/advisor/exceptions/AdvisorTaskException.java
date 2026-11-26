package net.chiretallyn.advisor.exceptions;

/**
 * Specialized {@code advisor} exception {@code AdvisorTaskException}.
 */
public class AdvisorTaskException extends AdvisorException {
    public AdvisorTaskException(String message) {
        super(0, "AdvisorTaskException", message, null);
    }

    public AdvisorTaskException(String message, Throwable cause) {
        super(0, "AdvisorTaskException", message, cause);
    }

    public AdvisorTaskException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public AdvisorTaskException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
