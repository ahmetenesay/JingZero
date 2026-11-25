package net.chiretallyn.zstd.exceptions;

/** Specialized {@code zstd} exception {@code ZstdFrameCorruptException}. */
public class ZstdFrameCorruptException extends ZstdException {
    public ZstdFrameCorruptException(String message) { super(0, "ZstdFrameCorruptException", message, null); }
    public ZstdFrameCorruptException(String message, Throwable cause) { super(0, "ZstdFrameCorruptException", message, cause); }
    public ZstdFrameCorruptException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public ZstdFrameCorruptException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}