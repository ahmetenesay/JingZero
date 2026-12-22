package net.chiretallyn.jing_zero.input;

import com.mojang.blaze3d.platform.InputConstants;
import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.jing_zero.input.JZInputConfig.GamepadAction;
import net.chiretallyn.jing_zero.input.JZInputConfig.GamepadBinding;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>GlfwGamepadManager</h1>
 * 100% Native Panama GLFW 3.4 Gamepad &amp; Joystick Input Subsystem (Zero LWJGL).
 * <p>
 * Covers EVERY gamepad/joystick capability exposed by GLFW 3.4:
 * <ul>
 *   <li>Hot-plug connection callback ({@code glfwSetJoystickCallback}) across all 16 {@code GLFW_JOYSTICK_1..16} slots</li>
 *   <li>Standardized 15-button / 6-axis polling via zero-allocation {@code glfwGetGamepadState}</li>
 *   <li>Raw joystick fallback ({@code glfwGetJoystickAxes}, {@code glfwGetJoystickButtons}, {@code glfwGetJoystickHats})
 *       for generic/unmapped controllers</li>
 *   <li>Optional {@code config/gamecontrollerdb.txt} SDL mapping upload via {@code glfwUpdateGamepadMappings}</li>
 *   <li>Radial deadzone, nonlinear look response curve, trigger thresholds, live button/trigger capture for Controls menu rebinding,
 *       and real-time Minecraft gameplay + GUI cursor driving</li>
 *   <li>Future-ready {@link HapticBackend} extension point cleanly reporting GLFW's lack of rumble until SDL is integrated</li>
 * </ul>
 */
