package net.chiretallyn.zstd.exceptions;
import net.chiretallyn.zstd.*;
import net.chiretallyn.zstd.exceptions.*;
import net.chiretallyn.zstd.types.*;
import net.chiretallyn.zstd.exceptions.*;
import net.chiretallyn.zstd.annotations.*;


/**
 * net.chiretallyn.zstd native exception: ZstdDictionaryException.
 */
public class ZstdDictionaryException extends ZstdException {

    private final int nativeErrorCode;

    public ZstdDictionaryException(String message) {
        super(message);
        this.nativeErrorCode = 0;
    }

    public ZstdDictionaryException(String message, int nativeErrorCode) {
        super(message + " (nativeCode=" + nativeErrorCode + ")");
        this.nativeErrorCode = nativeErrorCode;
    }

    public ZstdDictionaryException(String message, Throwable cause) {
        super(message, cause);
        this.nativeErrorCode = 0;
    }

    public ZstdDictionaryException(String message, int nativeErrorCode, Throwable cause) {
        super(message + " (nativeCode=" + nativeErrorCode + ")", cause);
        this.nativeErrorCode = nativeErrorCode;
    }

    public int getNativeErrorCode() {
        return nativeErrorCode;
    }
}