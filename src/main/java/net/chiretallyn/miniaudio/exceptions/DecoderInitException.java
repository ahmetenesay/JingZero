package net.chiretallyn.miniaudio.exceptions;

/** Specialized {@code miniaudio} exception {@code DecoderInitException}. */
public class DecoderInitException extends MiniaudioException {
    public DecoderInitException(String message) { super(0, "DecoderInitException", message, null); }
    public DecoderInitException(String message, Throwable cause) { super(0, "DecoderInitException", message, cause); }
    public DecoderInitException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DecoderInitException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}