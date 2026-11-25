package net.chiretallyn.vkl.exceptions;

/** Specialized {@code vkl} exception {@code SamplerException}. */
public class SamplerException extends OpenVklException {
    public SamplerException(String message) { super(0, "SamplerException", message, null); }
    public SamplerException(String message, Throwable cause) { super(0, "SamplerException", message, cause); }
    public SamplerException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SamplerException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}