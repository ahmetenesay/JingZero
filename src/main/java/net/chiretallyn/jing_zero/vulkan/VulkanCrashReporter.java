package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Writes structured, human-readable Vulkan fatal crash reports to
 * {@code crash-reports/jingzero-vulkan-<timestamp>-frame<N>.txt} so GPU hangs,
 * {@code VK_ERROR_DEVICE_LOST}, and fatal {@code VkResult} errors are never lost
 * or buried inside noisy multi-megabyte runtime logs.
 */
final class VulkanCrashReporter {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VulkanCrash");
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final DateTimeFormatter ISO_TS = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private VulkanCrashReporter() {
    }

    static Path writeDeviceLostReport(
            String reason,
            long frameIndex,
            int slotIndex,
            VulkanDeviceSelector.PhysicalDeviceInfo physInfo,
            String faultDescription,
            List<String> addressFaults,
            List<String> vendorFaults,
            String forensicsSummary,
            Thread faultingThread,
            StackTraceElement[] callerStack) {
        return writeReportInternal(
                "VK_ERROR_DEVICE_LOST (-4)",
                reason,
                frameIndex,
                slotIndex,
                physInfo,
                faultDescription,
                addressFaults,
                vendorFaults,
                forensicsSummary,
                faultingThread,
                callerStack
        );
    }

    static Path writeFatalVulkanReport(
            int vkResult,
            String stage,
            String reason,
            long frameIndex,
            int slotIndex,
            VulkanDeviceSelector.PhysicalDeviceInfo physInfo,
            Thread faultingThread,
            StackTraceElement[] callerStack) {
        String header = VulkanException.describeVkResult(vkResult) + " (" + vkResult + ") @ " + stage;
        return writeReportInternal(
                header,
                reason,
                frameIndex,
                slotIndex,
                physInfo,
                "",
                List.of(),
                List.of(),
                "",
                faultingThread,
                callerStack
        );
    }

