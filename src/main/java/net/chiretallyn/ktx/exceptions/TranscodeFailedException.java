package net.chiretallyn.ktx.exceptions;

/** Specialized {@code ktx} exception {@code TranscodeFailedException}. */
public class TranscodeFailedException extends KtxException {
    public TranscodeFailedException(String message) { super(0, "TranscodeFailedException", message, null); }
    public TranscodeFailedException(String message, Throwable cause) { super(0, "TranscodeFailedException", message, cause); }
    public TranscodeFailedException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public TranscodeFailedException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}