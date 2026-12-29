package net.chiretallyn.jing_zero.vulkan;

import java.nio.file.Path;
import java.util.List;

/**
 * Specialized {@link VulkanException} raised on {@code VK_ERROR_DEVICE_LOST (-4)}.
 * Carries {@code VK_EXT_device_fault} address/vendor diagnostics, {@code [FaultForensics]}
 * counters, and the generated crash report file path so the JVM terminates loudly with
 * actionable root-cause data instead of staying alive as a zombie process.
 */
public final class VulkanDeviceLostException extends VulkanException {

    public static final int VK_ERROR_DEVICE_LOST = -4;

    private final String faultDescription;
    private final List<String> addressFaults;
    private final List<String> vendorFaults;
    private final String forensicsSummary;
    private final Path crashReportPath;

    public VulkanDeviceLostException(
            String stage,
            long frameIndex,
            int slotIndex,
            String reason,
            String faultDescription,
            List<String> addressFaults,
            List<String> vendorFaults,
            String forensicsSummary,
            Path crashReportPath) {
        super(VK_ERROR_DEVICE_LOST, stage, frameIndex, slotIndex,
                buildDetail(reason, faultDescription, addressFaults, vendorFaults, forensicsSummary, crashReportPath));
        this.faultDescription = (faultDescription != null) ? faultDescription : "";
        this.addressFaults = (addressFaults != null) ? List.copyOf(addressFaults) : List.of();
        this.vendorFaults = (vendorFaults != null) ? List.copyOf(vendorFaults) : List.of();
        this.forensicsSummary = (forensicsSummary != null) ? forensicsSummary : "";
        this.crashReportPath = crashReportPath;
    }

    private static String buildDetail(
            String reason,
            String faultDescription,
            List<String> addressFaults,
            List<String> vendorFaults,
            String forensicsSummary,
            Path crashReportPath) {
        StringBuilder sb = new StringBuilder(512);
        if (reason != null && !reason.isBlank()) {
            sb.append(reason.trim());
        } else {
            sb.append("GPU device lost");
        }
        if (faultDescription != null && !faultDescription.isBlank()) {
            sb.append("\n  FaultDesc: ").append(faultDescription.trim());
        }
        if (addressFaults != null) {
            for (String af : addressFaults) {
                sb.append("\n  ").append(af);
            }
        }
        if (vendorFaults != null) {
            for (String vf : vendorFaults) {
                sb.append("\n  ").append(vf);
            }
        }
        if (forensicsSummary != null && !forensicsSummary.isBlank()) {
            sb.append("\n  ").append(forensicsSummary);
        }
        if (crashReportPath != null) {
            sb.append("\n  CrashReport: ").append(crashReportPath.toAbsolutePath());
        }
        return sb.toString();
    }

    public String getFaultDescription() {
        return faultDescription;
    }

    public List<String> getAddressFaults() {
        return addressFaults;
    }

    public List<String> getVendorFaults() {
        return vendorFaults;
    }

    public String getForensicsSummary() {
        return forensicsSummary;
    }

    public Path getCrashReportPath() {
        return crashReportPath;
    }
}
