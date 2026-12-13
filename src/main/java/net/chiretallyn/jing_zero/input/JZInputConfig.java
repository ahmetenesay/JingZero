package net.chiretallyn.jing_zero.input;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * <h1>JZInputConfig</h1>
 * Persistent configuration for JingZero's 100% Native Panama GLFW Input Subsystem:
 * <ul>
 *   <li>Active Input Device selector ({@link InputDeviceMode}: Auto, Keyboard &amp; Mouse, Gamepad)</li>
 *   <li>Raw mouse motion toggle, analog stick deadzone, trigger threshold, look sensitivity &amp; curve, invert-Y, GUI cursor speed</li>
 *   <li>Full rebindable {@link GamepadAction} -&gt; {@link GamepadBinding} mapping across all 15 standard GLFW gamepad buttons
 *       and 6 analog axes (including L2/R2 triggers and stick directions)</li>
 * </ul>
 */
public final class JZInputConfig {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-InputConfig");
    private static final Path CONFIG_PATH = Path.of("config", "jing_zero_input.properties");
    private static final JZInputConfig INSTANCE = new JZInputConfig();
    private final EnumMap<GamepadAction, GamepadBinding> bindings = new EnumMap<>(GamepadAction.class);
    public InputDeviceMode inputDeviceMode = InputDeviceMode.AUTO;
    public int activeGamepadSlot = -1; // -1 = Auto first connected GLFW gamepad, 0..15 = explicit slot
    public boolean rawMouseInput = true;
    public float stickDeadzone = 0.16f;      // 0.05 .. 0.40
    public float triggerThreshold = 0.30f;   // 0.10 .. 0.90
    public float lookSensitivity = 1.25f;    // 0.25 .. 4.00
    public float lookCurveExponent = 1.85f;  // 1.00 .. 3.00
    public boolean invertLookY = false;
    public float guiCursorSpeed = 620.0f;    // 200 .. 1400 px/sec
    public boolean hapticsEnabled = true;    // SDL3 Gamepad Rumble & Trigger Haptics
    public float hapticIntensity = 0.85f;    // 0.10 .. 1.00
    private JZInputConfig() {
        resetBindingsToDefaults();
        load();
    }

    public static JZInputConfig getInstance() {
        return INSTANCE;
    }

    private static float clampFloat(float v, float min, float max, float def) {
        if (!Float.isFinite(v)) return def;
        return Math.max(min, Math.min(max, v));
    }

