package net.chiretallyn.skia.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaLoader;
import java.lang.foreign.MemorySegment;

/** Base 2D GPU Skia Canvas/Surface exception directly bound to {@link Skia} &amp; {@link SkiaLoader}. */
public class SkiaException extends JingZeroException {
    public SkiaException(String message) { super("skia", 0, "SKIA_ERROR", message, null); }
    public SkiaException(String message, Throwable cause) { super("skia", 0, "SKIA_ERROR", message, cause); }
    public SkiaException(int code, String message) { super("skia", code, describeError(code), message, null); }
    public SkiaException(int code, String errName, String message, Throwable cause) { super("skia", code, errName, message, cause); }

    public static MemorySegment requireSurface(MemorySegment handle, String context) {
        if (handle == null || handle.equals(MemorySegment.NULL)) throw new SurfaceCreationException("Failed creating SkSurface in " + context);
        return handle;
    }

    public static void checkCodecResult(int codecResult, String operation) {
        if (codecResult == 0) return;
        throw new SkiaException(codecResult, operation + " failed: " + describeError(codecResult));
    }

    public static String describeError(int code) {
        if (code == 0) return "SKIA_OK";
        if (SkiaLoader.isLoaded()) {
            try {
                MemorySegment msg = Skia.SkCodec_ResultToString(code);
                if (msg != null && !msg.equals(MemorySegment.NULL)) return msg.reinterpret(256L).getString(0L);
            } catch (Throwable ignored) {}
        }
        return "SKIA_ERROR(" + code + ")";
    }
}