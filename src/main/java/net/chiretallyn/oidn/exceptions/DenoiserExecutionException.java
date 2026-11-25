package net.chiretallyn.oidn.exceptions;

/** Specialized {@code oidn} exception {@code DenoiserExecutionException}. */
public class DenoiserExecutionException extends OidnException {
    public DenoiserExecutionException(String message) { super(0, "DenoiserExecutionException", message, null); }
    public DenoiserExecutionException(String message, Throwable cause) { super(0, "DenoiserExecutionException", message, cause); }
    public DenoiserExecutionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DenoiserExecutionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}