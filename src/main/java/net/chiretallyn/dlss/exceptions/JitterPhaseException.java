package net.chiretallyn.dlss.exceptions;

/** Specialized {@code dlss} exception {@code JitterPhaseException}. */
public class JitterPhaseException extends DlssException {
    public JitterPhaseException(String message) { super(0, "JitterPhaseException", message, null); }
    public JitterPhaseException(String message, Throwable cause) { super(0, "JitterPhaseException", message, cause); }
    public JitterPhaseException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public JitterPhaseException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}