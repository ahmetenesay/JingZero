package net.chiretallyn.dlss.exceptions;

/** Specialized {@code dlss} exception {@code StreamlineContextException}. */
public class StreamlineContextException extends DlssException {
    public StreamlineContextException(String message) { super(0, "StreamlineContextException", message, null); }
    public StreamlineContextException(String message, Throwable cause) { super(0, "StreamlineContextException", message, cause); }
    public StreamlineContextException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public StreamlineContextException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}