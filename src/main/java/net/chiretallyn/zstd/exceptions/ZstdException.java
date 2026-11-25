package net.chiretallyn.zstd.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.zstd.Zstd;
import net.chiretallyn.zstd.ZstdLoader;
import java.lang.foreign.MemorySegment;

/** Base Zstandard exception directly bound to {@link Zstd} {@code ZSTD_isError} &amp; {@code ZSTD_getErrorName}. */
public class ZstdException extends JingZeroException {
    public ZstdException(String message) { super("zstd", 0, "ZSTD_ERROR", message, null); }
    public ZstdException(String message, Throwable cause) { super("zstd", 0, "ZSTD_ERROR", message, cause); }
    public ZstdException(int code, String message) { super("zstd", code, describeError(code), message, null); }
    public ZstdException(int code, String errName, String message, Throwable cause) { super("zstd", code, errName, message, cause); }

    public static long checkNativeResult(long zstdSizeT, String operation) {
        if (ZstdLoader.isLoaded() && Zstd.ZSTD_isError(zstdSizeT) != 0) {
            MemorySegment errPtr = Zstd.ZSTD_getErrorName(zstdSizeT);
            String errName = (errPtr != null && !errPtr.equals(MemorySegment.NULL)) ? errPtr.reinterpret(256L).getString(0L) : "ZSTD_ERROR";
            throw new ZstdException((int) zstdSizeT, errName, operation + " failed: " + errName, null);
        }
        return zstdSizeT;
    }

    public static int validateLevel(int level) {
        if (level < 1 || level > 22) throw new ZstdLevelOutOfRangeException(level, "Zstd compression level must be in [1..22], got " + level);
        return level;
    }

    public static String describeError(int code) { return code == 0 ? "ZSTD_OK" : "ZSTD_ERROR(" + code + ")"; }
}