    private static float parseFloat(String s, float min, float max, float def) {
        if (s == null || s.isBlank()) return def;
        try {
            return clampFloat(Float.parseFloat(s.trim()), min, max, def);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int parseInt(String s, int min, int max, int def) {
        if (s == null || s.isBlank()) return def;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(s.trim())));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public synchronized void resetBindingsToDefaults() {
        bindings.clear();
        for (GamepadAction a : GamepadAction.values()) {
            bindings.put(a, a.defaultBinding);
        }
    }

    public synchronized GamepadBinding getBinding(GamepadAction action) {
        if (action == null) return GamepadBinding.UNBOUND;
        return bindings.getOrDefault(action, action.defaultBinding);
    }

    public synchronized void setBinding(GamepadAction action, GamepadBinding binding) {
        if (action == null) return;
        bindings.put(action, binding == null ? GamepadBinding.UNBOUND : binding);
    }

    public synchronized Map<GamepadAction, GamepadBinding> snapshotBindings() {
        return new EnumMap<>(bindings);
    }

    public boolean isGamepadActive() {
        return inputDeviceMode == InputDeviceMode.AUTO || inputDeviceMode == InputDeviceMode.GAMEPAD;
    }

    public boolean isKeyboardMouseGameplayAllowed() {
        return inputDeviceMode == InputDeviceMode.AUTO || inputDeviceMode == InputDeviceMode.KEYBOARD_MOUSE;
    }

    public synchronized void clampAll() {
        if (inputDeviceMode == null) inputDeviceMode = InputDeviceMode.AUTO;
        activeGamepadSlot = Math.max(-1, Math.min(15, activeGamepadSlot));
        stickDeadzone = clampFloat(stickDeadzone, 0.05f, 0.40f, 0.16f);
        triggerThreshold = clampFloat(triggerThreshold, 0.10f, 0.90f, 0.30f);
        lookSensitivity = clampFloat(lookSensitivity, 0.25f, 4.00f, 1.25f);
        lookCurveExponent = clampFloat(lookCurveExponent, 1.00f, 3.00f, 1.85f);
        guiCursorSpeed = clampFloat(guiCursorSpeed, 200.0f, 1400.0f, 620.0f);
        hapticIntensity = clampFloat(hapticIntensity, 0.10f, 1.00f, 0.85f);
    }

    public synchronized void load() {
        if (!Files.exists(CONFIG_PATH)) {
            clampAll();
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(CONFIG_PATH)) {
            p.load(in);
            inputDeviceMode = InputDeviceMode.fromId(parseInt(p.getProperty("inputDeviceMode"), 0, 2, 0));
            activeGamepadSlot = parseInt(p.getProperty("activeGamepadSlot"), -1, 15, -1);
            rawMouseInput = Boolean.parseBoolean(p.getProperty("rawMouseInput", "true"));
            stickDeadzone = parseFloat(p.getProperty("stickDeadzone"), 0.05f, 0.40f, 0.16f);
            triggerThreshold = parseFloat(p.getProperty("triggerThreshold"), 0.10f, 0.90f, 0.30f);
            lookSensitivity = parseFloat(p.getProperty("lookSensitivity"), 0.25f, 4.00f, 1.25f);
            lookCurveExponent = parseFloat(p.getProperty("lookCurveExponent"), 1.00f, 3.00f, 1.85f);
            invertLookY = Boolean.parseBoolean(p.getProperty("invertLookY", "false"));
            guiCursorSpeed = parseFloat(p.getProperty("guiCursorSpeed"), 200.0f, 1400.0f, 620.0f);
            hapticsEnabled = Boolean.parseBoolean(p.getProperty("hapticsEnabled", "true"));
            hapticIntensity = parseFloat(p.getProperty("hapticIntensity"), 0.10f, 1.00f, 0.85f);

            for (GamepadAction a : GamepadAction.values()) {
                String v = p.getProperty("bind." + a.name());
                if (v != null) {
                    bindings.put(a, GamepadBinding.parse(v, a.defaultBinding));
                }
            }
            clampAll();
        } catch (Exception e) {
            LOGGER.warn("[JZInputConfig] Failed to load {}: {}", CONFIG_PATH, e.getMessage());
            clampAll();
        }
    }

    public synchronized void save() {
        clampAll();
        Properties p = new Properties();
        p.setProperty("inputDeviceMode", String.valueOf(inputDeviceMode.id));
        p.setProperty("activeGamepadSlot", String.valueOf(activeGamepadSlot));
        p.setProperty("rawMouseInput", String.valueOf(rawMouseInput));
        p.setProperty("stickDeadzone", String.format(Locale.ROOT, "%.3f", stickDeadzone));
        p.setProperty("triggerThreshold", String.format(Locale.ROOT, "%.3f", triggerThreshold));
        p.setProperty("lookSensitivity", String.format(Locale.ROOT, "%.3f", lookSensitivity));
        p.setProperty("lookCurveExponent", String.format(Locale.ROOT, "%.3f", lookCurveExponent));
        p.setProperty("invertLookY", String.valueOf(invertLookY));
        p.setProperty("guiCursorSpeed", String.format(Locale.ROOT, "%.1f", guiCursorSpeed));
        p.setProperty("hapticsEnabled", String.valueOf(hapticsEnabled));
        p.setProperty("hapticIntensity", String.format(Locale.ROOT, "%.2f", hapticIntensity));
        for (GamepadAction a : GamepadAction.values()) {
            p.setProperty("bind." + a.name(), getBinding(a).name());
        }
        try {
            if (CONFIG_PATH.getParent() != null) {
                Files.createDirectories(CONFIG_PATH.getParent());
            }
            try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
                p.store(out, "JingZero Native Panama GLFW Input & Gamepad Configuration");
            }
        } catch (Exception e) {
            LOGGER.warn("[JZInputConfig] Failed to save {}: {}", CONFIG_PATH, e.getMessage());
        }
    }

    public enum InputDeviceMode {
        AUTO(0, "Otomatik (Klavye+Fare & Kumanda)"),
        KEYBOARD_MOUSE(1, "Klavye & Fare"),
        GAMEPAD(2, "Oyun Kumandası (GLFW)");

        public final int id;
        public final String displayName;

        InputDeviceMode(int id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public static InputDeviceMode fromId(int id) {
            for (InputDeviceMode m : values()) {
                if (m.id == id) return m;
            }
            return AUTO;
        }

        public InputDeviceMode next() {
            InputDeviceMode[] all = values();
            return all[(this.ordinal() + 1) % all.length];
        }
    }

