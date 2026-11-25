package net.chiretallyn.xess.exceptions;

/** Specialized {@code xess} exception {@code XessVelocityException}. */
public class XessVelocityException extends XessException {
    public XessVelocityException(String message) { super(0, "XessVelocityException", message, null); }
    public XessVelocityException(String message, Throwable cause) { super(0, "XessVelocityException", message, cause); }
    public XessVelocityException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public XessVelocityException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}