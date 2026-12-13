package net.chiretallyn.jing_zero.input;

import net.chiretallyn.sdl.SDL3;
import net.chiretallyn.sdl.SdlLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>Sdl3HapticBackend</h1>
 * Native Panama SDL3 Gamepad Rumble &amp; Trigger Haptics Backend plugged into {@link GlfwGamepadManager}.
 * <p>
 * Initializes ONLY {@code SDL_INIT_GAMEPAD | SDL_INIT_HAPTIC} (never {@code SDL_INIT_VIDEO}) so SDL3
 * coexists cleanly alongside GLFW 3.4 Vulkan windowing with zero window/event-loop conflict.
 * Drives both dual-motor body rumble ({@code SDL_RumbleGamepad}) and impulse trigger rumble
 * ({@code SDL_RumbleGamepadTriggers}).
 */
public final class Sdl3HapticBackend implements GlfwGamepadManager.HapticBackend {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SDL3Haptics");
    private static final Sdl3HapticBackend INSTANCE = new Sdl3HapticBackend();

    private final AtomicBoolean initAttempted = new AtomicBoolean(false);
    private final Map<Integer, MemorySegment> openPadsByIndex = new ConcurrentHashMap<>();
    private volatile boolean sdlReady = false;

    private Sdl3HapticBackend() {
    }

    public static Sdl3HapticBackend getInstance() {
        return INSTANCE;
    }

    public synchronized boolean ensureInitialized() {
        if (sdlReady) return true;
        if (!initAttempted.compareAndSet(false, true)) return sdlReady;
        try {
            if (!SdlLoader.isAvailable()) {
                return false;
            }
            int flags = SDL3.SDL_INIT_GAMEPAD() | SDL3.SDL_INIT_HAPTIC();
            boolean ok = SDL3.SDL_InitSubSystem(flags);
            if (!ok) {
                // Fallback to gamepad-only subsystem (SDL_RumbleGamepad works via gamepad subsystem even without standalone haptic)
                ok = SDL3.SDL_InitSubSystem(SDL3.SDL_INIT_GAMEPAD());
            }
            if (ok) {
                sdlReady = true;
                Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "JingZero-SDL3HapticShutdown"));
                LOGGER.info("[Sdl3HapticBackend] SDL3 Gamepad/Haptic Rumble subsystem armed (coexisting cleanly with GLFW 3.4).");
            }
        } catch (Throwable t) {
            LOGGER.warn("[Sdl3HapticBackend] SDL3 haptic init unavailable: {}", t.getMessage());
            sdlReady = false;
        }
        return sdlReady;
    }

    @Override
    public boolean isSupported() {
        return ensureInitialized();
    }

    @Override
    public String getBackendLabel() {
        return ensureInitialized() ? "SDL3 Haptics + Rumble Aktif" : "GLFW 3.4 (SDL3 Yok)";
    }

    @Override
    public synchronized void triggerRumble(int slot, float lowFreqMotor, float highFreqMotor, int durationMs) {
        if (!ensureInitialized() || durationMs <= 0) return;
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.hapticsEnabled) return;

        float intensity = Math.max(0f, Math.min(1f, cfg.hapticIntensity));
        short lowU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(lowFreqMotor * intensity * 65535.0f)));
        short highU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(highFreqMotor * intensity * 65535.0f)));

        try {
            SDL3.SDL_UpdateGamepads();
            MemorySegment pad = resolveGamepadForSlot(slot);
            if (pad != null && !pad.equals(MemorySegment.NULL)) {
                SDL3.SDL_RumbleGamepad(pad, lowU16, highU16, durationMs);
            }
        } catch (Throwable t) {
            LOGGER.debug("[Sdl3HapticBackend] SDL_RumbleGamepad skipped: {}", t.getMessage());
        }
    }

    /**
     * Drives Xbox Impulse Trigger / DualSense trigger rumble motors via {@code SDL_RumbleGamepadTriggers}.
     */
    public synchronized void triggerImpulseTriggers(int slot, float leftTrigger, float rightTrigger, int durationMs) {
        if (!ensureInitialized() || durationMs <= 0) return;
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.hapticsEnabled) return;

        float intensity = Math.max(0f, Math.min(1f, cfg.hapticIntensity));
        short leftU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(leftTrigger * intensity * 65535.0f)));
        short rightU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(rightTrigger * intensity * 65535.0f)));

        try {
            SDL3.SDL_UpdateGamepads();
            MemorySegment pad = resolveGamepadForSlot(slot);
            if (pad != null && !pad.equals(MemorySegment.NULL)) {
                SDL3.SDL_RumbleGamepadTriggers(pad, leftU16, rightU16, durationMs);
            }
        } catch (Throwable t) {
            LOGGER.debug("[Sdl3HapticBackend] SDL_RumbleGamepadTriggers skipped: {}", t.getMessage());
        }
    }

    private MemorySegment resolveGamepadForSlot(int slot) {
        int idx = Math.max(0, slot);
        MemorySegment cached = openPadsByIndex.get(idx);
        if (cached != null && !cached.equals(MemorySegment.NULL)) {
            return cached;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pCount = arena.allocate(ValueLayout.JAVA_INT);
            pCount.set(ValueLayout.JAVA_INT, 0L, 0);
            MemorySegment idsPtr = SDL3.SDL_GetGamepads(pCount);
            int count = pCount.get(ValueLayout.JAVA_INT, 0L);
            if (idsPtr == null || idsPtr.equals(MemorySegment.NULL)) {
                return MemorySegment.NULL;
            }
            try {
                if (count <= 0) return MemorySegment.NULL;
                int targetIdx = Math.min(idx, count - 1);
                MemorySegment idsSeg = idsPtr.reinterpret((long) count * ValueLayout.JAVA_INT.byteSize());
                int instanceId = idsSeg.getAtIndex(ValueLayout.JAVA_INT, targetIdx);
                MemorySegment pad = SDL3.SDL_OpenGamepad(instanceId);
                if (pad != null && !pad.equals(MemorySegment.NULL)) {
                    openPadsByIndex.put(idx, pad);
                    return pad;
                }
            } finally {
                SDL3.SDL_free(idsPtr);
            }
        } catch (Throwable ignored) {
        }
        return MemorySegment.NULL;
    }

    public synchronized void shutdown() {
        for (MemorySegment pad : openPadsByIndex.values()) {
            if (pad != null && !pad.equals(MemorySegment.NULL)) {
                try {
                    SDL3.SDL_CloseGamepad(pad);
                } catch (Throwable ignored) {
                }
            }
        }
        openPadsByIndex.clear();
        if (sdlReady) {
            try {
                SDL3.SDL_QuitSubSystem(SDL3.SDL_INIT_GAMEPAD() | SDL3.SDL_INIT_HAPTIC());
            } catch (Throwable ignored) {
            }
            sdlReady = false;
        }
    }
}
