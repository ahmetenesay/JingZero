package net.chiretallyn.xess.exceptions;

/** Specialized {@code xess} exception {@code XessContextException}. */
public class XessContextException extends XessException {
    public XessContextException(String message) { super(0, "XessContextException", message, null); }
    public XessContextException(String message, Throwable cause) { super(0, "XessContextException", message, cause); }
    public XessContextException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public XessContextException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}