    /**
     * All standard GLFW 3.4 Gamepad buttons (0..14) and analog trigger/stick bindings.
     * Matches {@code GLFW_GAMEPAD_BUTTON_*} and {@code GLFW_GAMEPAD_AXIS_*} 1:1.
     */
    public enum GamepadBinding {
        UNBOUND(-1, -1, 0, "Atanmamış"),
        BTN_A(0, -1, 0, "A / Cross"),
        BTN_B(1, -1, 0, "B / Circle"),
        BTN_X(2, -1, 0, "X / Square"),
        BTN_Y(3, -1, 0, "Y / Triangle"),
        BTN_LB(4, -1, 0, "LB / L1"),
        BTN_RB(5, -1, 0, "RB / R1"),
        BTN_BACK(6, -1, 0, "Back / Share"),
        BTN_START(7, -1, 0, "Start / Options"),
        BTN_GUIDE(8, -1, 0, "Guide / Home"),
        BTN_L3(9, -1, 0, "L3 (Sol Stick)"),
        BTN_R3(10, -1, 0, "R3 (Sağ Stick)"),
        BTN_DPAD_UP(11, -1, 0, "D-Pad Yukarı"),
        BTN_DPAD_RIGHT(12, -1, 0, "D-Pad Sağ"),
        BTN_DPAD_DOWN(13, -1, 0, "D-Pad Aşağı"),
        BTN_DPAD_LEFT(14, -1, 0, "D-Pad Sol"),
        AXIS_LT(-1, 4, 1, "LT / L2 Tetik"),
        AXIS_RT(-1, 5, 1, "RT / R2 Tetik"),
        AXIS_LX_NEG(-1, 0, -1, "Sol Stick Sol"),
        AXIS_LX_POS(-1, 0, 1, "Sol Stick Sağ"),
        AXIS_LY_NEG(-1, 1, -1, "Sol Stick Yukarı"),
        AXIS_LY_POS(-1, 1, 1, "Sol Stick Aşağı"),
        AXIS_RX_NEG(-1, 2, -1, "Sağ Stick Sol"),
        AXIS_RX_POS(-1, 2, 1, "Sağ Stick Sağ"),
        AXIS_RY_NEG(-1, 3, -1, "Sağ Stick Yukarı"),
        AXIS_RY_POS(-1, 3, 1, "Sağ Stick Aşağı");

        public final int buttonIndex; // 0..14 or -1
        public final int axisIndex;   // 0..5 or -1
        public final int axisSign;    // +1 or -1 (triggers are -1..+1, pressed > threshold)
        public final String displayName;

        GamepadBinding(int buttonIndex, int axisIndex, int axisSign, String displayName) {
            this.buttonIndex = buttonIndex;
            this.axisIndex = axisIndex;
            this.axisSign = axisSign;
            this.displayName = displayName;
        }

        public static GamepadBinding fromButtonIndex(int idx) {
            for (GamepadBinding b : values()) {
                if (b.buttonIndex == idx) return b;
            }
            return UNBOUND;
        }

        public static GamepadBinding parse(String name, GamepadBinding fallback) {
            if (name == null || name.isBlank()) return fallback;
            try {
                return valueOf(name.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }

        public boolean isTrigger() {
            return axisIndex == 4 || axisIndex == 5;
        }
    }

    /**
     * All rebindable gameplay &amp; UI actions driven by {@link GlfwGamepadManager}.
     */
    public enum GamepadAction {
        ATTACK("Saldır / Blok Kır", GamepadBinding.AXIS_RT),
        USE_ITEM("Kullan / Blok Koy", GamepadBinding.AXIS_LT),
        JUMP("Zıpla", GamepadBinding.BTN_A),
        SNEAK("Eğil / Gizlen", GamepadBinding.BTN_B),
        SPRINT("Koş (Sprint)", GamepadBinding.BTN_L3),
        INVENTORY("Envanter", GamepadBinding.BTN_Y),
        SWAP_OFFHAND("El Değiştir (F)", GamepadBinding.BTN_X),
        HOTBAR_PREV("Önceki Slot", GamepadBinding.BTN_LB),
        HOTBAR_NEXT("Sonraki Slot", GamepadBinding.BTN_RB),
        DROP_ITEM("Eşya At (Q)", GamepadBinding.BTN_DPAD_DOWN),
        PERSPECTIVE("Kamera Açısı (F5)", GamepadBinding.BTN_DPAD_UP),
        PICK_BLOCK("Blok Seç (Orta Tık)", GamepadBinding.BTN_R3),
        PAUSE_MENU("Duraklat / Menü (ESC)", GamepadBinding.BTN_START),
        CHAT("Sohbet (T)", GamepadBinding.BTN_BACK),
        TELEMETRY_F3("Telemetri (F3)", GamepadBinding.BTN_DPAD_LEFT),
        PLAYER_LIST("Oyuncu Listesi (Tab)", GamepadBinding.BTN_DPAD_RIGHT),
        GUI_CLICK("Menü Seç / Tıkla", GamepadBinding.BTN_A),
        GUI_BACK("Menü Geri / Kapat", GamepadBinding.BTN_B);

        public final String label;
        public final GamepadBinding defaultBinding;

        GamepadAction(String label, GamepadBinding defaultBinding) {
            this.label = label;
            this.defaultBinding = defaultBinding;
        }
    }
}
