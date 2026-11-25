package net.chiretallyn.miniaudio.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.miniaudio.Miniaudio;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import java.lang.foreign.MemorySegment;

/** Base Miniaudio PCM / Node Graph exception directly bound to {@link Miniaudio} {@code ma_result} codes. */
public class MiniaudioException extends JingZeroException {
    public MiniaudioException(String message) { super("miniaudio", 0, "MA_ERROR", message, null); }
    public MiniaudioException(String message, Throwable cause) { super("miniaudio", 0, "MA_ERROR", message, cause); }
    public MiniaudioException(int maResult, String message) { super("miniaudio", maResult, describeError(maResult), message, null); }
    public MiniaudioException(int maResult, String errName, String message, Throwable cause) { super("miniaudio", maResult, errName, message, cause); }

    public static void check(int maResult, String operation) {
        if (maResult == Miniaudio.MA_SUCCESS()) return;
        if (maResult == Miniaudio.MA_INVALID_DEVICE_CONFIG()) throw new AudioDeviceException(maResult, operation + " invalid audio device config");
        if (maResult == Miniaudio.MA_INVALID_FILE() || maResult == Miniaudio.MA_INVALID_DATA())
            throw new DecoderInitException(maResult, operation + " invalid audio stream/file");
        throw new MiniaudioException(maResult, operation + " failed");
    }

    public static String describeError(int maResult) {
        if (maResult == Miniaudio.MA_SUCCESS()) return "MA_SUCCESS";
        if (MiniaudioLoader.isLoaded()) {
            try {
                MemorySegment msg = Miniaudio.ma_result_description(maResult);
                if (msg != null && !msg.equals(MemorySegment.NULL)) return msg.reinterpret(256L).getString(0L);
            } catch (Throwable ignored) {}
        }
        if (maResult == Miniaudio.MA_INVALID_ARGS()) return "MA_INVALID_ARGS";
        if (maResult == Miniaudio.MA_INVALID_OPERATION()) return "MA_INVALID_OPERATION";
        if (maResult == Miniaudio.MA_INVALID_FILE()) return "MA_INVALID_FILE";
        if (maResult == Miniaudio.MA_INVALID_DATA()) return "MA_INVALID_DATA";
        if (maResult == Miniaudio.MA_INVALID_DEVICE_CONFIG()) return "MA_INVALID_DEVICE_CONFIG";
        return "MA_RESULT(" + maResult + ")";
    }
}