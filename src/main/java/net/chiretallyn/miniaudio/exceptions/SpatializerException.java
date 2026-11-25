package net.chiretallyn.miniaudio.exceptions;

/** Specialized {@code miniaudio} exception {@code SpatializerException}. */
public class SpatializerException extends MiniaudioException {
    public SpatializerException(String message) { super(0, "SpatializerException", message, null); }
    public SpatializerException(String message, Throwable cause) { super(0, "SpatializerException", message, cause); }
    public SpatializerException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SpatializerException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}