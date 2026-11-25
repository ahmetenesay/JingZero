package net.chiretallyn.vkl.exceptions;

/** Specialized {@code vkl} exception {@code VklGridException}. */
public class VklGridException extends OpenVklException {
    public VklGridException(String message) { super(0, "VklGridException", message, null); }
    public VklGridException(String message, Throwable cause) { super(0, "VklGridException", message, cause); }
    public VklGridException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public VklGridException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}