package net.chiretallyn.vkl.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.vkl.VKLNative;
import net.chiretallyn.vkl.VklLoader;
import java.lang.foreign.MemorySegment;

/** Base Intel OpenVKL volumetric exception directly bound to {@link VKLNative}. */
public class OpenVklException extends JingZeroException {
    public OpenVklException(String message) { super("vkl", 0, "VKL_ERROR", message, null); }
    public OpenVklException(String message, Throwable cause) { super("vkl", 0, "VKL_ERROR", message, cause); }
    public OpenVklException(int code, String message) { super("vkl", code, describeError(code), message, null); }
    public OpenVklException(int code, String errName, String message, Throwable cause) { super("vkl", code, errName, message, cause); }

    public static void checkError(int code, String operation) {
        if (code == VKLNative.VKL_NO_ERROR()) return;
        if (code == VKLNative.VKL_OUT_OF_MEMORY()) throw new VolumeCreationException(code, operation + " out of memory");
        if (code == VKLNative.VKL_INVALID_ARGUMENT()) throw new VklFormatException(code, operation + " invalid volume argument/format");
        throw new OpenVklException(code, operation + " failed");
    }

    public static void checkDevice(MemorySegment vklDevice, String operation) {
        if (!VklLoader.isLoaded() || vklDevice == null || vklDevice.equals(MemorySegment.NULL)) return;
        int code = VKLNative.vklDeviceGetLastErrorCode(vklDevice);
        if (code == VKLNative.VKL_NO_ERROR()) return;
        MemorySegment msgSeg = VKLNative.vklDeviceGetLastErrorMsg(vklDevice);
        String detail = (msgSeg != null && !msgSeg.equals(MemorySegment.NULL)) ? msgSeg.reinterpret(512L).getString(0L) : describeError(code);
        checkError(code, operation + ": " + detail);
    }

    public static String describeError(int code) {
        if (code == VKLNative.VKL_NO_ERROR()) return "VKL_NO_ERROR";
        if (code == VKLNative.VKL_INVALID_ARGUMENT()) return "VKL_INVALID_ARGUMENT";
        if (code == VKLNative.VKL_INVALID_OPERATION()) return "VKL_INVALID_OPERATION";
        if (code == VKLNative.VKL_OUT_OF_MEMORY()) return "VKL_OUT_OF_MEMORY";
        if (code == VKLNative.VKL_UNSUPPORTED_CPU()) return "VKL_UNSUPPORTED_CPU";
        return "VKL_ERROR(" + code + ")";
    }
}