package net.chiretallyn.dlss.exceptions;

import net.chiretallyn.dlss.DLSS;
import net.chiretallyn.dlss.DlssLoader;
import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Base NVIDIA DLSS / Streamline exception directly bound to {@link DLSS} status codes. */
public class DlssException extends JingZeroException {
    public DlssException(String message) { super("dlss", 0, "SL_ERROR", message, null); }
    public DlssException(String message, Throwable cause) { super("dlss", 0, "SL_ERROR", message, cause); }
    public DlssException(int slResult, String message) { super("dlss", slResult, describeError(slResult), message, null); }
    public DlssException(int slResult, String errName, String message, Throwable cause) { super("dlss", slResult, errName, message, cause); }

    public static void check(int slResult, String operation) {
        if (slResult == DLSS.sl_Result_eOk()) return;
        if (slResult == DLSS.sl_Result_eErrorNoSupportedAdapterFound()
                || slResult == DLSS.sl_Result_eErrorAdapterNotSupported()
                || slResult == DLSS.sl_Result_eErrorDriverOutOfDate()
                || slResult == DLSS.sl_Result_eErrorOSOutOfDate()
                || slResult == DLSS.sl_Result_eErrorOSDisabledHWS()) {
            throw new DlssFeatureUnsupportedException(slResult, operation + " unsupported by hardware/driver");
        }
        if (slResult == DLSS.sl_Result_eErrorDeviceNotCreated() || slResult == DLSS.sl_Result_eErrorNoPlugins()) {
            throw new StreamlineContextException(slResult, operation + " failed in Streamline context");
        }
        throw new DlssEvaluationException(slResult, operation + " failed");
    }

    public static boolean isNativeAvailable() { return DlssLoader.isLoaded(); }

    public static String describeError(int slResult) {
        if (slResult == DLSS.sl_Result_eOk()) return "sl_Result_eOk";
        if (slResult == DLSS.sl_Result_eErrorDriverOutOfDate()) return "sl_Result_eErrorDriverOutOfDate";
        if (slResult == DLSS.sl_Result_eErrorNoSupportedAdapterFound()) return "sl_Result_eErrorNoSupportedAdapterFound";
        if (slResult == DLSS.sl_Result_eErrorAdapterNotSupported()) return "sl_Result_eErrorAdapterNotSupported";
        if (slResult == DLSS.sl_Result_eErrorVulkanAPI()) return "sl_Result_eErrorVulkanAPI";
        if (slResult == DLSS.sl_Result_eErrorDeviceNotCreated()) return "sl_Result_eErrorDeviceNotCreated";
        if (slResult == DLSS.sl_Result_eErrorNoPlugins()) return "sl_Result_eErrorNoPlugins";
        return "sl_Result(" + slResult + ")";
    }
}