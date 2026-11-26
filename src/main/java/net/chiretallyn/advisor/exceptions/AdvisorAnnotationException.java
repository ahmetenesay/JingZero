package net.chiretallyn.advisor.exceptions;

/**
 * Specialized {@code advisor} exception {@code AdvisorAnnotationException}.
 */
public class AdvisorAnnotationException extends AdvisorException {
    public AdvisorAnnotationException(String message) {
        super(0, "AdvisorAnnotationException", message, null);
    }

    public AdvisorAnnotationException(String message, Throwable cause) {
        super(0, "AdvisorAnnotationException", message, cause);
    }

    public AdvisorAnnotationException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public AdvisorAnnotationException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
