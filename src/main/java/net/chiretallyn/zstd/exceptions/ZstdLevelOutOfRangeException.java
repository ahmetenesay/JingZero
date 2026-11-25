package net.chiretallyn.zstd.exceptions;

/** Specialized {@code zstd} exception {@code ZstdLevelOutOfRangeException}. */
public class ZstdLevelOutOfRangeException extends ZstdException {
    public ZstdLevelOutOfRangeException(String message) { super(0, "ZstdLevelOutOfRangeException", message, null); }
    public ZstdLevelOutOfRangeException(String message, Throwable cause) { super(0, "ZstdLevelOutOfRangeException", message, cause); }
    public ZstdLevelOutOfRangeException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public ZstdLevelOutOfRangeException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}