public final class GlfwGamepadManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Gamepad");
    private static final GlfwGamepadManager INSTANCE = new GlfwGamepadManager();
    private static final Path CUSTOM_DB_PATH = Path.of("config", "gamecontrollerdb.txt");
    private static final HapticBackend NOOP_GLFW_HAPTICS = new HapticBackend() {
        @Override
        public boolean isSupported() {
            return false;
        }

        @Override
        public String getBackendLabel() {
            return "GLFW 3.4 (Titreşim: SDL Bekleniyor)";
        }

        @Override
        public void triggerRumble(int slot, float lowFreqMotor, float highFreqMotor, int durationMs) {
            // GLFW 3.4 has no haptic/rumble API; SDL backend will plug in here later.
        }
    };
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final byte[] buttons = new byte[15];
    private final byte[] prevGuiButtons = new byte[15];
    private boolean prevGuiLt = false;
    private boolean prevGuiRt = false;
    private float dpadRepeatTimerSec = 0.0f;
    private final float[] axes = new float[6];
    private final EnumMap<GamepadAction, Boolean> prevActionState = new EnumMap<>(GamepadAction.class);
    private final EnumMap<GamepadAction, Boolean> currActionState = new EnumMap<>(GamepadAction.class);
    private final byte[] captureBaselineButtons = new byte[15];
    private final float[] captureBaselineAxes = new float[6];
    private volatile HapticBackend hapticBackend = NOOP_GLFW_HAPTICS;
    // Track whether gamepad currently owns movement/held keys so keyboard isn't overwritten when idle
    private boolean gpHeldForward = false;
    private boolean gpHeldBack = false;
    private boolean gpHeldLeft = false;
    private boolean gpHeldRight = false;
    private boolean gpHeldJump = false;
    private boolean gpHeldSneak = false;
    private boolean gpHeldSprint = false;
    private boolean gpHeldAttack = false;
    private boolean gpHeldUse = false;
    private boolean gpHeldPlayerList = false;

    private int activeSlot = -1;
    private String activeName = "Bağlı Kumanda Yok";
    private String activeGuid = "";
    private boolean activeMappedGamepad = false;
    private long lastPollTimeNs = 0L;

    // Live capture state for JZGamepadControlsScreen rebinding
    private volatile boolean captureModeActive = false;
    private volatile GamepadBinding capturedBinding = null;
    private volatile boolean syntheticMouseMove = false;
    private volatile double lastSyntheticMouseX = -1.0;
    private volatile double lastSyntheticMouseY = -1.0;
    private volatile long lastSyntheticMouseNs = 0L;
    private int lastAppliedCursorMode = -1;
    private float stickNavRepeatTimerSec = 0.0f;
    private int prevStickNavDx = 0;
    private int prevStickNavDy = 0;
    private GlfwGamepadManager() {
        for (GamepadAction a : GamepadAction.values()) {
            prevActionState.put(a, Boolean.FALSE);
            currActionState.put(a, Boolean.FALSE);
        }
    }

    public static GlfwGamepadManager getInstance() {
        return INSTANCE;
    }

    public void notifyPhysicalMouseInput() {
        lastInputWasGamepad = false;
    }

    public boolean isSyntheticMouseMove(double xpos, double ypos) {
        if (syntheticMouseMove) return true;
        if ((System.nanoTime() - lastSyntheticMouseNs) <= 200_000_000L) {
            return Math.abs(xpos - lastSyntheticMouseX) < 2.0 && Math.abs(ypos - lastSyntheticMouseY) < 2.0;
        }
        return false;
    }

    public void setCursorPosSynthetic(long window, double xpos, double ypos) {
        if (window == 0L) return;
        lastSyntheticMouseX = xpos;
        lastSyntheticMouseY = ypos;
        lastSyntheticMouseNs = System.nanoTime();
        syntheticMouseMove = true;
        try {
            PanamaGlfwBridge.glfwSetCursorPos(window, xpos, ypos);
        } finally {
            syntheticMouseMove = false;
        }
    }

    public void pollGuiFrameIfNeeded(Minecraft mc) {
        if (mc == null || mc.screen == null) return;
        long nowNs = System.nanoTime();
        if (lastPollTimeNs == 0L || (nowNs - lastPollTimeNs) >= 4_000_000L) {
            pollFrame(mc);
        }
    }

    /**
     * Applies radial deadzone and nonlinear power response curve to a 2D analog stick vector.
     * Exposed {@code public static} for deterministic unit testing.
     */
    public static float[] applyRadialDeadzoneAndCurve(float rawX, float rawY, float deadzone, float exponent) {
        float dz = Math.max(0.01f, Math.min(0.85f, deadzone));
        float exp = Math.max(1.0f, Math.min(4.0f, exponent));
        float mag = (float) Math.sqrt((double) rawX * rawX + (double) rawY * rawY);
        if (!Float.isFinite(mag) || mag <= dz) {
            return new float[]{0f, 0f};
        }
        float clampedMag = Math.min(1.0f, mag);
        float normalized = (clampedMag - dz) / (1.0f - dz);
        float curved = (float) Math.pow(normalized, exp);
        float scale = curved / mag;
        return new float[]{rawX * scale, rawY * scale};
    }

    /**
     * Normalizes GLFW trigger axis range {@code [-1.0, +1.0]} into {@code [0.0, 1.0]}.
     */
    public static float normalizeTrigger(float rawAxis) {
        if (!Float.isFinite(rawAxis)) return 0f;
        return Math.max(0f, Math.min(1f, (rawAxis + 1.0f) * 0.5f));
    }

    private static boolean applyHeldKey(KeyMapping mapping, boolean active, boolean wasHeldByGamepad) {
        if (mapping == null) return false;
        if (active) {
            KeyMapping.set(mapping.getKey(), true);
            return true;
        }
        if (wasHeldByGamepad) {
            KeyMapping.set(mapping.getKey(), false);
        }
        return false;
    }

    public static String getGlfwPlatformName() {
        try {
            int p = PanamaGlfwBridge.glfwGetPlatform();
            if (p == GLFW.GLFW_PLATFORM_WIN32()) return "Win32";
            if (p == GLFW.GLFW_PLATFORM_COCOA()) return "macOS Cocoa";
            if (p == GLFW.GLFW_PLATFORM_WAYLAND()) return "Linux Wayland";
            if (p == GLFW.GLFW_PLATFORM_X11()) return "Linux X11";
            return "GLFW(" + p + ")";
        } catch (Throwable t) {
            return "Headless";
        }
    }

    public void registerHapticBackend(HapticBackend backend) {
        this.hapticBackend = (backend != null) ? backend : NOOP_GLFW_HAPTICS;
    }

    public HapticBackend getHapticBackend() {
        return hapticBackend;
    }

    public boolean isHapticsSupported() {
        return JZInputConfig.getInstance().isSdl3ApiSelected() && hapticBackend.isSupported();
    }

    public String getHapticStatusLabel() {
        if (!JZInputConfig.getInstance().isSdl3ApiSelected()) {
            return "GLFW 3.4 (Rumble Locked)";
        }
        return hapticBackend.getBackendLabel();
    }

    private volatile boolean lastInputWasGamepad = false;

    public void notifyKeyboardMouseActivity() {
        if (lastInputWasGamepad) {
            lastInputWasGamepad = false;
            Sdl3HapticBackend.getInstance().stopAllRumble();
        }
    }

    public boolean isGamepadDrivingInput() {
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isGamepadActive() || activeSlot < 0) {
            return false;
        }
        if (cfg.inputDeviceMode == JZInputConfig.InputDeviceMode.GAMEPAD) {
            return true;
        }
        return lastInputWasGamepad;
    }

    public boolean isGamepadHoldingMovementOrCombat() {
        return gpHeldForward || gpHeldBack || gpHeldLeft || gpHeldRight
                || gpHeldAttack || gpHeldUse || gpHeldJump || gpHeldSneak;
    }

    public void triggerRumble(float lowFreq, float highFreq, int durationMs) {
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isRumbleEffectiveEnabled() || !isGamepadDrivingInput() || !hapticBackend.isSupported()) {
            Sdl3HapticBackend.getInstance().stopAllRumble();
            return;
        }
        int targetSlot = activeSlot >= 0 ? activeSlot : 0;
        if (activeSlot >= 0) {
            hapticBackend.triggerRumble(targetSlot,
                    Math.max(0f, Math.min(1f, lowFreq)),
                    Math.max(0f, Math.min(1f, highFreq)),
                    Math.max(0, durationMs));
        }
    }

    public void triggerHapticEvent(JZInputConfig.HapticEvent event, float strengthScale, int durationMs) {
        triggerHapticEventWithPan(event, strengthScale, Float.NaN, durationMs);
    }

    public void triggerHapticEventWithPan(JZInputConfig.HapticEvent event, float strengthScale, float panOverride, int durationMs) {
        if (event == null) return;
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isRumbleEffectiveEnabled() || !isGamepadDrivingInput() || !hapticBackend.isSupported()) {
            Sdl3HapticBackend.getInstance().stopAllRumble();
            return;
        }
        float evIntensity = cfg.getEventIntensity(event);
        if (evIntensity <= 0.001f) {
            return;
        }
        int targetSlot = activeSlot >= 0 ? activeSlot : -1;
        if (targetSlot < 0) {
            return;
        }
        float balance = Float.isFinite(panOverride)
                ? Math.max(-1.0f, Math.min(1.0f, panOverride))
                : cfg.getEventBalance(event);
        float combinedScale = evIntensity * Math.max(0f, Math.min(1.5f, strengthScale));
        hapticBackend.triggerStereoRumble(
                targetSlot,
                event.baseLowFreq,
                event.baseHighFreq,
                event.baseTrigger,
                balance,
                combinedScale,
                durationMs > 0 ? durationMs : event.defaultDurationMs
        );
    }

    public int getActiveMotorCount() {
        return isHapticsSupported() ? hapticBackend.getMotorCount(Math.max(0, activeSlot)) : 0;
    }

    public boolean hasActiveTriggerRumble() {
        return isHapticsSupported() && hapticBackend.hasTriggerRumble(Math.max(0, activeSlot));
    }

    public void testHapticEvent(JZInputConfig.HapticEvent event) {
        if (event == null) return;
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (!cfg.isSdl3ApiSelected() || !cfg.hapticsEnabled || !hapticBackend.isSupported()) {
            return;
        }
        float evIntensity = cfg.getEventIntensity(event);
        if (evIntensity <= 0.001f) {
            return;
        }
        int targetSlot = activeSlot >= 0 ? activeSlot : 0;
        hapticBackend.triggerStereoRumble(
                targetSlot,
                event.baseLowFreq,
                event.baseHighFreq,
                event.baseTrigger,
                cfg.getEventBalance(event),
                Math.max(0.25f, evIntensity),
                Math.max(120, event.defaultDurationMs)
        );
    }

    /**
     * Initializes hot-plug joystick callback and loads optional custom SDL {@code gamecontrollerdb.txt}
     * via native Panama {@link PanamaGlfwBridge#glfwUpdateGamepadMappings(String)}.
     */
    public void ensureInitialized() {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        try {
            if (Files.isRegularFile(CUSTOM_DB_PATH)) {
                String db = Files.readString(CUSTOM_DB_PATH, StandardCharsets.UTF_8);
                if (PanamaGlfwBridge.glfwUpdateGamepadMappings(db)) {
                    LOGGER.info("[GlfwGamepadManager] Loaded custom SDL gamepad mappings from {}", CUSTOM_DB_PATH);
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[GlfwGamepadManager] Optional custom gamepad DB skipped: {}", t.getMessage());
        }
        try {
            PanamaGlfwBridge.glfwSetJoystickCallback((jid, event) -> {
                if (event == GLFW.GLFW_CONNECTED()) {
                    boolean gp = PanamaGlfwBridge.glfwJoystickIsGamepad(jid);
                    String name = gp ? PanamaGlfwBridge.glfwGetGamepadName(jid) : PanamaGlfwBridge.glfwGetJoystickName(jid);
                    String guid = PanamaGlfwBridge.glfwGetJoystickGUID(jid);
                    LOGGER.info("[GlfwGamepadManager] Controller CONNECTED slot={} name='{}' mappedGamepad={} guid={}",
                            jid, name, gp, guid);
                } else if (event == GLFW.GLFW_DISCONNECTED()) {
                    LOGGER.info("[GlfwGamepadManager] Controller DISCONNECTED slot={}", jid);
                    if (jid == activeSlot) {
                        activeSlot = -1;
                        activeName = "Bağlı Kumanda Yok";
                        activeGuid = "";
                        activeMappedGamepad = false;
                    }
                }
            });
        } catch (Throwable t) {
            LOGGER.debug("[GlfwGamepadManager] Joystick callback registration deferred: {}", t.getMessage());
        }
        try {
            if (Sdl3HapticBackend.getInstance().ensureInitialized()) {
                this.hapticBackend = Sdl3HapticBackend.getInstance();
            }
        } catch (Throwable ignored) {
        }
        scanActiveController();
    }

    /**
     * Enumerates all currently connected GLFW and SDL3 joysticks/gamepads (slots 0..15).
     */
    public List<ConnectedController> listConnectedControllers() {
        List<ConnectedController> list = new ArrayList<>();
        List<Sdl3HapticBackend.SdlControllerInfo> sdlList = Sdl3HapticBackend.getInstance().listSdl3Controllers();
        try {
            for (int jid = 0; jid <= 15; jid++) {
                if (PanamaGlfwBridge.glfwJoystickPresent(jid)) {
                    boolean isGp = PanamaGlfwBridge.glfwJoystickIsGamepad(jid);
                    String name = isGp ? PanamaGlfwBridge.glfwGetGamepadName(jid) : null;
                    if (name == null || name.isBlank()) {
                        name = PanamaGlfwBridge.glfwGetJoystickName(jid);
                    }
                    String sdlName = (list.size() < sdlList.size()) ? sdlList.get(list.size()).name() : null;
                    // Prefer specific SDL3 hardware name if GLFW returned null/blank or generic Xbox name
                    if ((name == null || name.isBlank() || name.toLowerCase(java.util.Locale.ROOT).contains("xbox 360")) && sdlName != null) {
                        name = sdlName;
                    }
                    if (name == null || name.isBlank()) {
                        name = "Controller #" + (jid + 1);
                    }
                    String guid = PanamaGlfwBridge.glfwGetJoystickGUID(jid);
                    list.add(new ConnectedController(jid, name, guid != null ? guid : "", isGp));
                }
            }
        } catch (Throwable ignored) {
        }
        // If GLFW didn't enumerate any slots (e.g. BLE/HID pads seen only by SDL3), expose SDL3 controllers directly
        if (list.isEmpty() && !sdlList.isEmpty()) {
            for (Sdl3HapticBackend.SdlControllerInfo s : sdlList) {
                list.add(new ConnectedController(s.slot(), s.name(), "SDL3-" + s.instanceId(), s.mappedGamepad()));
            }
        }
        return list;
    }

    public int scanActiveController() {
        JZInputConfig cfg = JZInputConfig.getInstance();
        try {
            if (cfg.activeGamepadSlot >= 0 && PanamaGlfwBridge.glfwJoystickPresent(cfg.activeGamepadSlot)) {
                updateActiveSlotMeta(cfg.activeGamepadSlot);
                return activeSlot;
            }
            int fallbackRaw = -1;
            for (int jid = 0; jid <= 15; jid++) {
                if (PanamaGlfwBridge.glfwJoystickPresent(jid)) {
                    if (PanamaGlfwBridge.glfwJoystickIsGamepad(jid)) {
                        updateActiveSlotMeta(jid);
                        return activeSlot;
                    }
                    if (fallbackRaw < 0) fallbackRaw = jid;
                }
            }
            if (fallbackRaw >= 0) {
                updateActiveSlotMeta(fallbackRaw);
                return activeSlot;
            }
        } catch (Throwable ignored) {
        }
        // Fallback: check SDL3 controller list when SDL3 API is active
        if (cfg.isSdl3ApiSelected()) {
            List<Sdl3HapticBackend.SdlControllerInfo> sdlList = Sdl3HapticBackend.getInstance().listSdl3Controllers();
            if (!sdlList.isEmpty()) {
                int target = (cfg.activeGamepadSlot >= 0 && cfg.activeGamepadSlot < sdlList.size())
                        ? cfg.activeGamepadSlot : 0;
                Sdl3HapticBackend.SdlControllerInfo info = sdlList.get(target);
                this.activeSlot = info.slot();
                this.activeMappedGamepad = info.mappedGamepad();
                this.activeName = info.name();
                this.activeGuid = "SDL3-" + info.instanceId();
                return this.activeSlot;
            }
        }
        activeSlot = -1;
        activeName = "Bağlı Kumanda Yok";
        activeGuid = "";
        activeMappedGamepad = false;
        return -1;
    }

    private void updateActiveSlotMeta(int jid) {
        this.activeSlot = jid;
        this.activeMappedGamepad = PanamaGlfwBridge.glfwJoystickIsGamepad(jid);
        String n = this.activeMappedGamepad ? PanamaGlfwBridge.glfwGetGamepadName(jid) : null;
        if (n == null || n.isBlank()) {
            n = PanamaGlfwBridge.glfwGetJoystickName(jid);
        }
        if (n == null || n.isBlank() || n.toLowerCase(java.util.Locale.ROOT).contains("xbox 360")) {
            String sdlName = Sdl3HapticBackend.getInstance().getControllerName(jid);
            if (sdlName != null && !sdlName.isBlank()) {
                n = sdlName;
            }
        }
        this.activeName = (n != null && !n.isBlank()) ? n : ("Controller #" + (jid + 1));
        String g = PanamaGlfwBridge.glfwGetJoystickGUID(jid);
        this.activeGuid = (g != null) ? g : "";
    }

    public int getActiveSlot() {
        return activeSlot;
    }

    public String getActiveControllerName() {
        return activeName;
    }

    public String getActiveControllerGuid() {
        return activeGuid;
    }

    public boolean isControllerConnected() {
        return activeSlot >= 0;
    }

    public boolean isActiveMappedGamepad() {
        return activeMappedGamepad;
    }

    /**
     * Begins listening for the next pressed gamepad button or trigger for Controls screen rebinding.
     */
    public void beginCaptureBinding() {
        ensureInitialized();
        capturedBinding = null;
        if (pollHardwareState()) {
            System.arraycopy(buttons, 0, captureBaselineButtons, 0, 15);
            System.arraycopy(axes, 0, captureBaselineAxes, 0, 6);
        } else {
            Arrays.fill(captureBaselineButtons, (byte) 0);
            Arrays.fill(captureBaselineAxes, 0f);
            captureBaselineAxes[4] = -1f;
            captureBaselineAxes[5] = -1f;
        }
        captureModeActive = true;
    }

    public void cancelCaptureBinding() {
        captureModeActive = false;
        capturedBinding = null;
    }

    public boolean isCapturingBinding() {
        return captureModeActive;
    }

    public GamepadBinding pollCapturedBinding() {
        if (!captureModeActive) return null;
        if (!pollHardwareState()) return null;

        // Detect rising edge on any of the 15 standard buttons
        for (int b = 0; b < 15; b++) {
            if (buttons[b] != 0 && captureBaselineButtons[b] == 0) {
                capturedBinding = GamepadBinding.fromButtonIndex(b);
                captureModeActive = false;
                return capturedBinding;
            }
        }
        // Detect rising edge on L2/R2 triggers (-1..+1 -> normalized > 0.55)
        float lt = normalizeTrigger(axes[4]);
        float prevLt = normalizeTrigger(captureBaselineAxes[4]);
        if (lt > 0.55f && prevLt <= 0.45f) {
            capturedBinding = GamepadBinding.AXIS_LT;
            captureModeActive = false;
            return capturedBinding;
        }
        float rt = normalizeTrigger(axes[5]);
        float prevRt = normalizeTrigger(captureBaselineAxes[5]);
        if (rt > 0.55f && prevRt <= 0.45f) {
            capturedBinding = GamepadBinding.AXIS_RT;
            captureModeActive = false;
            return capturedBinding;
        }
        return null;
    }

    private boolean pollHardwareState() {
        JZInputConfig cfg = JZInputConfig.getInstance();
        if (activeSlot < 0 || (!PanamaGlfwBridge.glfwJoystickPresent(activeSlot) && !cfg.isSdl3ApiSelected())) {
            if (scanActiveController() < 0) {
                Arrays.fill(buttons, (byte) 0);
                Arrays.fill(axes, 0f);
                axes[4] = -1f;
                axes[5] = -1f;
                return false;
            }
        }
        // When SDL3 Input API is selected, try SDL3 native controller polling first (supports wireless/BLE/custom PID/VID & exact device names)
        if (cfg.isSdl3ApiSelected() && Sdl3HapticBackend.getInstance().pollGamepadState(Math.max(0, activeSlot), buttons, axes)) {
            if (activeSlot < 0) {
                scanActiveController();
            }
            return true;
        }
        if (activeSlot < 0 || !PanamaGlfwBridge.glfwJoystickPresent(activeSlot)) {
            if (scanActiveController() < 0 || !PanamaGlfwBridge.glfwJoystickPresent(activeSlot)) {
                return false;
            }
        }
        if (activeMappedGamepad && PanamaGlfwBridge.glfwGetGamepadState(activeSlot, buttons, axes)) {
            return true;
        }
        // Raw joystick fallback for unmapped USB/Bluetooth joysticks
        Arrays.fill(buttons, (byte) 0);
        Arrays.fill(axes, 0f);
        axes[4] = -1f;
        axes[5] = -1f;
        byte[] rawBtn = PanamaGlfwBridge.glfwGetJoystickButtons(activeSlot);
        System.arraycopy(rawBtn, 0, buttons, 0, Math.min(11, rawBtn.length));
        byte[] hats = PanamaGlfwBridge.glfwGetJoystickHats(activeSlot);
        if (hats.length > 0) {
            int h = hats[0] & 0xFF;
            buttons[11] = (byte) ((h & 1) != 0 ? 1 : 0); // Up
            buttons[12] = (byte) ((h & 2) != 0 ? 1 : 0); // Right
            buttons[13] = (byte) ((h & 4) != 0 ? 1 : 0); // Down
            buttons[14] = (byte) ((h & 8) != 0 ? 1 : 0); // Left
        }
        float[] rawAxes = PanamaGlfwBridge.glfwGetJoystickAxes(activeSlot);
        System.arraycopy(rawAxes, 0, axes, 0, Math.min(6, rawAxes.length));
        return rawBtn.length > 0 || rawAxes.length > 0 || hats.length > 0;
    }

    private boolean evaluateBinding(GamepadBinding binding, float deadzone, float triggerThresh) {
        if (binding == null || binding == GamepadBinding.UNBOUND) return false;
        if (binding.buttonIndex >= 0 && binding.buttonIndex < 15) {
            return buttons[binding.buttonIndex] != 0;
        }
        if (binding.axisIndex >= 0 && binding.axisIndex < 6) {
            if (binding.isTrigger()) {
                return normalizeTrigger(axes[binding.axisIndex]) >= triggerThresh;
            }
            float val = axes[binding.axisIndex];
            return binding.axisSign > 0 ? (val >= Math.max(0.45f, deadzone)) : (val <= -Math.max(0.45f, deadzone));
        }
        return false;
    }

    /**
     * Per-frame Panama GLFW gamepad polling &amp; Minecraft action dispatcher.
     * Invoked safely from {@link net.chiretallyn.jing_zero.forge.mixin.MouseHandlerMixin}.
     */
    public void pollFrame(Minecraft mc) {
        if (mc == null) return;
        ensureInitialized();
        Sdl3HapticBackend.getInstance().tickStopWatchdog();

        long nowNs = System.nanoTime();
        float dt = (lastPollTimeNs == 0L) ? 0.016f : Math.max(0.001f, Math.min(0.10f, (nowNs - lastPollTimeNs) * 1e-9f));
        lastPollTimeNs = nowNs;

        JZInputConfig cfg = JZInputConfig.getInstance();
        syncCursorVisibility(mc, mc.screen != null, cfg);
        if (!cfg.isGamepadActive()) {
            lastInputWasGamepad = false;
            Sdl3HapticBackend.getInstance().stopAllRumble();
            releaseAllHeldGamepadKeys(mc);
            return;
        }
        if (captureModeActive) {
            releaseAllHeldGamepadKeys(mc);
            return;
        }
        if (!pollHardwareState()) {
            lastInputWasGamepad = false;
            Sdl3HapticBackend.getInstance().stopAllRumble();
            releaseAllHeldGamepadKeys(mc);
            return;
        }

        // Detect live gamepad activity so AUTO mode only enables motor haptics while the controller is actively used
        boolean anyPadSignal = false;
        for (int bi = 0; bi < 15; bi++) {
            if (buttons[bi] != 0) {
                anyPadSignal = true;
                break;
            }
        }
        if (!anyPadSignal) {
            float dz = Math.max(0.18f, cfg.stickDeadzone);
            if (Math.abs(axes[0]) > dz || Math.abs(axes[1]) > dz
                    || Math.abs(axes[2]) > dz || Math.abs(axes[3]) > dz
                    || normalizeTrigger(axes[4]) > cfg.triggerThreshold
                    || normalizeTrigger(axes[5]) > cfg.triggerThreshold) {
                anyPadSignal = true;
            }
        }
        if (anyPadSignal) {
            lastInputWasGamepad = true;
        }

        // Update current & previous action states
        for (GamepadAction a : GamepadAction.values()) {
            prevActionState.put(a, currActionState.getOrDefault(a, Boolean.FALSE));
            currActionState.put(a, evaluateBinding(cfg.getBinding(a), cfg.stickDeadzone, cfg.triggerThreshold));
        }

        Screen screen = mc.screen;
        if (screen != null) {
            releaseAllHeldGamepadKeys(mc);
            driveGuiScreen(mc, screen, cfg, dt);
            return;
        }

        if (mc.player == null || mc.options == null) {
            return;
        }

        Options opt = mc.options;

        // 1. Left Stick -> Movement (WASD)
        float[] moveVec = applyRadialDeadzoneAndCurve(axes[0], axes[1], cfg.stickDeadzone, 1.35f);
        gpHeldForward = applyHeldKey(opt.keyUp, moveVec[1] < -0.20f, gpHeldForward);
        gpHeldBack = applyHeldKey(opt.keyDown, moveVec[1] > 0.20f, gpHeldBack);
        gpHeldLeft = applyHeldKey(opt.keyLeft, moveVec[0] < -0.20f, gpHeldLeft);
        gpHeldRight = applyHeldKey(opt.keyRight, moveVec[0] > 0.20f, gpHeldRight);

        // 2. Right Stick -> Smooth Camera Look
        float[] lookVec = applyRadialDeadzoneAndCurve(axes[2], axes[3], cfg.stickDeadzone, cfg.lookCurveExponent);
        if (lookVec[0] != 0f || lookVec[1] != 0f) {
            double yawDelta = lookVec[0] * cfg.lookSensitivity * 950.0 * dt;
            double pitchDelta = lookVec[1] * cfg.lookSensitivity * 720.0 * dt * (cfg.invertLookY ? -1.0 : 1.0);
            mc.player.turn(yawDelta, pitchDelta);
        }

        // 3. Held Actions (Jump, Sneak, Sprint, Attack, Use, Player List)
        gpHeldJump = applyHeldKey(opt.keyJump, isDown(GamepadAction.JUMP), gpHeldJump);
        gpHeldSneak = applyHeldKey(opt.keyShift, isDown(GamepadAction.SNEAK), gpHeldSneak);
        gpHeldSprint = applyHeldKey(opt.keySprint, isDown(GamepadAction.SPRINT), gpHeldSprint);
        gpHeldAttack = applyHeldKey(opt.keyAttack, isDown(GamepadAction.ATTACK), gpHeldAttack);
        gpHeldUse = applyHeldKey(opt.keyUse, isDown(GamepadAction.USE_ITEM), gpHeldUse);
        gpHeldPlayerList = applyHeldKey(opt.keyPlayerList, isDown(GamepadAction.PLAYER_LIST), gpHeldPlayerList);

        // 4. Edge-Triggered Actions
        if (justPressed(GamepadAction.ATTACK)) {
            KeyMapping.click(opt.keyAttack.getKey());
            triggerHapticEvent(JZInputConfig.HapticEvent.MINING_BREAK, 0.45f, 45);
        }
        if (justPressed(GamepadAction.USE_ITEM)) {
            KeyMapping.click(opt.keyUse.getKey());
            triggerHapticEvent(JZInputConfig.HapticEvent.GUI_WHEEL, 0.35f, 35);
        }
        if (justPressed(GamepadAction.INTERACT)
                && cfg.getBinding(GamepadAction.INTERACT) != cfg.getBinding(GamepadAction.USE_ITEM)) {
            if (mc.hitResult != null && mc.hitResult.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
                KeyMapping.click(opt.keyUse.getKey());
                triggerHapticEvent(JZInputConfig.HapticEvent.GUI_WHEEL, 0.35f, 35);
            }
        }
        if (justPressed(GamepadAction.DROP_ITEM)) KeyMapping.click(opt.keyDrop.getKey());
        if (justPressed(GamepadAction.SWAP_OFFHAND)) KeyMapping.click(opt.keySwapOffhand.getKey());
        if (justPressed(GamepadAction.PICK_BLOCK)) KeyMapping.click(opt.keyPickItem.getKey());

        if (justPressed(GamepadAction.HOTBAR_NEXT)) {
            mc.player.getInventory().selected = (mc.player.getInventory().selected + 1) % 9;
            triggerHapticEvent(JZInputConfig.HapticEvent.GUI_WHEEL, 0.40f, 30);
        }
        if (justPressed(GamepadAction.HOTBAR_PREV)) {
            mc.player.getInventory().selected = (mc.player.getInventory().selected + 8) % 9;
            triggerHapticEvent(JZInputConfig.HapticEvent.GUI_WHEEL, 0.40f, 30);
        }
        if (justPressed(GamepadAction.INVENTORY)) {
            mc.setScreen(new InventoryScreen(mc.player));
        }
        if (justPressed(GamepadAction.PAUSE_MENU)) {
            mc.pauseGame(false);
        }
        if (justPressed(GamepadAction.CHAT)) {
            mc.setScreen(new ChatScreen(""));
        }
        if (justPressed(GamepadAction.PERSPECTIVE)) {
            CameraType nextCam = opt.getCameraType().cycle();
            opt.setCameraType(nextCam);
        }
        if (justPressed(GamepadAction.TELEMETRY_F3)) {
            opt.renderDebug = !opt.renderDebug;
        }
    }

    private boolean rawBtnJustPressed(int btnIdx) {
        return btnIdx >= 0 && btnIdx < buttons.length && buttons[btnIdx] != 0 && prevGuiButtons[btnIdx] == 0;
    }

    private void syncCursorVisibility(Minecraft mc, boolean inGuiScreen, JZInputConfig cfg) {
        if (mc == null || mc.getWindow() == null) return;
        long win = mc.getWindow().getWindow();
        if (win == 0L) return;
        if (!inGuiScreen) {
            // In-game camera lock is owned by Minecraft MouseHandler; reset tracker so re-entering GUI reapplies cleanly.
            lastAppliedCursorMode = -1;
            return;
        }
        boolean hideCursor = cfg.isPhysicalKeyboardMouseBlocked()
                && !net.chiretallyn.jing_zero.ui.JZTelemetryController.isAltCursorUnlocked();
        int desired = hideCursor ? GLFW.GLFW_CURSOR_HIDDEN() : GLFW.GLFW_CURSOR_NORMAL();
        if (desired != lastAppliedCursorMode) {
            PanamaGlfwBridge.glfwSetInputMode(win, GLFW.GLFW_CURSOR(), desired);
            lastAppliedCursorMode = desired;
        }
    }

    private void navigateVanillaScreenFocus(Minecraft mc, Screen screen, int dx, int dy) {
        if (mc == null || screen == null || (dx == 0 && dy == 0)) return;
        List<net.minecraft.client.gui.components.AbstractWidget> candidates = new ArrayList<>();
        for (var listener : screen.children()) {
            if (listener instanceof net.minecraft.client.gui.components.AbstractWidget w
                    && w.visible && w.active && w.getWidth() > 0 && w.getHeight() > 0) {
                candidates.add(w);
            }
        }
        if (candidates.isEmpty()) return;

        net.minecraft.client.gui.components.AbstractWidget current = null;
        if (screen.getFocused() instanceof net.minecraft.client.gui.components.AbstractWidget fw
                && candidates.contains(fw)) {
            current = fw;
        } else {
            double guiScale = Math.max(1.0, mc.getWindow().getGuiScale());
            double mx = mc.mouseHandler.xpos() / guiScale;
            double my = mc.mouseHandler.ypos() / guiScale;
            for (var w : candidates) {
                if (mx >= w.getX() && mx < w.getX() + w.getWidth()
                        && my >= w.getY() && my < w.getY() + w.getHeight()) {
                    current = w;
                    break;
                }
            }
        }

        net.minecraft.client.gui.components.AbstractWidget target;
        if (current == null) {
            target = (dy < 0 || dx < 0) ? candidates.get(candidates.size() - 1) : candidates.get(0);
        } else {
            double cx = current.getX() + current.getWidth() * 0.5;
            double cy = current.getY() + current.getHeight() * 0.5;
            net.minecraft.client.gui.components.AbstractWidget best = null;
            double bestScore = Double.MAX_VALUE;
            for (var w : candidates) {
                if (w == current) continue;
                double wx = w.getX() + w.getWidth() * 0.5;
                double wy = w.getY() + w.getHeight() * 0.5;
                double vx = wx - cx;
                double vy = wy - cy;
                double primary = vx * dx + vy * dy;
                if (primary <= 1.0) continue;
                double perp = (dx != 0) ? Math.abs(vy) : Math.abs(vx);
                double score = primary + perp * 2.25;
                if (score < bestScore) {
                    bestScore = score;
                    best = w;
                }
            }
            if (best != null) {
                target = best;
            } else {
                // Wrap cleanly along candidate list order
                int idx = candidates.indexOf(current);
                int step = (dy > 0 || dx > 0) ? 1 : -1;
                target = candidates.get(Math.floorMod(idx + step, candidates.size()));
            }
        }

        if (current != null && current != target) {
            current.setFocused(false);
        }
        screen.setFocused(target);
        target.setFocused(true);
        long win = mc.getWindow().getWindow();
        double guiScale = Math.max(1.0, mc.getWindow().getGuiScale());
        double tx = (target.getX() + target.getWidth() * 0.5) * guiScale;
        double ty = (target.getY() + target.getHeight() * 0.5) * guiScale;
        setCursorPosSynthetic(win, tx, ty);
    }

    private void driveGuiScreen(Minecraft mc, Screen screen, JZInputConfig cfg, float dt) {
        if (mc.getWindow() == null) return;
        long win = mc.getWindow().getWindow();
        if (win == 0L) return;

        try {
            // Keep OS cursor completely hidden in Gamepad mode so navigation is purely highlight/focus driven
            syncCursorVisibility(mc, true, cfg);

            double guiScale = Math.max(1.0, mc.getWindow().getGuiScale());
            double mx = mc.mouseHandler.xpos() / guiScale;
            double my = mc.mouseHandler.ypos() / guiScale;

            // Right stick Y scrolls lists smoothly
            float[] rightStick = applyRadialDeadzoneAndCurve(axes[2], axes[3], cfg.stickDeadzone, 1.25f);
            if (Math.abs(rightStick[1]) > 0.05f) {
                screen.mouseScrolled(mx, my, -rightStick[1] * dt * 8.0);
            }

            // 1. D-Pad AND Left Stick drive discrete focus/highlight navigation (no visible cursor dragging!)
            boolean anyDpad = buttons[11] != 0 || buttons[12] != 0 || buttons[13] != 0 || buttons[14] != 0;
            boolean dpadEdge = rawBtnJustPressed(11) || rawBtnJustPressed(12) || rawBtnJustPressed(13) || rawBtnJustPressed(14);
            boolean dpadRepeat = false;
            if (anyDpad) {
                dpadRepeatTimerSec += dt;
                if (!dpadEdge && dpadRepeatTimerSec >= 0.30f) {
                    dpadRepeat = true;
                    dpadRepeatTimerSec = 0.20f;
                }
            } else {
                dpadRepeatTimerSec = 0.0f;
            }

            int stickDx = 0;
            int stickDy = 0;
            float[] leftStick = applyRadialDeadzoneAndCurve(axes[0], axes[1], Math.max(0.35f, cfg.stickDeadzone), 1.0f);
            if (Math.abs(leftStick[0]) > 0.55f || Math.abs(leftStick[1]) > 0.55f) {
                if (Math.abs(leftStick[0]) > Math.abs(leftStick[1])) {
                    stickDx = leftStick[0] > 0 ? 1 : -1;
                } else {
                    stickDy = leftStick[1] > 0 ? 1 : -1;
                }
            }
            boolean stickEdge = (stickDx != 0 || stickDy != 0) && (stickDx != prevStickNavDx || stickDy != prevStickNavDy);
            boolean stickRepeat = false;
            if (stickDx != 0 || stickDy != 0) {
                stickNavRepeatTimerSec += dt;
                if (!stickEdge && stickNavRepeatTimerSec >= 0.32f) {
                    stickRepeat = true;
                    stickNavRepeatTimerSec = 0.20f;
                }
            } else {
                stickNavRepeatTimerSec = 0.0f;
            }
            prevStickNavDx = stickDx;
            prevStickNavDy = stickDy;

            if (dpadEdge || dpadRepeat || stickEdge || stickRepeat) {
                int dx = (dpadEdge || dpadRepeat)
                        ? ((buttons[12] != 0 ? 1 : 0) - (buttons[14] != 0 ? 1 : 0))
                        : stickDx;
                int dy = (dpadEdge || dpadRepeat)
                        ? ((buttons[13] != 0 ? 1 : 0) - (buttons[11] != 0 ? 1 : 0))
                        : stickDy;
                if (screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen jzCtrl) {
                    jzCtrl.gamepadNavigateDpad(dx, dy, mx, my);
                } else {
                    navigateVanillaScreenFocus(mc, screen, dx, dy);
                }
                // Refresh synthetic pointer coords for immediate click/scroll after focus move
                mx = mc.mouseHandler.xpos() / guiScale;
                my = mc.mouseHandler.ypos() / guiScale;
            }

            // If nothing is focused yet on a vanilla screen when entering with gamepad, auto-highlight ONLY when gamepad is actively driving input
            if (lastInputWasGamepad
                    && !(screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen)
                    && screen.getFocused() == null) {
                navigateVanillaScreenFocus(mc, screen, 0, 1);
                mx = mc.mouseHandler.xpos() / guiScale;
                my = mc.mouseHandler.ypos() / guiScale;
            }

            // 3. Dedicated JingZero Controls & General GUI Actions: A=Click, B=Back, X=Reset/RightClick, Y=Save&Exit/QuickMove, LB/RB=Tabs, R3=GroupToggle
            if (rawBtnJustPressed(0)) { // A
                double clickX = mx;
                double clickY = my;
                if (!(screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen)
                        && screen.getFocused() instanceof net.minecraft.client.gui.components.AbstractWidget fw
                        && fw.visible && fw.active) {
                    clickX = fw.getX() + fw.getWidth() * 0.5;
                    clickY = fw.getY() + fw.getHeight() * 0.5;
                }
                screen.mouseClicked(clickX, clickY, 0);
                screen.mouseReleased(clickX, clickY, 0);
                triggerHapticEvent(JZInputConfig.HapticEvent.GUI_WHEEL, 0.35f, 30);
            }
            if (rawBtnJustPressed(1) || rawBtnJustPressed(7)) { // B or Start
                screen.onClose();
                triggerHapticEvent(JZInputConfig.HapticEvent.GUI_WHEEL, 0.25f, 25);
            }
            if (rawBtnJustPressed(2)) { // X: Reset in Settings, Right-Click in other screens
                if (screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen jzCtrl) {
                    jzCtrl.gamepadResetAll();
                } else if (screen instanceof net.chiretallyn.jing_zero.ui.work.JZWorkStrategySettingsScreen jzWork) {
                    jzWork.gamepadResetDefaults();
                } else {
                    screen.mouseClicked(mx, my, 1);
                    screen.mouseReleased(mx, my, 1);
                }
            }
            if (rawBtnJustPressed(3)) { // Y: Save & Exit in Settings, Shift+Click in Container GUI
                if (screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen jzCtrl) {
                    jzCtrl.gamepadSaveAndExit();
                } else if (screen instanceof net.chiretallyn.jing_zero.ui.work.JZWorkStrategySettingsScreen jzWork) {
                    jzWork.gamepadSaveAndExit();
                } else {
                    screen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
                    screen.mouseClicked(mx, my, 0);
                    screen.mouseReleased(mx, my, 0);
                    screen.keyReleased(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
                }
            }
            if (rawBtnJustPressed(4)) { // LB: Prev Tab
                if (screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen jzCtrl) {
                    jzCtrl.switchCategory(-1);
                } else if (screen instanceof net.chiretallyn.jing_zero.ui.work.JZWorkStrategySettingsScreen jzWork) {
                    jzWork.switchCategory(-1);
                }
            }
            if (rawBtnJustPressed(5)) { // RB: Next Tab
                if (screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen jzCtrl) {
                    jzCtrl.switchCategory(1);
                } else if (screen instanceof net.chiretallyn.jing_zero.ui.work.JZWorkStrategySettingsScreen jzWork) {
                    jzWork.switchCategory(1);
                }
            }
            if (rawBtnJustPressed(10)) { // R3: Toggle collapsible group or trigger test rumble
                if (screen instanceof net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen jzCtrl) {
                    jzCtrl.gamepadActivateR3(mx, my);
                }
            }

            boolean ltDown = normalizeTrigger(axes[4]) >= cfg.triggerThreshold;
            boolean rtDown = normalizeTrigger(axes[5]) >= cfg.triggerThreshold;
            if (ltDown && !prevGuiLt) {
                screen.mouseClicked(mx, my, 1);
                screen.mouseReleased(mx, my, 1);
            }
            if (rtDown && !prevGuiRt) {
                screen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
                screen.mouseClicked(mx, my, 0);
                screen.mouseReleased(mx, my, 0);
                screen.keyReleased(org.lwjgl.glfw.GLFW.GLFW_KEY_LEFT_SHIFT, 0, 0);
            }
            prevGuiLt = ltDown;
            prevGuiRt = rtDown;
        } finally {
            System.arraycopy(buttons, 0, prevGuiButtons, 0, buttons.length);
        }
    }

    private boolean isDown(GamepadAction action) {
        return currActionState.getOrDefault(action, Boolean.FALSE);
    }

    private boolean justPressed(GamepadAction action) {
        return currActionState.getOrDefault(action, Boolean.FALSE)
                && !prevActionState.getOrDefault(action, Boolean.FALSE);
    }

    private void releaseAllHeldGamepadKeys(Minecraft mc) {
        if (mc == null || mc.options == null) return;
        Options opt = mc.options;
        gpHeldForward = applyHeldKey(opt.keyUp, false, gpHeldForward);
        gpHeldBack = applyHeldKey(opt.keyDown, false, gpHeldBack);
        gpHeldLeft = applyHeldKey(opt.keyLeft, false, gpHeldLeft);
        gpHeldRight = applyHeldKey(opt.keyRight, false, gpHeldRight);
        gpHeldJump = applyHeldKey(opt.keyJump, false, gpHeldJump);
        gpHeldSneak = applyHeldKey(opt.keyShift, false, gpHeldSneak);
        gpHeldSprint = applyHeldKey(opt.keySprint, false, gpHeldSprint);
        gpHeldAttack = applyHeldKey(opt.keyAttack, false, gpHeldAttack);
        gpHeldUse = applyHeldKey(opt.keyUse, false, gpHeldUse);
        gpHeldPlayerList = applyHeldKey(opt.keyPlayerList, false, gpHeldPlayerList);
    }

    /**
     * Extension point for future SDL3/SDL2 haptic/rumble backend.
     * GLFW 3.4 intentionally exposes no force-feedback API; default implementation reports unsupported honestly.
     */
    public interface HapticBackend {
        boolean isSupported();

        String getBackendLabel();

        void triggerRumble(int slot, float lowFreqMotor, float highFreqMotor, int durationMs);

        default void triggerStereoRumble(
                int slot,
                float lowFreqMotor,
                float highFreqMotor,
                float triggerBase,
                float lrBalance,
                float eventScale,
                int durationMs
        ) {
            float leftGain = JZInputConfig.computeLeftGain(lrBalance);
            float rightGain = JZInputConfig.computeRightGain(lrBalance);
            triggerRumble(slot,
                    Math.max(0f, Math.min(1f, lowFreqMotor * leftGain * eventScale)),
                    Math.max(0f, Math.min(1f, highFreqMotor * rightGain * eventScale)),
                    durationMs);
        }

        default int getMotorCount(int slot) {
            return isSupported() ? 2 : 0;
        }

        default boolean hasTriggerRumble(int slot) {
            return false;
        }
    }

    public record ConnectedController(int slot, String name, String guid, boolean isMappedGamepad) {
        public String displayLabel() {
            String tag = isMappedGamepad ? "Gamepad" : "Joystick";
            return "#" + (slot + 1) + " " + (name != null ? name : "Unknown") + " [" + tag + "]";
        }
    }
}
