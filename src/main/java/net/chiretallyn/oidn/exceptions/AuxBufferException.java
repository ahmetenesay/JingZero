package net.chiretallyn.oidn.exceptions;

/** Specialized {@code oidn} exception {@code AuxBufferException}. */
public class AuxBufferException extends OidnException {
    public AuxBufferException(String message) { super(0, "AuxBufferException", message, null); }
    public AuxBufferException(String message, Throwable cause) { super(0, "AuxBufferException", message, cause); }
    public AuxBufferException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public AuxBufferException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}