package net.chiretallyn.xess.exceptions;

/** Specialized {@code xess} exception {@code XessBackendException}. */
public class XessBackendException extends XessException {
    public XessBackendException(String message) { super(0, "XessBackendException", message, null); }
    public XessBackendException(String message, Throwable cause) { super(0, "XessBackendException", message, cause); }
    public XessBackendException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public XessBackendException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}