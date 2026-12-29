package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.oidn.OIDNNative;
import net.chiretallyn.oidn.OidnLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>OidnPhotoDenoiser</h1>
 * Intel Open Image Denoise (OIDN 2.5.1) AI Ray-Tracing Denoiser supporting ALL native OIDN backends:
 * <ul>
 *   <li>{@link #DEVICE_AUTO} (0): GPU-vendor-aware automatic selection (CUDA/SYCL/HIP/Metal &rarr; CPU)</li>
 *   <li>{@link #DEVICE_CPU} (1): {@code OIDN_DEVICE_TYPE_CPU} (oneTBB + AVX2/AVX-512/NEON)</li>
 *   <li>{@link #DEVICE_SYCL} (2): {@code OIDN_DEVICE_TYPE_SYCL} (Intel Xe / Arc / Core Ultra iGPU)</li>
 *   <li>{@link #DEVICE_CUDA} (3): {@code OIDN_DEVICE_TYPE_CUDA} (NVIDIA GeForce RTX / Tensor Cores —
 *       note: Intel OIDN has no separate OptiX plugin; CUDA is OIDN's official NVIDIA GPU backend)</li>
 *   <li>{@link #DEVICE_HIP} (4): {@code OIDN_DEVICE_TYPE_HIP} (AMD Radeon / ROCm)</li>
 *   <li>{@link #DEVICE_METAL} (5): {@code OIDN_DEVICE_TYPE_METAL} (Apple Silicon M-series)</li>
 * </ul>
 * <p>
 * Live 60+ FPS gameplay always uses the zero-copy GPU A-SVGF 2.0 compute denoiser to avoid
 * PCIe readback latency; when Photo Mode is enabled ({@code JZVideoConfig.denoiserDevice == 1}),
 * high-quality screenshots and stills are refined through Intel OIDN's neural {@code "RT"} filter
 * on the user-selected backend.
 */
public final class OidnPhotoDenoiser {

    public static final int DEVICE_AUTO = 0;
    public static final int DEVICE_CPU = 1;
    public static final int DEVICE_SYCL = 2;
    public static final int DEVICE_CUDA = 3;
    public static final int DEVICE_HIP = 4;
    public static final int DEVICE_METAL = 5;

    public static final int QUALITY_AUTO = 0;
    public static final int QUALITY_FAST = 1;
    public static final int QUALITY_BALANCED = 2;
    public static final int QUALITY_HIGH = 3;
    private int requestedDeviceType = DEVICE_AUTO;

    private static final Logger LOGGER = LogManager.getLogger("JingZero-OIDN");
    private static final OidnPhotoDenoiser INSTANCE = new OidnPhotoDenoiser();

    private final AtomicBoolean photoModeEnabled = new AtomicBoolean(false);
    private int qualityMode = QUALITY_HIGH;
    private boolean cleanAux = true;
    private int maxMemoryMb = 1024;
    private int activeDeviceType = -1;

    private MemorySegment oidnDevice = MemorySegment.NULL;
    private MemorySegment rtFilter = MemorySegment.NULL;
    private boolean initAttempted = false;
    private boolean initialized = false;
    private String activeDeviceName = "None";
    private boolean usingFallback = false;
    private String lastErrorMessage = "";
    private boolean devicesProbed = false;
    private List<OidnDeviceInfo> cachedDevices = List.of();

    public static String deviceTypeLabel(int deviceType) {
        return switch (deviceType) {
            case DEVICE_AUTO -> "AUTO";
            case DEVICE_CPU -> "CPU";
            case DEVICE_SYCL -> "SYCL";
            case DEVICE_CUDA -> "CUDA";
            case DEVICE_HIP -> "HIP";
            case DEVICE_METAL -> "METAL";
            default -> "UNKNOWN(" + deviceType + ")";
        };
    }

    private OidnPhotoDenoiser() {
    }

    public static OidnPhotoDenoiser getInstance() {
        return INSTANCE;
    }

    public static int mapQualityToOidn(int qualityMode) {
        return switch (qualityMode) {
            case QUALITY_FAST -> OIDNNative.OIDN_QUALITY_FAST();
            case QUALITY_BALANCED -> OIDNNative.OIDN_QUALITY_BALANCED();
            case QUALITY_HIGH -> OIDNNative.OIDN_QUALITY_HIGH();
            default -> OIDNNative.OIDN_QUALITY_DEFAULT();
        };
    }

    private static String readDeviceError(MemorySegment device, Arena arena) {
        MemorySegment pErrMsg = arena.allocate(ValueLayout.ADDRESS);
        pErrMsg.set(ValueLayout.ADDRESS, 0L, MemorySegment.NULL);
        int err = OIDNNative.oidnGetDeviceError(device, pErrMsg);
        if (err == 0) {
            return "";
        }
        MemorySegment msgPtr = pErrMsg.get(ValueLayout.ADDRESS, 0L);
        String msg = (msgPtr == null || msgPtr.equals(MemorySegment.NULL))
                ? ""
                : msgPtr.reinterpret(1024L).getString(0L);
        return "code=" + err + (msg.isEmpty() ? "" : (" (" + msg + ")"));
    }

    public boolean isPhotoModeEnabled() {
        return photoModeEnabled.get();
    }

    public void setPhotoModeEnabled(boolean enabled) {
        this.photoModeEnabled.set(enabled);
    }

    private static void releaseQuietly(MemorySegment buffer) {
        if (buffer != null && !buffer.equals(MemorySegment.NULL)) {
            try {
                OIDNNative.oidnReleaseBuffer(buffer);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Applies user-selected OIDN backend settings. Changing the target device or VRAM cap cleanly
     * invalidates the live {@code OIDNDevice} so the next denoise call re-initializes on the new backend.
     */
    public synchronized void configure(int deviceType, int qualityMode, boolean cleanAux, int maxMemoryMb) {
        int clampedDev = Math.max(DEVICE_AUTO, Math.min(DEVICE_METAL, deviceType));
        int clampedQual = Math.max(QUALITY_AUTO, Math.min(QUALITY_HIGH, qualityMode));
        int clampedMem = (maxMemoryMb <= 0) ? 0 : Math.max(256, Math.min(4096, maxMemoryMb));

        boolean needDeviceReinit = (clampedDev != this.requestedDeviceType) || (clampedMem != this.maxMemoryMb);
        this.requestedDeviceType = clampedDev;
        this.qualityMode = clampedQual;
        this.cleanAux = cleanAux;
        this.maxMemoryMb = clampedMem;

        if (needDeviceReinit) {
            if (initialized || initAttempted) {
                destroy();
            }
        }
    }

    public synchronized List<OidnDeviceInfo> probeAvailableDevices() {
        if (devicesProbed) {
            return cachedDevices;
        }
        devicesProbed = true;
        try {
            if (!OidnLoader.isAvailable()) {
                cachedDevices = List.of();
                return cachedDevices;
            }
            int count = (int) java.lang.foreign.Linker.nativeLinker().downcallHandle(
                    OIDNNative.oidnGetNumPhysicalDevices.address(),
                    java.lang.foreign.FunctionDescriptor.of(ValueLayout.JAVA_INT)).invokeExact();
            if (count <= 0) {
                cachedDevices = List.of();
                return cachedDevices;
            }
            List<OidnDeviceInfo> found = new ArrayList<>(count);
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment kType = arena.allocateFrom("type");
                MemorySegment kName = arena.allocateFrom("name");
                for (int i = 0; i < count; i++) {
                    int type = OIDNNative.oidnGetPhysicalDeviceInt(i, kType);
                    MemorySegment pName = OIDNNative.oidnGetPhysicalDeviceString(i, kName);
                    String name = (pName == null || pName.equals(MemorySegment.NULL))
                            ? deviceTypeLabel(type)
                            : pName.reinterpret(256L).getString(0L);
                    found.add(new OidnDeviceInfo(i, type, name));
                }
            }
            cachedDevices = Collections.unmodifiableList(found);
            LOGGER.info("[OidnPhotoDenoiser] Detected {} OIDN physical device(s): {}", count, getDetectedDevicesSummary());
            return cachedDevices;
        } catch (Throwable t) {
            LOGGER.warn("[OidnPhotoDenoiser] Physical device probe failed: {}", t.getMessage());
            cachedDevices = List.of();
            return cachedDevices;
        }
    }

    public synchronized String getDetectedDevicesSummary() {
        if (!devicesProbed) {
            probeAvailableDevices();
        }
        if (cachedDevices.isEmpty()) {
            return "None";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cachedDevices.size(); i++) {
            if (i > 0) sb.append(", ");
            OidnDeviceInfo d = cachedDevices.get(i);
            sb.append(d.typeLabel()).append(" (").append(d.name()).append(')');
        }
        return sb.toString();
    }

    public synchronized String getStatusSummary() {
        String req = deviceTypeLabel(requestedDeviceType);
        if (initialized) {
            String base = deviceTypeLabel(activeDeviceType) + " — " + activeDeviceName;
            return usingFallback ? (base + " [fallback from " + req + "]") : base;
        }
        if (initAttempted && !lastErrorMessage.isEmpty()) {
            return "Unavailable (" + lastErrorMessage + ")";
        }
        return req + " (Ready)";
    }

    public int getRequestedDeviceType() {
        return requestedDeviceType;
    }

    public int getActiveDeviceType() {
        return activeDeviceType;
    }

    public String getActiveDeviceName() {
        return activeDeviceName;
    }

    public boolean isUsingFallback() {
        return usingFallback;
    }

    private int[] buildCandidateOrder() {
        int[] vendorOrder = net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                .preferredOidnDeviceOrder();
        if (requestedDeviceType == DEVICE_AUTO) {
            return vendorOrder;
        }
        List<Integer> order = new ArrayList<>(vendorOrder.length + 2);
        order.add(requestedDeviceType);
        for (int dt : vendorOrder) {
            if (!order.contains(dt)) {
                order.add(dt);
            }
        }
        if (!order.contains(OIDNNative.OIDN_DEVICE_TYPE_CPU())) {
            order.add(OIDNNative.OIDN_DEVICE_TYPE_CPU());
        }
        return order.stream().mapToInt(Integer::intValue).toArray();
    }

    private String resolveDeviceName(int devType) {
        for (OidnDeviceInfo d : probeAvailableDevices()) {
            if (d.deviceType() == devType) {
                return d.name();
            }
        }
        return deviceTypeLabel(devType);
    }

    public synchronized boolean ensureInitialized() {
        if (initialized) return true;
        if (initAttempted) return false;
        initAttempted = true;
        lastErrorMessage = "";
        usingFallback = false;
        try {
            if (!OidnLoader.isAvailable()) {
                lastErrorMessage = "native library unavailable";
                LOGGER.info("[OidnPhotoDenoiser] OpenImageDenoise native library unavailable.");
                return false;
            }
            probeAvailableDevices();

            int[] deviceOrder = buildCandidateOrder();
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment kMaxMem = arena.allocateFrom("maxMemoryMB");
                MemorySegment kType = arena.allocateFrom("type");
                MemorySegment kRt = arena.allocateFrom("RT");
                MemorySegment kHdr = arena.allocateFrom("hdr");
                MemorySegment kCleanAux = arena.allocateFrom("cleanAux");
                MemorySegment kQuality = arena.allocateFrom("quality");

                for (int devType : deviceOrder) {
                    MemorySegment candidate = MemorySegment.NULL;
                    try {
                        candidate = OIDNNative.oidnNewDevice(devType);
                        if (candidate == null || candidate.equals(MemorySegment.NULL)) {
                            continue;
                        }
                        if (maxMemoryMb > 0 && devType != OIDNNative.OIDN_DEVICE_TYPE_CPU()) {
                            OIDNNative.oidnSetDeviceInt(candidate, kMaxMem, maxMemoryMb);
                        }
                        OIDNNative.oidnCommitDevice(candidate);
                        String devErr = readDeviceError(candidate, arena);
                        if (!devErr.isEmpty()) {
                            LOGGER.warn("[OidnPhotoDenoiser] Backend {} failed commit: {}", deviceTypeLabel(devType), devErr);
                            OIDNNative.oidnReleaseDevice(candidate);
                            continue;
                        }
                        MemorySegment filter = OIDNNative.oidnNewFilter(candidate, kRt);
                        if (filter == null || filter.equals(MemorySegment.NULL)) {
                            OIDNNative.oidnReleaseDevice(candidate);
                            continue;
                        }
                        OIDNNative.oidnSetFilterBool(filter, kHdr, true);
                        OIDNNative.oidnSetFilterBool(filter, kCleanAux, cleanAux);
                        OIDNNative.oidnSetFilterInt(filter, kQuality, mapQualityToOidn(qualityMode));

                        int resolvedType = devType;
                        if (devType == OIDNNative.OIDN_DEVICE_TYPE_DEFAULT()) {
                            int queried = OIDNNative.oidnGetDeviceInt(candidate, kType);
                            if (queried >= DEVICE_CPU && queried <= DEVICE_METAL) {
                                resolvedType = queried;
                            }
                        }

                        this.oidnDevice = candidate;
                        this.rtFilter = filter;
                        this.activeDeviceType = resolvedType;
                        this.activeDeviceName = resolveDeviceName(resolvedType);
                        this.usingFallback = (requestedDeviceType != DEVICE_AUTO && resolvedType != requestedDeviceType);
                        this.initialized = true;

                        if (usingFallback) {
                            LOGGER.warn("[OidnPhotoDenoiser] Requested OIDN backend {} unavailable; fell back cleanly to {} ({}).",
                                    deviceTypeLabel(requestedDeviceType), deviceTypeLabel(activeDeviceType), activeDeviceName);
                        } else {
                            LOGGER.info("[OidnPhotoDenoiser] Intel Open Image Denoise 2.5.1 (RT HDR) armed on {} — {} | quality={} | cleanAux={} | maxMemMB={}",
                                    deviceTypeLabel(activeDeviceType), activeDeviceName, qualityMode, cleanAux, maxMemoryMb);
                        }
                        return true;
                    } catch (Throwable backendErr) {
                        LOGGER.warn("[OidnPhotoDenoiser] Backend {} threw during init: {}", deviceTypeLabel(devType), backendErr.getMessage());
                        if (candidate != null && !candidate.equals(MemorySegment.NULL)) {
                            try {
                                OIDNNative.oidnReleaseDevice(candidate);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
            lastErrorMessage = "no working OIDN backend";
            return false;
        } catch (Throwable t) {
            lastErrorMessage = String.valueOf(t.getMessage());
            LOGGER.warn("[OidnPhotoDenoiser] Init skipped: {}", t.getMessage());
            destroy();
            return false;
        }
    }

    /**
     * Denoises an interleaved FP32 RGB HDR image into {@code outputRgb32} via OIDN {@code "RT"}
     * on the active backend (CUDA / SYCL / HIP / Metal / CPU).
     */
    public synchronized boolean denoiseHdrRgb32(float[] inputRgb32, float[] outputRgb32, int width, int height) {
        return denoiseHdrRgb32WithAux(inputRgb32, null, null, outputRgb32, width, height);
    }

    /**
     * Denoises an interleaved FP32 RGB HDR image with optional auxiliary {@code albedoRgb32} and
     * {@code normalRgb32} buffers (each {@code width * height * 3} FP32 floats).
     */
    public synchronized boolean denoiseHdrRgb32WithAux(
            float[] inputRgb32,
            float[] albedoRgb32,
            float[] normalRgb32,
            float[] outputRgb32,
            int width,
            int height) {
        if (inputRgb32 == null || outputRgb32 == null || width <= 0 || height <= 0) return false;
        int expected = width * height * 3;
        if (inputRgb32.length < expected || outputRgb32.length < expected) return false;
        boolean hasAlbedo = (albedoRgb32 != null && albedoRgb32.length >= expected);
        boolean hasNormal = (normalRgb32 != null && normalRgb32.length >= expected);
        if (!ensureInitialized()) return false;

        try (Arena arena = TbbArena.ofConfined()) {
            long bytes = (long) expected * 4L;
            MemorySegment hostIn = arena.allocate(bytes, 16L);
            MemorySegment hostOut = arena.allocate(bytes, 16L);
            MemorySegment.copy(inputRgb32, 0, hostIn, ValueLayout.JAVA_FLOAT, 0L, expected);

            // Device-managed OIDN buffers work identically across CUDA, SYCL, HIP, Metal, and CPU.
            MemorySegment devIn = OIDNNative.oidnNewBuffer(oidnDevice, bytes);
            MemorySegment devOut = OIDNNative.oidnNewBuffer(oidnDevice, bytes);
            MemorySegment devAlbedo = hasAlbedo ? OIDNNative.oidnNewBuffer(oidnDevice, bytes) : MemorySegment.NULL;
            MemorySegment devNormal = hasNormal ? OIDNNative.oidnNewBuffer(oidnDevice, bytes) : MemorySegment.NULL;
            if (devIn.equals(MemorySegment.NULL) || devOut.equals(MemorySegment.NULL)
                    || (hasAlbedo && devAlbedo.equals(MemorySegment.NULL))
                    || (hasNormal && devNormal.equals(MemorySegment.NULL))) {
                releaseQuietly(devIn);
                releaseQuietly(devOut);
                releaseQuietly(devAlbedo);
                releaseQuietly(devNormal);
                return false;
            }
            try {
                OIDNNative.oidnWriteBuffer(devIn, 0L, bytes, hostIn);

                int fmt = OIDNNative.OIDN_FORMAT_FLOAT3();
                long pixelStride = 12L;
                long rowStride = (long) width * pixelStride;
                OIDNNative.oidnSetFilterImage(rtFilter, arena.allocateFrom("color"), devIn, fmt, width, height, 0L, pixelStride, rowStride);
                if (hasAlbedo) {
                    MemorySegment hostAlb = arena.allocate(bytes, 16L);
                    MemorySegment.copy(albedoRgb32, 0, hostAlb, ValueLayout.JAVA_FLOAT, 0L, expected);
                    OIDNNative.oidnWriteBuffer(devAlbedo, 0L, bytes, hostAlb);
                    OIDNNative.oidnSetFilterImage(rtFilter, arena.allocateFrom("albedo"), devAlbedo, fmt, width, height, 0L, pixelStride, rowStride);
                }
                if (hasNormal) {
                    MemorySegment hostNrm = arena.allocate(bytes, 16L);
                    MemorySegment.copy(normalRgb32, 0, hostNrm, ValueLayout.JAVA_FLOAT, 0L, expected);
                    OIDNNative.oidnWriteBuffer(devNormal, 0L, bytes, hostNrm);
                    OIDNNative.oidnSetFilterImage(rtFilter, arena.allocateFrom("normal"), devNormal, fmt, width, height, 0L, pixelStride, rowStride);
                }
                OIDNNative.oidnSetFilterImage(rtFilter, arena.allocateFrom("output"), devOut, fmt, width, height, 0L, pixelStride, rowStride);
                OIDNNative.oidnSetFilterBool(rtFilter, arena.allocateFrom("hdr"), true);
                OIDNNative.oidnSetFilterBool(rtFilter, arena.allocateFrom("cleanAux"), cleanAux);
                OIDNNative.oidnSetFilterInt(rtFilter, arena.allocateFrom("quality"), mapQualityToOidn(qualityMode));
                OIDNNative.oidnCommitFilter(rtFilter);
                OIDNNative.oidnExecuteFilter(rtFilter);

                String err = readDeviceError(oidnDevice, arena);
                if (!err.isEmpty()) {
                    lastErrorMessage = err;
                    LOGGER.warn("[OidnPhotoDenoiser] OIDN ({}) execution error: {}", deviceTypeLabel(activeDeviceType), err);
                    return false;
                }
                OIDNNative.oidnReadBuffer(devOut, 0L, bytes, hostOut);
                MemorySegment.copy(hostOut, ValueLayout.JAVA_FLOAT, 0L, outputRgb32, 0, expected);
                return true;
            } finally {
                releaseQuietly(devIn);
                releaseQuietly(devOut);
                releaseQuietly(devAlbedo);
                releaseQuietly(devNormal);
            }
        } catch (Throwable t) {
            lastErrorMessage = String.valueOf(t.getMessage());
            LOGGER.warn("[OidnPhotoDenoiser] Denoise failed on {}: {}", deviceTypeLabel(activeDeviceType), t.getMessage());
            return false;
        }
    }

    public synchronized void destroy() {
        if (!rtFilter.equals(MemorySegment.NULL)) {
            try {
                OIDNNative.oidnReleaseFilter(rtFilter);
            } catch (Throwable ignored) {
            }
            rtFilter = MemorySegment.NULL;
        }
        if (!oidnDevice.equals(MemorySegment.NULL)) {
            try {
                OIDNNative.oidnReleaseDevice(oidnDevice);
            } catch (Throwable ignored) {
            }
            oidnDevice = MemorySegment.NULL;
        }
        activeDeviceType = -1;
        activeDeviceName = "None";
        usingFallback = false;
        initialized = false;
        initAttempted = false;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public record OidnDeviceInfo(int physicalId, int deviceType, String name) {
        public String typeLabel() {
            return OidnPhotoDenoiser.deviceTypeLabel(deviceType);
        }
    }
}
