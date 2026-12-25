package net.chiretallyn.jing_zero.video;

import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Coordinates pre-Mojang-Studios 4K60 H.265 intro video playback ({@code JZ-Generic-Setup-1.mp4})
 * using GPU Vulkan Video Decode ({@code VK_KHR_video_decode_h265}) + synced Windows Media Foundation / Miniaudio AAC audio.
 */
public final class VulkanIntroVideoPlayer {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-IntroVideo");
    private static final VulkanIntroVideoPlayer INSTANCE = new VulkanIntroVideoPlayer();
    private static final String INTRO_RESOURCE = "/assets/jing_zero/videos/JZ-Generic-Setup-1.mp4";

    private volatile boolean started = false;
    private volatile boolean playing = false;
    private volatile boolean finished = false;

    private Mp4H265AacDemuxer demuxer;
    private VulkanVideoH265Decoder decoder;
    private WindowsMediaFoundationAudioPlayer audioPlayer;
    private long startNanoTime = 0L;

    private VulkanIntroVideoPlayer() {
    }

    public static VulkanIntroVideoPlayer getInstance() {
        return INSTANCE;
    }

    public boolean isPlaying() {
        return playing && !finished;
    }

    public boolean isFinished() {
        return finished;
    }

    /**
     * Starts intro video playback once when VulkanContext is ready (before Mojang Studios).
     */
    public synchronized void ensureStarted() {
        if (started || finished) return;
        started = true;

        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isVideoDecodeH265Enabled()) {
            LOGGER.info("[IntroVideo] Vulkan Video H.265 not supported on this device/driver; skipping straight to Mojang Studios.");
            finished = true;
            return;
        }

        try (InputStream is = VulkanIntroVideoPlayer.class.getResourceAsStream(INTRO_RESOURCE)) {
            if (is == null) {
                LOGGER.warn("[IntroVideo] Resource not found: {}; skipping.", INTRO_RESOURCE);
                finished = true;
                return;
            }
            this.demuxer = Mp4H265AacDemuxer.load(is);
            this.decoder = new VulkanVideoH265Decoder(ctx, demuxer);
            LOGGER.info("[IntroVideo] Decoding AAC audio via Windows Media Foundation...");
            this.audioPlayer = WindowsMediaFoundationAudioPlayer.createFromMp4Bytes(demuxer.mp4Bytes);
            LOGGER.info("[IntroVideo] Audio ready={}, decoding keyframe 0 on GPU VideoQueue...", this.audioPlayer != null);

            // Decode frame 0 before starting audio clock so frame 0 is immediately ready
            if (!decoder.decodeUpToSample(0)) {
                throw new IllegalStateException("Failed to decode initial H.265 keyframe");
            }
            this.startNanoTime = System.nanoTime();
            if (this.audioPlayer != null) {
                this.audioPlayer.start();
            }
            this.playing = true;
            LOGGER.info("[IntroVideo] Playing 4K60 H.265 intro via Vulkan Video Decode ({}s, audio={}).",
                    String.format("%.2f", demuxer.durationSec), this.audioPlayer != null);
        } catch (Throwable t) {
            LOGGER.warn("[IntroVideo] Failed to initialize Vulkan Video intro; skipping to Mojang Studios: {}", t.getMessage());
            stopAndRelease();
        }
    }

    public synchronized void skip() {
        if (!finished) {
            stopAndRelease();
        }
    }

    /**
     * Advances GPU decode to match the audio/wall clock and records the 2D NV12->RGBA blit to the swapchain image.
     */
    public synchronized void recordPresentFrame(MemorySegment gfxCmd, Arena arena, MemorySegment swapchainImage, int winW, int winH) {
        if (!playing || finished || decoder == null || demuxer == null) {
            return;
        }
        double elapsed = (audioPlayer != null)
                ? audioPlayer.getElapsedSeconds()
                : ((System.nanoTime() - startNanoTime) * 1e-9);

        if (elapsed >= demuxer.durationSec) {
            stopAndRelease();
            return;
        }

        // Find sample matching elapsed time (60 fps constant frame rate -> fast O(1) estimate + clamp)
        int targetIdx = (int) Math.floor(elapsed * 60.0);
        targetIdx = Math.max(0, Math.min(demuxer.videoSamples.size() - 1, targetIdx));
        while (targetIdx + 1 < demuxer.videoSamples.size()
                && demuxer.videoSamples.get(targetIdx + 1).ptsSec() <= elapsed) {
            targetIdx++;
        }

        if (!decoder.decodeUpToSample(targetIdx)) {
            stopAndRelease();
            return;
        }
        decoder.recordPresentFrame(gfxCmd, arena, swapchainImage, winW, winH);
    }

    public synchronized void stopAndRelease() {
        playing = false;
        finished = true;
        if (audioPlayer != null) {
            try {
                audioPlayer.close();
            } catch (Throwable ignored) {
            }
            audioPlayer = null;
        }
        if (decoder != null) {
            try {
                decoder.close();
            } catch (Throwable ignored) {
            }
            decoder = null;
        }
        demuxer = null;
    }
}
