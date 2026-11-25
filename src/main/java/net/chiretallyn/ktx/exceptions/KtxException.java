package net.chiretallyn.ktx.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.ktx.KTX;
import net.chiretallyn.ktx.KtxLoader;
import java.lang.foreign.MemorySegment;

/** Base Khronos KTX2 / UASTC / BC7 exception directly bound to {@link KTX} error codes &amp; {@code ktxErrorString}. */
public class KtxException extends JingZeroException {
    public KtxException(String message) { super("ktx", 0, "KTX_ERROR", message, null); }
    public KtxException(String message, Throwable cause) { super("ktx", 0, "KTX_ERROR", message, cause); }
    public KtxException(int ktxError, String message) { super("ktx", ktxError, describeError(ktxError), message, null); }
    public KtxException(int ktxError, String errName, String message, Throwable cause) { super("ktx", ktxError, errName, message, cause); }

    public static void check(int ktxError, String operation) {
        if (ktxError == KTX.KTX_SUCCESS()) return;
        if (ktxError == KTX.KTX_TRANSCODE_FAILED()) throw new TranscodeFailedException(ktxError, operation + " transcode failed");
        if (ktxError == KTX.KTX_UNSUPPORTED_TEXTURE_TYPE() || ktxError == KTX.KTX_UNSUPPORTED_FEATURE())
            throw new TextureFormatUnsupportedException(ktxError, operation + " unsupported texture format/feature");
        if (ktxError == KTX.KTX_FILE_DATA_ERROR() || ktxError == KTX.KTX_FILE_UNEXPECTED_EOF())
            throw new KtxHeaderException(ktxError, operation + " invalid KTX2 payload/header");
        throw new KtxException(ktxError, operation + " failed");
    }

    public static String describeError(int ktxError) {
        if (ktxError == KTX.KTX_SUCCESS()) return "KTX_SUCCESS";
        if (KtxLoader.isLoaded()) {
            try {
                MemorySegment msg = KTX.ktxErrorString(ktxError);
                if (msg != null && !msg.equals(MemorySegment.NULL)) return msg.reinterpret(256L).getString(0L);
            } catch (Throwable ignored) {}
        }
        if (ktxError == KTX.KTX_TRANSCODE_FAILED()) return "KTX_TRANSCODE_FAILED";
        if (ktxError == KTX.KTX_FILE_DATA_ERROR()) return "KTX_FILE_DATA_ERROR";
        if (ktxError == KTX.KTX_FILE_UNEXPECTED_EOF()) return "KTX_FILE_UNEXPECTED_EOF";
        if (ktxError == KTX.KTX_UNSUPPORTED_TEXTURE_TYPE()) return "KTX_UNSUPPORTED_TEXTURE_TYPE";
        if (ktxError == KTX.KTX_OUT_OF_MEMORY()) return "KTX_OUT_OF_MEMORY";
        if (ktxError == KTX.KTX_INVALID_VALUE()) return "KTX_INVALID_VALUE";
        return "KTX_ERROR(" + ktxError + ")";
    }
}