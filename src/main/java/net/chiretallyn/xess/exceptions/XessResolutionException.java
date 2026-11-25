package net.chiretallyn.xess.exceptions;

/** Specialized {@code xess} exception {@code XessResolutionException}. */
public class XessResolutionException extends XessException {
    public XessResolutionException(String message) { super(0, "XessResolutionException", message, null); }
    public XessResolutionException(String message, Throwable cause) { super(0, "XessResolutionException", message, cause); }
    public XessResolutionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public XessResolutionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}