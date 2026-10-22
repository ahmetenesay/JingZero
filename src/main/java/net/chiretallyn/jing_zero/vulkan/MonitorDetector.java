package net.chiretallyn.jing_zero.vulkan;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Native Hardware & Virtual Monitor Detector (Win32 & Vulkan).
 * <p>
 * Specifically detects:
 * <ul>
 *   <li>Physical monitors and native panels.</li>
 *   <li>NVIDIA Control Panel Virtual Super Resolution (DSR / DLDSR) virtual display modes.</li>
 *   <li>AMD Virtual Super Resolution (VSR).</li>
 *   <li>Custom virtual display drivers and virtual display dongles.</li>
 * </ul>
 * 100% Pure Panama FFM (Zero LWJGL).
 */
public final class MonitorDetector {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Monitor");

    public record MonitorInfo(
            String deviceName,
            String monitorString,
            int x,
            int y,
            int width,
            int height,
            int refreshRate,
            int bitsPerPixel,
            boolean isPrimary,
            boolean isVirtualOrDsr
    ) {}

    private static final List<MonitorInfo> DETECTED_MONITORS = new ArrayList<>();
    private static boolean probed = false;

    private MonitorDetector() {}

    /**
     * Probes all connected and virtual monitors on the host system.
     */
    public static synchronized List<MonitorInfo> getMonitors() {
        if (!probed) {
            probeMonitors();
            probed = true;
        }
        return Collections.unmodifiableList(DETECTED_MONITORS);
    }

    /**
     * Returns true if any active monitor is running a virtual resolution (e.g. NVIDIA DSR/DLDSR).
     */
    public static boolean hasVirtualOrDsrMonitor() {
        for (MonitorInfo info : getMonitors()) {
            if (info.isVirtualOrDsr()) return true;
        }
        return false;
    }

    private static void probeMonitors() {
        DETECTED_MONITORS.clear();

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win")) {
            LOGGER.info("[MonitorDetector] Non-Windows OS detected ({}), using fallback monitor config.", os);
            DETECTED_MONITORS.add(new MonitorInfo("Default", "Standard Monitor", 0, 0, 1920, 1080, 60, 32, true, false));
            return;
        }

        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup user32 = SymbolLookup.libraryLookup("user32", Arena.global());

            var optEnum = user32.find("EnumDisplayDevicesA");
            var optSettings = user32.find("EnumDisplaySettingsA");

            if (optEnum.isEmpty() || optSettings.isEmpty()) {
                LOGGER.warn("[MonitorDetector] EnumDisplayDevicesA or EnumDisplaySettingsA not found in user32.dll");
                return;
            }

            MethodHandle enumDisplayDevices = linker.downcallHandle(
                    optEnum.get(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)
            );

            MethodHandle enumDisplaySettings = linker.downcallHandle(
                    optSettings.get(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
            );

            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                int displayDeviceSize = 424;
                MemorySegment displayDevice = arena.allocate(displayDeviceSize);

                int devModeSize = 156;
                MemorySegment devMode = arena.allocate(devModeSize);

                int devNum = 0;
                while (true) {
                    displayDevice.fill((byte) 0);
                    displayDevice.set(ValueLayout.JAVA_INT, 0, displayDeviceSize);

                    int success = (int) enumDisplayDevices.invokeExact(MemorySegment.NULL, devNum, displayDevice, 0);
                    if (success == 0) break;

                    int stateFlags = displayDevice.get(ValueLayout.JAVA_INT, 164);
                    if ((stateFlags & 0x00000001) != 0) {
                        byte[] nameBytes = new byte[32];
                        MemorySegment.copy(displayDevice, 4, MemorySegment.ofArray(nameBytes), 0, 32);
                        String devName = new String(nameBytes, StandardCharsets.US_ASCII).trim().replace("\0", "");

                        byte[] stringBytes = new byte[128];
                        MemorySegment.copy(displayDevice, 36, MemorySegment.ofArray(stringBytes), 0, 128);
                        String devString = new String(stringBytes, StandardCharsets.US_ASCII).trim().replace("\0", "");

                        boolean isPrimary = (stateFlags & 0x00000004) != 0;

                        devMode.fill((byte) 0);
                        devMode.set(ValueLayout.JAVA_SHORT, 36, (short) devModeSize);

                        int settingSuccess = (int) enumDisplaySettings.invokeExact(
                                arena.allocateFrom(devName, StandardCharsets.US_ASCII),
                                -1,
                                devMode
                        );

                        if (settingSuccess != 0) {
                            int posX = devMode.get(ValueLayout.JAVA_INT, 44);
                            int posY = devMode.get(ValueLayout.JAVA_INT, 48);
                            int bpp = devMode.get(ValueLayout.JAVA_INT, 104);
                            int width = devMode.get(ValueLayout.JAVA_INT, 108);
                            int height = devMode.get(ValueLayout.JAVA_INT, 112);
                            int freq = devMode.get(ValueLayout.JAVA_INT, 120);

                            boolean isVirtual = devString.toLowerCase(Locale.ROOT).contains("virtual") ||
                                                devName.toLowerCase(Locale.ROOT).contains("virtual") ||
                                                (width > 3840 && height > 2160);

                            MonitorInfo info = new MonitorInfo(
                                    devName,
                                    devString,
                                    posX,
                                    posY,
                                    width,
                                    height,
                                    freq,
                                    bpp,
                                    isPrimary,
                                    isVirtual
                            );

                            DETECTED_MONITORS.add(info);
                            LOGGER.info("[MonitorDetector] Detected Display [{}]: {} (\"{}\") | {}x{}@{}Hz | Primary: {} | Virtual/DSR: {}",
                                    devNum, devName, devString, width, height, freq, isPrimary, isVirtual);
                        }
                    }
                    devNum++;
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[MonitorDetector] Failed querying Win32 monitor list via Panama FFM: {}", t.getMessage());
        }

        if (DETECTED_MONITORS.isEmpty()) {
            DETECTED_MONITORS.add(new MonitorInfo("\\\\.\\DISPLAY1", "Default Display", 0, 0, 1920, 1080, 60, 32, true, false));
        }
    }
}
