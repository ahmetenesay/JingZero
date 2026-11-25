package net.chiretallyn.embree.exceptions;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.embree.EmbreeNative;
import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import java.lang.foreign.MemorySegment;

/** Base Intel Embree BVH / Ray Tracing exception bound directly to {@link EmbreeNative}. */
public class EmbreeException extends JingZeroException {
    public EmbreeException(String message) { super("embree", 0, "RTC_ERROR", message, null); }
    public EmbreeException(String message, Throwable cause) { super("embree", 0, "RTC_ERROR", message, cause); }
    public EmbreeException(int rtcError, String message) { super("embree", rtcError, describeError(rtcError), message, null); }
    public EmbreeException(int rtcError, String errName, String message, Throwable cause) { super("embree", rtcError, errName, message, cause); }

    public static void checkError(int rtcError, String operation) {
        if (rtcError == EmbreeNative.RTC_ERROR_NONE()) return;
        if (rtcError == EmbreeNative.RTC_ERROR_OUT_OF_MEMORY()) throw new GeometryAllocationException(rtcError, operation + " out of memory");
        if (rtcError == EmbreeNative.RTC_ERROR_UNSUPPORTED_CPU()) throw new EmbreeDeviceException(rtcError, operation + " unsupported CPU ISA");
        throw new EmbreeException(rtcError, operation + " failed");
    }

    public static void checkDevice(MemorySegment rtcDevice, String operation) {
        if (!EmbreeLoader.isLoaded() || rtcDevice == null || rtcDevice.equals(MemorySegment.NULL)) return;
        checkError(EmbreeNative.rtcGetDeviceError(rtcDevice), operation);
    }

    public static String describeError(int rtcError) {
        if (rtcError == EmbreeNative.RTC_ERROR_NONE()) return "RTC_ERROR_NONE";
        if (rtcError == EmbreeNative.RTC_ERROR_INVALID_ARGUMENT()) return "RTC_ERROR_INVALID_ARGUMENT";
        if (rtcError == EmbreeNative.RTC_ERROR_INVALID_OPERATION()) return "RTC_ERROR_INVALID_OPERATION";
        if (rtcError == EmbreeNative.RTC_ERROR_OUT_OF_MEMORY()) return "RTC_ERROR_OUT_OF_MEMORY";
        if (rtcError == EmbreeNative.RTC_ERROR_UNSUPPORTED_CPU()) return "RTC_ERROR_UNSUPPORTED_CPU";
        if (rtcError == EmbreeNative.RTC_ERROR_CANCELLED()) return "RTC_ERROR_CANCELLED";
        return "RTC_ERROR(" + rtcError + ")";
    }
}