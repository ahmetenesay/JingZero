package net.chiretallyn.zstd.exceptions;

/** Specialized {@code zstd} exception {@code ZstdDecompressionException}. */
public class ZstdDecompressionException extends ZstdException {
    public ZstdDecompressionException(String message) { super(0, "ZstdDecompressionException", message, null); }
    public ZstdDecompressionException(String message, Throwable cause) { super(0, "ZstdDecompressionException", message, cause); }
    public ZstdDecompressionException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public ZstdDecompressionException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}