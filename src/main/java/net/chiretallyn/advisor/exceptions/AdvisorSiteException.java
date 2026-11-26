package net.chiretallyn.advisor.exceptions;

/**
 * Specialized {@code advisor} exception {@code AdvisorSiteException}.
 */
public class AdvisorSiteException extends AdvisorException {
    public AdvisorSiteException(String message) {
        super(0, "AdvisorSiteException", message, null);
    }

    public AdvisorSiteException(String message, Throwable cause) {
        super(0, "AdvisorSiteException", message, cause);
    }

    public AdvisorSiteException(int nativeCode, String message) {
        super(nativeCode, describeError(nativeCode), message, null);
    }

    public AdvisorSiteException(int nativeCode, String message, Throwable cause) {
        super(nativeCode, describeError(nativeCode), message, cause);
    }
}