    private static Path writeReportInternal(
            String errorHeader,
            String reason,
            long frameIndex,
            int slotIndex,
            VulkanDeviceSelector.PhysicalDeviceInfo physInfo,
            String faultDescription,
            List<String> addressFaults,
            List<String> vendorFaults,
            String forensicsSummary,
            Thread faultingThread,
            StackTraceElement[] callerStack) {
        try {
            LocalDateTime now = LocalDateTime.now();
            Path dir = Path.of("crash-reports").toAbsolutePath();
            Files.createDirectories(dir);
            String fileName = "jingzero-vulkan-" + now.format(FILE_TS) + "-frame" + Math.max(0L, frameIndex) + ".txt";
            Path out = dir.resolve(fileName);

            Runtime rt = Runtime.getRuntime();
            long heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
            long heapTotalMb = rt.totalMemory() / (1024L * 1024L);
            long heapMaxMb = rt.maxMemory() / (1024L * 1024L);

            StringBuilder sb = new StringBuilder(4096);
            sb.append("================================================================================\n");
            sb.append("JingZero Bare-Metal Vulkan Fatal Crash Report\n");
            sb.append("================================================================================\n");
            sb.append("Timestamp     : ").append(now.format(ISO_TS)).append('\n');
            sb.append("Error         : ").append(errorHeader).append('\n');
            sb.append("Reason        : ").append(reason != null ? reason : "unspecified").append('\n');
            sb.append("Frame / Slot  : frame=").append(frameIndex).append(" / slot=").append(slotIndex).append('\n');
            sb.append("Thread        : ").append(faultingThread != null ? faultingThread.getName() : "unknown")
                    .append(" (id=").append(faultingThread != null ? faultingThread.threadId() : -1L).append(")\n");
            sb.append("FailFast      : jz.vkFailFast=").append(System.getProperty("jz.vkFailFast", "false"))
                    .append(" | jz.vkHardCrash=").append(System.getProperty("jz.vkHardCrash", "false")).append('\n');
            sb.append("Java / OS     : ").append(System.getProperty("java.version"))
                    .append(" (").append(System.getProperty("java.vendor")).append(") | ")
                    .append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version"))
                    .append(" [").append(System.getProperty("os.arch")).append("]\n");

            if (physInfo != null) {
                sb.append("GPU           : ").append(physInfo.name())
                        .append(" (vendor=0x").append(Integer.toHexString(physInfo.vendorId()))
                        .append(", device=0x").append(Integer.toHexString(physInfo.deviceId()))
                        .append(", vk=").append(physInfo.apiMajor()).append('.').append(physInfo.apiMinor())
                        .append(", ReBAR=").append(physInfo.rebarHeapBytes() / (1024L * 1024L)).append(" MB)\n");
            }
            try {
                var ladder = GpuFeatureLadder.getInstance();
                if (ladder.isProbed()) {
                    sb.append("FeatureLadder : Arch=").append(ladder.getArchitecture().displayName)
                            .append(" | HWRT=").append(ladder.getHwrtTier()).append('(').append(ladder.isHwrtActive()).append(')')
                            .append(" | MeshShader=").append(ladder.getMeshShaderTier()).append('(').append(ladder.isMeshShaderActive()).append(')')
                            .append(" | OMM=").append(ladder.getOmmTier()).append('(').append(ladder.isOmmActive()).append(')')
                            .append(" | SER=").append(ladder.getSerTier()).append('(').append(ladder.isSerActive()).append(")\n");
                }
            } catch (Throwable ignored) {
            }
            try {
                var vCfg = JZVideoConfig.getInstance();
                sb.append("VideoFlags    : dh=").append(vCfg.dhLodEnabled)
                        .append(" (dist=").append(vCfg.dhLodDistanceBlocks)
                        .append(", geom=").append(vCfg.dhLodGeometryMode)
                        .append(", rasterOnly=").append(vCfg.dhRasterShadingOnly).append(")")
                        .append(" | upscaler=").append(vCfg.upscalingType).append('/').append(vCfg.upscalingMode)
                        .append(" | dlssRR=").append(vCfg.dlssRayReconstruction)
                        .append(" | dlssFG=").append(vCfg.dlssFrameGenMode)
                        .append(" | disableSL=").append(Boolean.getBoolean("jz.disableStreamline"))
                        .append(" | vkValidation=").append(System.getProperty("jz.vkValidation", "false")).append('\n');
            } catch (Throwable ignored) {
            }

            sb.append("\n--- Memory Telemetry ---\n");
            sb.append("JVM Heap      : used=").append(heapUsedMb).append(" MB | committed=").append(heapTotalMb)
                    .append(" MB | max=").append(heapMaxMb).append(" MB\n");
            try {
                sb.append("OffHeap/VRAM  : trackedVram=").append(VulkanVramCleaner.getTotalVramBytes() / (1024L * 1024L))
                        .append(" MB | offHeap=").append(VulkanVramCleaner.getTotalOffHeapBytes() / (1024L * 1024L)).append(" MB\n");
                var vma = VulkanVmaAllocator.getInstance();
                if (vma.isAvailable()) {
                    var b = vma.queryHeapBudgets();
                    sb.append("VMA           : allocs=").append(vma.getLiveAllocationCount())
                            .append(" | usage=").append(b.totalUsageBytes() / (1024L * 1024L))
                            .append(" MB / budget=").append(b.totalBudgetBytes() / (1024L * 1024L)).append(" MB\n");
                }
            } catch (Throwable ignored) {
            }

            if ((faultDescription != null && !faultDescription.isBlank())
                    || (addressFaults != null && !addressFaults.isEmpty())
                    || (vendorFaults != null && !vendorFaults.isEmpty())
                    || (forensicsSummary != null && !forensicsSummary.isBlank())) {
                sb.append("\n--- VK_EXT_device_fault & FaultForensics ---\n");
                if (faultDescription != null && !faultDescription.isBlank()) {
                    sb.append("Description   : ").append(faultDescription).append('\n');
                }
                if (addressFaults != null) {
                    for (String af : addressFaults) {
                        sb.append(af).append('\n');
                    }
                }
                if (vendorFaults != null) {
                    for (String vf : vendorFaults) {
                        sb.append(vf).append('\n');
                    }
                }
                if (forensicsSummary != null && !forensicsSummary.isBlank()) {
                    sb.append(forensicsSummary).append('\n');
                }
            }

            if (callerStack != null && callerStack.length > 0) {
                sb.append("\n--- Java Call Stack ---\n");
                for (StackTraceElement el : callerStack) {
                    sb.append("    at ").append(el).append('\n');
                }
            }
            sb.append("================================================================================\n");

            Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
            LOGGER.error("[VulkanCrashReporter] Crash report written: {}", out);
            return out;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanCrashReporter] Could not write crash report: {}", t.toString());
            return null;
        }
    }
}
