package net.chiretallyn.oidn.exceptions;

/** Specialized {@code oidn} exception {@code DenoiserFilterException}. */
public class DenoiserFilterException extends OidnException {
    public DenoiserFilterException(String message) { super(0, "DenoiserFilterException", message, null); }
    public DenoiserFilterException(String message, Throwable cause) { super(0, "DenoiserFilterException", message, cause); }
    public DenoiserFilterException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DenoiserFilterException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}