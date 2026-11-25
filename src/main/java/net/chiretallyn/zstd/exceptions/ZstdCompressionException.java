package net.chiretallyn.zstd.exceptions;

/** Specialized {@code zstd} exception {@code ZstdCompressionException}. */
public class ZstdCompressionException extends ZstdException {
    public ZstdCompressionException(String message) { super(0, "ZstdCompressionException", message, null); }
    public ZstdCompressionException(String message, Throwable cause) { super(0, "ZstdCompressionException", message, cause); }
    public ZstdCompressionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public ZstdCompressionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}