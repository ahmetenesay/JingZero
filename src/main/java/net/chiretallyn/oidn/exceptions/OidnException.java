package net.chiretallyn.oidn.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.oidn.OIDNNative;
import net.chiretallyn.oidn.OidnLoader;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/** Base Intel Open Image Denoise exception directly bound to {@link OIDNNative}. */
public class OidnException extends JingZeroException {
    public OidnException(String message) { super("oidn", 0, "OIDN_ERROR", message, null); }
    public OidnException(String message, Throwable cause) { super("oidn", 0, "OIDN_ERROR", message, cause); }
    public OidnException(int code, String message) { super("oidn", code, describeError(code), message, null); }
    public OidnException(int code, String errName, String message, Throwable cause) { super("oidn", code, errName, message, cause); }

    public static void checkError(int code, String operation) {
        if (code == OIDNNative.OIDN_ERROR_NONE()) return;
        if (code == OIDNNative.OIDN_ERROR_UNSUPPORTED_HARDWARE()) throw new OidnDeviceException(code, operation + " unsupported denoiser hardware");
        if (code == OIDNNative.OIDN_ERROR_OUT_OF_MEMORY()) throw new AuxBufferException(code, operation + " denoiser out of memory");
        throw new DenoiserExecutionException(code, operation + " failed");
    }

    public static void checkDevice(MemorySegment oidnDevice, String operation) {
        if (!OidnLoader.isLoaded() || oidnDevice == null || oidnDevice.equals(MemorySegment.NULL)) return;
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment outMsgPtr = arena.allocate(ValueLayout.ADDRESS);
            int code = OIDNNative.oidnGetDeviceError(oidnDevice, outMsgPtr);
            if (code == OIDNNative.OIDN_ERROR_NONE()) return;
            MemorySegment msgSeg = outMsgPtr.get(ValueLayout.ADDRESS, 0L);
            String detail = (msgSeg != null && !msgSeg.equals(MemorySegment.NULL)) ? msgSeg.reinterpret(512L).getString(0L) : describeError(code);
            checkError(code, operation + ": " + detail);
        }
    }

    public static String describeError(int code) {
        if (code == OIDNNative.OIDN_ERROR_NONE()) return "OIDN_ERROR_NONE";
        if (code == OIDNNative.OIDN_ERROR_INVALID_ARGUMENT()) return "OIDN_ERROR_INVALID_ARGUMENT";
        if (code == OIDNNative.OIDN_ERROR_INVALID_OPERATION()) return "OIDN_ERROR_INVALID_OPERATION";
        if (code == OIDNNative.OIDN_ERROR_OUT_OF_MEMORY()) return "OIDN_ERROR_OUT_OF_MEMORY";
        if (code == OIDNNative.OIDN_ERROR_UNSUPPORTED_HARDWARE()) return "OIDN_ERROR_UNSUPPORTED_HARDWARE";
        if (code == OIDNNative.OIDN_ERROR_CANCELLED()) return "OIDN_ERROR_CANCELLED";
        return "OIDN_ERROR(" + code + ")";
    }
}