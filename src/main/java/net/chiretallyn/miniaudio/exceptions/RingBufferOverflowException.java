package net.chiretallyn.miniaudio.exceptions;

/** Specialized {@code miniaudio} exception {@code RingBufferOverflowException}. */
public class RingBufferOverflowException extends MiniaudioException {
    public RingBufferOverflowException(String message) { super(0, "RingBufferOverflowException", message, null); }
    public RingBufferOverflowException(String message, Throwable cause) { super(0, "RingBufferOverflowException", message, cause); }
    public RingBufferOverflowException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public RingBufferOverflowException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}