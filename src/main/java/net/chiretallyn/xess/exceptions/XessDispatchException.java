package net.chiretallyn.xess.exceptions;

/** Specialized {@code xess} exception {@code XessDispatchException}. */
public class XessDispatchException extends XessException {
    public XessDispatchException(String message) { super(0, "XessDispatchException", message, null); }
    public XessDispatchException(String message, Throwable cause) { super(0, "XessDispatchException", message, cause); }
    public XessDispatchException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public XessDispatchException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}