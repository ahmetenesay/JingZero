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
            // GPU-Vendor-Aware OIDN Device Priority (NVIDIA->CUDA, Intel->SYCL, AMD->HIP, Apple->METAL, else DEFAULT/CPU)
            int[] deviceOrder = net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance()
                    .preferredOidnDeviceOrder();
            for (int devType : deviceOrder) {
                oidnDevice = OIDNNative.oidnNewDevice(devType);
                if (!oidnDevice.equals(MemorySegment.NULL)) {
                    break;
                }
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
            MemorySegment hostIn = arena.allocate(bytes, 16L);
            MemorySegment hostOut = arena.allocate(bytes, 16L);
            MemorySegment.copy(inputRgb32, 0, hostIn, ValueLayout.JAVA_FLOAT, 0L, expected);

            // Use device-managed OIDN buffers so CUDA (NVIDIA), SYCL (Intel), HIP (AMD), Metal (Apple),
            // AND CPU devices all execute cleanly without rejecting raw host pointers (error code 2)!
            MemorySegment devIn = OIDNNative.oidnNewBuffer(oidnDevice, bytes);
            MemorySegment devOut = OIDNNative.oidnNewBuffer(oidnDevice, bytes);
            if (devIn.equals(MemorySegment.NULL) || devOut.equals(MemorySegment.NULL)) {
                if (!devIn.equals(MemorySegment.NULL)) OIDNNative.oidnReleaseBuffer(devIn);
                if (!devOut.equals(MemorySegment.NULL)) OIDNNative.oidnReleaseBuffer(devOut);
                return false;
            }
            try {
                OIDNNative.oidnWriteBuffer(devIn, 0L, bytes, hostIn);

                int fmt = OIDNNative.OIDN_FORMAT_FLOAT3();
                long pixelStride = 12L;
                long rowStride = (long) width * pixelStride;
                OIDNNative.oidnSetFilterImage(rtFilter, arena.allocateFrom("color"), devIn, fmt, width, height, 0L, pixelStride, rowStride);
                OIDNNative.oidnSetFilterImage(rtFilter, arena.allocateFrom("output"), devOut, fmt, width, height, 0L, pixelStride, rowStride);
                OIDNNative.oidnSetFilterBool(rtFilter, arena.allocateFrom("hdr"), true);
                OIDNNative.oidnCommitFilter(rtFilter);
                OIDNNative.oidnExecuteFilter(rtFilter);

                MemorySegment pErrMsg = arena.allocate(ValueLayout.ADDRESS);
                int err = OIDNNative.oidnGetDeviceError(oidnDevice, pErrMsg);
                if (err != 0) {
                    LOGGER.warn("[OidnPhotoDenoiser] OIDN execution error code={}", err);
                    return false;
                }
                OIDNNative.oidnReadBuffer(devOut, 0L, bytes, hostOut);
                MemorySegment.copy(hostOut, ValueLayout.JAVA_FLOAT, 0L, outputRgb32, 0, expected);
                return true;
            } finally {
                OIDNNative.oidnReleaseBuffer(devIn);
                OIDNNative.oidnReleaseBuffer(devOut);
            }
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
