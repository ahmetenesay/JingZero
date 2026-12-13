package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.oidn.OIDNNative;
import net.chiretallyn.oidn.OidnLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>OidnPhotoDenoiser</h1>
 * Intel Open Image Denoise (OIDN 2.x) AI Ray-Tracing Denoiser for Photo / Screenshot &amp;
 * Pause-Still High-Quality Offline Mode ({@code JZVideoConfig.denoiserDevice == 1}).
 * <p>
 * Live 60+ FPS gameplay always uses the zero-copy GPU A-SVGF 2.0 compute denoiser to avoid
 * PCIe readback latency; when the user enables OIDN Photo Mode, high-quality stills and
 * screenshots can be denoised through Intel's neural {@code "RT"} filter on CUDA/SYCL/CPU.
 */
public final class OidnPhotoDenoiser {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-OIDN");
    private static final OidnPhotoDenoiser INSTANCE = new OidnPhotoDenoiser();
    private final AtomicBoolean photoModeEnabled = new AtomicBoolean(false);
    private MemorySegment oidnDevice = MemorySegment.NULL;
    private MemorySegment rtFilter = MemorySegment.NULL;
    private boolean initAttempted = false;
    private boolean initialized = false;

    private OidnPhotoDenoiser() {
    }

    public static OidnPhotoDenoiser getInstance() {
        return INSTANCE;
    }

    public boolean isPhotoModeEnabled() {
        return photoModeEnabled.get();
    }

    public void setPhotoModeEnabled(boolean enabled) {
        this.photoModeEnabled.set(enabled);
    }

    public synchronized boolean ensureInitialized() {
        if (initialized) return true;
        if (initAttempted) return false;
        initAttempted = true;
        try {
            if (!OidnLoader.isAvailable()) {
                LOGGER.info("[OidnPhotoDenoiser] OpenImageDenoise native library unavailable.");
                return false;
            }
            oidnDevice = OIDNNative.oidnNewDevice(OIDNNative.OIDN_DEVICE_TYPE_DEFAULT());
            if (oidnDevice.equals(MemorySegment.NULL)) {
                oidnDevice = OIDNNative.oidnNewDevice(OIDNNative.OIDN_DEVICE_TYPE_CPU());
            }
            if (oidnDevice.equals(MemorySegment.NULL)) {
                return false;
            }
            OIDNNative.oidnCommitDevice(oidnDevice);
            try (Arena arena = TbbArena.ofConfined()) {
                rtFilter = OIDNNative.oidnNewFilter(oidnDevice, arena.allocateFrom("RT"));
                if (rtFilter.equals(MemorySegment.NULL)) {
                    OIDNNative.oidnReleaseDevice(oidnDevice);
                    oidnDevice = MemorySegment.NULL;
                    return false;
                }
                OIDNNative.oidnSetFilterBool(rtFilter, arena.allocateFrom("hdr"), true);
            }
            initialized = true;
            LOGGER.info("[OidnPhotoDenoiser] Intel Open Image Denoise (RT HDR filter) armed for Photo/Still Quality Mode.");
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[OidnPhotoDenoiser] Init skipped: {}", t.getMessage());
            destroy();
            return false;
        }
    }

    /**
     * Denoises an interleaved FP32 RGB HDR image in-place or into {@code outputRgb32} via OIDN {@code "RT"}.
     *
     * @param inputRgb32  FP32 RGB array of length {@code width * height * 3}
     * @param outputRgb32 FP32 RGB destination array of length {@code width * height * 3}
     * @param width       image width in pixels
     * @param height      image height in pixels
     * @return {@code true} if OIDN executed cleanly with zero device error
     */
    public synchronized boolean denoiseHdrRgb32(float[] inputRgb32, float[] outputRgb32, int width, int height) {
        if (inputRgb32 == null || outputRgb32 == null || width <= 0 || height <= 0) return false;
        int expected = width * height * 3;
        if (inputRgb32.length < expected || outputRgb32.length < expected) return false;
        if (!ensureInitialized()) return false;

        try (Arena arena = TbbArena.ofConfined()) {
            long bytes = (long) expected * 4L;
            MemorySegment inSeg = arena.allocate(bytes, 16L);
            MemorySegment outSeg = arena.allocate(bytes, 16L);
            MemorySegment.copy(inputRgb32, 0, inSeg, ValueLayout.JAVA_FLOAT, 0L, expected);

            int fmt = OIDNNative.OIDN_FORMAT_FLOAT3();
            long pixelStride = 12L;
            long rowStride = (long) width * pixelStride;
            OIDNNative.oidnSetSharedFilterImage(rtFilter, arena.allocateFrom("color"), inSeg, fmt, width, height, 0L, pixelStride, rowStride);
            OIDNNative.oidnSetSharedFilterImage(rtFilter, arena.allocateFrom("output"), outSeg, fmt, width, height, 0L, pixelStride, rowStride);
            OIDNNative.oidnSetFilterBool(rtFilter, arena.allocateFrom("hdr"), true);
            OIDNNative.oidnCommitFilter(rtFilter);
            OIDNNative.oidnExecuteFilter(rtFilter);

            MemorySegment pErrMsg = arena.allocate(ValueLayout.ADDRESS);
            int err = OIDNNative.oidnGetDeviceError(oidnDevice, pErrMsg);
            if (err != 0) {
                LOGGER.warn("[OidnPhotoDenoiser] OIDN execution error code={}", err);
                return false;
            }
            MemorySegment.copy(outSeg, ValueLayout.JAVA_FLOAT, 0L, outputRgb32, 0, expected);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[OidnPhotoDenoiser] Denoise failed: {}", t.getMessage());
            return false;
        }
    }

    public boolean isInitialized() {
        return initialized;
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
        initialized = false;
        initAttempted = false;
    }
}
