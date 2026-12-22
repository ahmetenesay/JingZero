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
    private final Map<Integer, MotorCapabilities> cachedCapsByIndex = new ConcurrentHashMap<>();
    private volatile boolean sdlReady = false;
    private volatile long rumbleStopDeadlineNs = 0L;
    private volatile boolean rumbleActive = false;
    private volatile int activeRumbleSlot = -1;

    @Override
    public boolean isSupported() {
        return JZInputConfig.getInstance().isSdl3ApiSelected() && ensureInitialized();
    }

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
    public String getBackendLabel() {
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isSdl3ApiSelected()) {
            return "GLFW 3.4 (Rumble Disabled)";
        }
        if (!ensureInitialized()) {
            return "SDL3 Native Unavailable";
        }
        MotorCapabilities caps = getMotorCapabilities(Math.max(0, GlfwGamepadManager.getInstance().getActiveSlot()));
        if (caps.motorCount() == 4) {
            return "SDL3 4-Motor (Grip + Triggers)";
        }
        if (caps.motorCount() == 2) {
            return "SDL3 2-Motor (4->2 Downmix)";
        }
        return "SDL3 Full Haptics";
    }

    @Override
    public int getMotorCount(int slot) {
        return getMotorCapabilities(slot).motorCount();
    }

    @Override
    public boolean hasTriggerRumble(int slot) {
        return getMotorCapabilities(slot).triggerRumble();
    }

    public synchronized MotorCapabilities getMotorCapabilities(int slot) {
        if (!JZInputConfig.getInstance().isSdl3ApiSelected() || !ensureInitialized()) {
            return MotorCapabilities.NONE;
        }
        int idx = Math.max(0, slot);
        MotorCapabilities cached = cachedCapsByIndex.get(idx);
        if (cached != null && openPadsByIndex.containsKey(idx)) {
            return cached;
        }
        try {
            SDL3.SDL_UpdateGamepads();
            MemorySegment pad = resolveGamepadForSlot(idx);
            if (pad == null || pad.equals(MemorySegment.NULL)) {
                return MotorCapabilities.NONE;
            }
            int props = SDL3.SDL_GetGamepadProperties(pad);
            boolean hasBody = props != 0 && SDL3.SDL_GetBooleanProperty(props, SDL3.SDL_PROP_GAMEPAD_CAP_RUMBLE_BOOLEAN(), false);
            boolean hasTrig = props != 0 && SDL3.SDL_GetBooleanProperty(props, SDL3.SDL_PROP_GAMEPAD_CAP_TRIGGER_RUMBLE_BOOLEAN(), false);
            int count = (hasBody ? 2 : 0) + (hasTrig ? 2 : 0);
            MotorCapabilities caps = new MotorCapabilities(hasBody, hasTrig, count);
            cachedCapsByIndex.put(idx, caps);
            return caps;
        } catch (Throwable ignored) {
            return MotorCapabilities.NONE;
        }
    }

    @Override
    public synchronized void triggerRumble(int slot, float lowFreqMotor, float highFreqMotor, int durationMs) {
        triggerStereoRumble(slot, lowFreqMotor, highFreqMotor, (lowFreqMotor + highFreqMotor) * 0.35f, 0.0f, 1.0f, durationMs);
    }

    private static String readSdlString(MemorySegment ptr) {
        if (ptr == null || ptr.equals(MemorySegment.NULL) || ptr.address() == 0L) {
            return null;
        }
        try {
            String s = ptr.reinterpret(1024L).getString(0L);
            return (s != null && !s.isBlank()) ? s.trim() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Drives Xbox Impulse Trigger / DualSense trigger rumble motors via {@code SDL_RumbleGamepadTriggers}.
     */
    public synchronized void triggerImpulseTriggers(int slot, float leftTrigger, float rightTrigger, int durationMs) {
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isSdl3ApiSelected() || !cfg.hapticsEnabled || !cfg.impulseTriggersEnabled || durationMs <= 0) {
            return;
        }
        if (!ensureInitialized()) return;

        float intensity = Math.max(0f, Math.min(1f, cfg.hapticIntensity));
        short leftU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(Math.max(0f, Math.min(1f, leftTrigger)) * intensity * 65535.0f)));
        short rightU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(Math.max(0f, Math.min(1f, rightTrigger)) * intensity * 65535.0f)));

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

    @Override
    public synchronized void triggerStereoRumble(
            int slot,
            float lowFreqMotor,
            float highFreqMotor,
            float triggerBase,
            float lrBalance,
            float eventScale,
            int durationMs
    ) {
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isSdl3ApiSelected() || !cfg.hapticsEnabled || durationMs <= 0 || eventScale <= 0.001f) {
            return;
        }
        if (!ensureInitialized()) {
            return;
        }

        float master = Math.max(0f, Math.min(1f, cfg.hapticIntensity)) * Math.max(0f, Math.min(1f, eventScale));
        if (master <= 0.001f) {
            return;
        }

        float bal = Math.max(-1.0f, Math.min(1.0f, lrBalance));
        float leftGain = JZInputConfig.computeLeftGain(bal);
        float rightGain = JZInputConfig.computeRightGain(bal);
        float lowBase = Math.max(0f, Math.min(1f, lowFreqMotor));
        float highBase = Math.max(0f, Math.min(1f, highFreqMotor));
        float peakEnergy = Math.max(lowBase, highBase);

        float panLow = (lowBase + (peakEnergy - lowBase) * Math.max(0f, -bal)) * leftGain;
        float panHigh = (highBase + (peakEnergy - highBase) * Math.max(0f, bal)) * rightGain;

        try {
            SDL3.SDL_UpdateGamepads();
            MemorySegment pad = resolveGamepadForSlot(slot);
            if (pad == null || pad.equals(MemorySegment.NULL)) {
                return;
            }
            MotorCapabilities caps = getMotorCapabilities(slot);
            boolean sendTriggers = cfg.impulseTriggersEnabled && triggerBase > 0.001f && caps.triggerRumble();

            // Automatic 4->2 motor downmix for dual-motor pads (e.g. MSI Force GC300 Wireless):
            // fold trigger accent energy into grip motors so subtle bow/mining cues remain tactile.
            if (!caps.triggerRumble() && triggerBase > 0.001f) {
                float trigAccent = Math.max(0f, Math.min(1f, triggerBase));
                panLow = Math.min(1.0f, Math.max(panLow, trigAccent * 0.72f * leftGain));
                panHigh = Math.min(1.0f, Math.max(panHigh, trigAccent * 0.88f * rightGain));
            }

            int clampedDurationMs = Math.max(20, Math.min(450, durationMs));
            short lowU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(panLow * master * 65535.0f)));
            short highU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(panHigh * master * 65535.0f)));
            SDL3.SDL_RumbleGamepad(pad, lowU16, highU16, clampedDurationMs);

            if (sendTriggers) {
                float trig = Math.max(0f, Math.min(1f, triggerBase)) * master;
                short ltU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(trig * leftGain * 65535.0f)));
                short rtU16 = (short) Math.max(0, Math.min(0xFFFF, Math.round(trig * rightGain * 65535.0f)));
                SDL3.SDL_RumbleGamepadTriggers(pad, ltU16, rtU16, clampedDurationMs);
            }
            this.activeRumbleSlot = slot;
            this.rumbleActive = (lowU16 != 0 || highU16 != 0 || sendTriggers);
            this.rumbleStopDeadlineNs = System.nanoTime() + (long) clampedDurationMs * 1_000_000L;
        } catch (Throwable t) {
            LOGGER.debug("[Sdl3HapticBackend] SDL_RumbleGamepad skipped: {}", t.getMessage());
        }
    }

    public synchronized void stopAllRumble() {
        this.rumbleActive = false;
        this.rumbleStopDeadlineNs = 0L;
        if (!sdlReady) return;
        try {
            for (MemorySegment pad : openPadsByIndex.values()) {
                if (pad != null && !pad.equals(MemorySegment.NULL)) {
                    try {
                        SDL3.SDL_RumbleGamepad(pad, (short) 0, (short) 0, 0);
                        SDL3.SDL_RumbleGamepadTriggers(pad, (short) 0, (short) 0, 0);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Explicit stop watchdog: some XInput/BLE/3rd-party Windows drivers ignore durationMs and latch rumble forever
     * until a zero-amplitude stop packet is explicitly transmitted.
     */
    public void tickStopWatchdog() {
        if (!rumbleActive) return;
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isRumbleEffectiveEnabled()
                || !GlfwGamepadManager.getInstance().isGamepadDrivingInput()
                || System.nanoTime() >= rumbleStopDeadlineNs) {
            stopAllRumble();
        }
    }

    public synchronized void shutdown() {
        stopAllRumble();
        for (MemorySegment pad : openPadsByIndex.values()) {
            if (pad != null && !pad.equals(MemorySegment.NULL)) {
                try {
                    SDL3.SDL_CloseGamepad(pad);
                } catch (Throwable ignored) {
                }
            }
        }
        openPadsByIndex.clear();
        cachedCapsByIndex.clear();
        if (sdlReady) {
            try {
                SDL3.SDL_QuitSubSystem(SDL3.SDL_INIT_GAMEPAD() | SDL3.SDL_INIT_HAPTIC());
            } catch (Throwable ignored) {
            }
            sdlReady = false;
        }
    }

    public synchronized java.util.List<SdlControllerInfo> listSdl3Controllers() {
        java.util.List<SdlControllerInfo> result = new java.util.ArrayList<>();
        if (!ensureInitialized()) {
            return result;
        }
        try (Arena arena = Arena.ofConfined()) {
            SDL3.SDL_UpdateGamepads();
            MemorySegment pCount = arena.allocate(ValueLayout.JAVA_INT);
            pCount.set(ValueLayout.JAVA_INT, 0L, 0);
            MemorySegment idsPtr = SDL3.SDL_GetGamepads(pCount);
            int count = pCount.get(ValueLayout.JAVA_INT, 0L);
            if (idsPtr != null && !idsPtr.equals(MemorySegment.NULL) && count > 0) {
                try {
                    MemorySegment idsSeg = idsPtr.reinterpret((long) count * ValueLayout.JAVA_INT.byteSize());
                    for (int i = 0; i < count; i++) {
                        int instanceId = idsSeg.getAtIndex(ValueLayout.JAVA_INT, i);
                        String name = readSdlString(SDL3.SDL_GetGamepadNameForID(instanceId));
                        if (name == null) {
                            name = readSdlString(SDL3.SDL_GetJoystickNameForID(instanceId));
                        }
                        if (name == null) {
                            MemorySegment pad = resolveGamepadForSlot(i);
                            if (pad != null && !pad.equals(MemorySegment.NULL)) {
                                name = readSdlString(SDL3.SDL_GetGamepadName(pad));
                            }
                        }
                        result.add(new SdlControllerInfo(i, instanceId,
                                name != null ? name : ("SDL3 Gamepad #" + (i + 1)), true));
                    }
                } finally {
                    SDL3.SDL_free(idsPtr);
                }
                return result;
            }
            if (idsPtr != null && !idsPtr.equals(MemorySegment.NULL)) {
                SDL3.SDL_free(idsPtr);
            }

            // Fallback to raw SDL3 joysticks (unmapped HID/Bluetooth pads)
            pCount.set(ValueLayout.JAVA_INT, 0L, 0);
            MemorySegment joyPtr = SDL3.SDL_GetJoysticks(pCount);
            int joyCount = pCount.get(ValueLayout.JAVA_INT, 0L);
            if (joyPtr != null && !joyPtr.equals(MemorySegment.NULL)) {
                try {
                    if (joyCount > 0) {
                        MemorySegment jSeg = joyPtr.reinterpret((long) joyCount * ValueLayout.JAVA_INT.byteSize());
                        for (int i = 0; i < joyCount; i++) {
                            int instanceId = jSeg.getAtIndex(ValueLayout.JAVA_INT, i);
                            String name = readSdlString(SDL3.SDL_GetJoystickNameForID(instanceId));
                            result.add(new SdlControllerInfo(i, instanceId,
                                    name != null ? name : ("SDL3 Joystick #" + (i + 1)), false));
                        }
                    }
                } finally {
                    SDL3.SDL_free(joyPtr);
                }
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    public synchronized String getControllerName(int slot) {
        java.util.List<SdlControllerInfo> list = listSdl3Controllers();
        if (list.isEmpty()) return null;
        int idx = Math.max(0, slot);
        if (idx < list.size()) {
            return list.get(idx).name();
        }
        return list.get(0).name();
    }

    public synchronized boolean pollGamepadState(int slot, byte[] outButtons15, float[] outAxes6) {
        if (!ensureInitialized()) return false;
        try {
            SDL3.SDL_UpdateGamepads();
            MemorySegment pad = resolveGamepadForSlot(slot);
            if (pad == null || pad.equals(MemorySegment.NULL)) {
                return false;
            }
            if (outButtons15 != null && outButtons15.length >= 15) {
                outButtons15[0] = (byte) (SDL3.SDL_GetGamepadButton(pad, 0) ? 1 : 0);  // A (SOUTH)
                outButtons15[1] = (byte) (SDL3.SDL_GetGamepadButton(pad, 1) ? 1 : 0);  // B (EAST)
                outButtons15[2] = (byte) (SDL3.SDL_GetGamepadButton(pad, 2) ? 1 : 0);  // X (WEST)
                outButtons15[3] = (byte) (SDL3.SDL_GetGamepadButton(pad, 3) ? 1 : 0);  // Y (NORTH)
                outButtons15[4] = (byte) (SDL3.SDL_GetGamepadButton(pad, 9) ? 1 : 0);  // LB (LEFT_SHOULDER)
                outButtons15[5] = (byte) (SDL3.SDL_GetGamepadButton(pad, 10) ? 1 : 0); // RB (RIGHT_SHOULDER)
                outButtons15[6] = (byte) (SDL3.SDL_GetGamepadButton(pad, 4) ? 1 : 0);  // Back
                outButtons15[7] = (byte) (SDL3.SDL_GetGamepadButton(pad, 6) ? 1 : 0);  // Start
                outButtons15[8] = (byte) (SDL3.SDL_GetGamepadButton(pad, 5) ? 1 : 0);  // Guide
                outButtons15[9] = (byte) (SDL3.SDL_GetGamepadButton(pad, 7) ? 1 : 0);  // L3
                outButtons15[10] = (byte) (SDL3.SDL_GetGamepadButton(pad, 8) ? 1 : 0); // R3
                outButtons15[11] = (byte) (SDL3.SDL_GetGamepadButton(pad, 11) ? 1 : 0); // D-Pad Up
                outButtons15[12] = (byte) (SDL3.SDL_GetGamepadButton(pad, 14) ? 1 : 0); // D-Pad Right
                outButtons15[13] = (byte) (SDL3.SDL_GetGamepadButton(pad, 12) ? 1 : 0); // D-Pad Down
                outButtons15[14] = (byte) (SDL3.SDL_GetGamepadButton(pad, 13) ? 1 : 0); // D-Pad Left
            }
            if (outAxes6 != null && outAxes6.length >= 6) {
                outAxes6[0] = SDL3.SDL_GetGamepadAxis(pad, 0) / 32767.0f; // LX
                outAxes6[1] = SDL3.SDL_GetGamepadAxis(pad, 1) / 32767.0f; // LY
                outAxes6[2] = SDL3.SDL_GetGamepadAxis(pad, 2) / 32767.0f; // RX
                outAxes6[3] = SDL3.SDL_GetGamepadAxis(pad, 3) / 32767.0f; // RY
                // SDL triggers are 0..32767; map into GLFW [-1.0 .. +1.0] convention so normalizeTrigger() reads 0..1
                outAxes6[4] = (SDL3.SDL_GetGamepadAxis(pad, 4) / 32767.0f) * 2.0f - 1.0f; // LT
                outAxes6[5] = (SDL3.SDL_GetGamepadAxis(pad, 5) / 32767.0f) * 2.0f - 1.0f; // RT
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private MemorySegment resolveGamepadForSlot(int slot) {
        int idx = Math.max(0, slot);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pCount = arena.allocate(ValueLayout.JAVA_INT);
            pCount.set(ValueLayout.JAVA_INT, 0L, 0);
            MemorySegment idsPtr = SDL3.SDL_GetGamepads(pCount);
            int count = pCount.get(ValueLayout.JAVA_INT, 0L);
            if (idsPtr == null || idsPtr.equals(MemorySegment.NULL)) {
                return MemorySegment.NULL;
            }
            try {
                if (count <= 0) {
                    openPadsByIndex.clear();
                    cachedCapsByIndex.clear();
                    return MemorySegment.NULL;
                }
                int targetIdx = Math.min(idx, count - 1);
                MemorySegment cached = openPadsByIndex.get(targetIdx);
                if (cached != null && !cached.equals(MemorySegment.NULL)) {
                    return cached;
                }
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

    public record SdlControllerInfo(int slot, int instanceId, String name, boolean mappedGamepad) {
    }

    public record MotorCapabilities(boolean bodyRumble, boolean triggerRumble, int motorCount) {
        public static final MotorCapabilities NONE = new MotorCapabilities(false, false, 0);
    }
}
