package net.chiretallyn.jing_zero.ui.controls;

import com.mojang.blaze3d.platform.InputConstants;
import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.input.JZInputConfig.ConfigSnapshot;
import net.chiretallyn.jing_zero.input.JZInputConfig.GamepadAction;
import net.chiretallyn.jing_zero.input.JZInputConfig.GamepadBinding;
import net.chiretallyn.jing_zero.input.JZInputConfig.HapticEvent;
import net.chiretallyn.jing_zero.input.JZInputConfig.InputApiBackend;
import net.chiretallyn.jing_zero.input.JZInputConfig.InputDeviceMode;
import net.chiretallyn.jing_zero.input.Sdl3HapticBackend;
import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberCollapsibleGroupWidget;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSwitchWidget;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.chiretallyn.jing_zero.ui.video.JZUiAnimator;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * <h1>JZGamepadControlsScreen</h1>
 * Complete JingZero Skia Acacia Bark &amp; Dark Diamond Blue Controls Screen replacing vanilla
 * {@code ControlsScreen}, {@code MouseSettingsScreen}, and {@code KeyBindsScreen}:
 * <ul>
 *   <li>Tab 0: Input API ({@code GLFW} vs {@code SDL3}), Input Device, Mouse &amp; Movement Options</li>
 *   <li>Tab 1: Gamepad Analog Curves, Deadzone &amp; Per-Event Stereo Haptics ({@code -1.00 .. +1.00})</li>
 *   <li>Tab 2: Full Vanilla + Modded Keyboard &amp; Mouse Key Bindings</li>
 *   <li>Tab 3: Full 19-Action Gamepad Button &amp; Trigger Bindings</li>
 * </ul>
 */
public class JZGamepadControlsScreen extends Screen {

    private static final int TREE_INDENT = 16;
    private static final Map<String, Boolean> GROUP_EXPANDED = new ConcurrentHashMap<>();

    private final Screen parent;
    private final Options options;
    private final JZInputConfig cfg = JZInputConfig.getInstance();
    private final GlfwGamepadManager gamepad = GlfwGamepadManager.getInstance();
    private ConfigSnapshot savedSnapshot;
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();
    private int scrollOffset = 0;
    private float visualScrollOffset = 0.0f;
    private int maxScroll = 0;
    private long lastLayoutAnimNanos = 0L;
    private String actionToast = null;
    private final List<TreeGroupRecord> activeTreeGroups = new ArrayList<>();
    private final Map<AbstractWidget, Supplier<String>> dynamicDescriptions = new IdentityHashMap<>();
    private final List<AbstractWidget> rumbleControlledWidgets = new ArrayList<>();
    private final JZRichTooltipRenderer.HoverTracker hoverTracker = new JZRichTooltipRenderer.HoverTracker();
    private McControlSnapshot savedMcSnapshot;
    private int activeCategory; // 0 = Input & Mouse, 1 = Analog & Haptics, 2 = Keyboard Binds, 3 = Gamepad Binds
    private GamepadAction waitingForAction = null;
    private KeyMapping waitingForKeyMapping = null;

    public JZGamepadControlsScreen(Screen parent) {
        this(parent, Minecraft.getInstance() != null ? Minecraft.getInstance().options : null, 0);
    }

    public JZGamepadControlsScreen(Screen parent, Options options) {
        this(parent, options, 0);
    }

    public JZGamepadControlsScreen(Screen parent, Options options, int initialCategory) {
        super(Component.literal(JZLocale.tr("jz.controls.title")));
        this.parent = parent;
        this.options = (options != null) ? options : (Minecraft.getInstance() != null ? Minecraft.getInstance().options : null);
        this.activeCategory = Math.max(0, Math.min(3, initialCategory));
        this.savedSnapshot = cfg.captureSnapshot();
        this.savedMcSnapshot = captureMcSnapshot();
        gamepad.ensureInitialized();
        gamepad.scanActiveController();
    }

    private static String tr(String key, Object... args) {
        return JZLocale.tr(key, args);
    }

    private static String[] localizedCategories() {
        return new String[]{
                tr("jz.controls.cat.0"),
                tr("jz.controls.cat.1"),
                tr("jz.controls.cat.2"),
                tr("jz.controls.cat.3")
        };
    }

    private static String[] localizedActions() {
        return new String[]{
                tr("jz.menu.save"),
                tr("jz.menu.save_exit"),
                tr("jz.menu.undo"),
                tr("jz.menu.exit")
        };
    }

    private static float snapCenterBalance(float raw) {
        float clamped = Math.max(-1.0f, Math.min(1.0f, raw));
        return Math.abs(clamped) < 0.04f ? 0.0f : clamped;
    }

    private static boolean isGroupExpanded(String groupId, boolean defaultOpen) {
        return GROUP_EXPANDED.computeIfAbsent(groupId, k -> defaultOpen);
    }

    private McControlSnapshot captureMcSnapshot() {
        if (options == null) return null;
        Map<KeyMapping, InputConstants.Key> keys = new IdentityHashMap<>();
        if (options.keyMappings != null) {
            for (KeyMapping km : options.keyMappings) {
                keys.put(km, km.getKey());
            }
        }
        return new McControlSnapshot(
                options.sensitivity().get(),
                options.invertYMouse().get(),
                options.mouseWheelSensitivity().get(),
                options.discreteMouseScroll().get(),
                options.rawMouseInput().get(),
                options.toggleCrouch().get(),
                options.toggleSprint().get(),
                options.autoJump().get(),
                options.touchscreen().get(),
                options.operatorItemsTab().get(),
                keys
        );
    }

    @Override
    protected void init() {
        super.init();
        rebuildUI();
    }

    private void restoreMcSnapshot(McControlSnapshot s) {
        if (options == null || s == null) return;
        options.sensitivity().set(s.sensitivity());
        options.invertYMouse().set(s.invertYMouse());
        options.mouseWheelSensitivity().set(s.mouseWheelSensitivity());
        options.discreteMouseScroll().set(s.discreteMouseScroll());
        options.rawMouseInput().set(s.rawMouseInput());
        options.toggleCrouch().set(s.toggleCrouch());
        options.toggleSprint().set(s.toggleSprint());
        options.autoJump().set(s.autoJump());
        options.touchscreen().set(s.touchscreen());
        options.operatorItemsTab().set(s.operatorItemsTab());
        for (Map.Entry<KeyMapping, InputConstants.Key> e : s.keyMap().entrySet()) {
            e.getKey().setKey(e.getValue());
        }
        KeyMapping.resetMapping();
    }

    private void saveAllConfigs() {
        cfg.save();
        if (options != null) {
            KeyMapping.resetMapping();
            options.save();
        }
        this.savedSnapshot = cfg.captureSnapshot();
        this.savedMcSnapshot = captureMcSnapshot();
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        openDropdowns.clear();
        activeTreeGroups.clear();
        dynamicDescriptions.clear();
        rumbleControlledWidgets.clear();

        int leftWidth = computeLeftPanelWidth();
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        String[] actions = localizedActions();
        addRenderableWidget(new HitboxButton(btnPad, btnY1, btnW, btnH, actions[0], btn -> {
            saveAllConfigs();
            this.actionToast = tr("jz.controls.saved_feedback");
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            saveAllConfigs();
            gamepad.cancelCaptureBinding();
            waitingForAction = null;
            waitingForKeyMapping = null;
            if (minecraft != null) {
                minecraft.setScreen(parent);
            }
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, actions[2], btn -> {
            waitingForAction = null;
            waitingForKeyMapping = null;
            gamepad.cancelCaptureBinding();
            cfg.restoreSnapshot(savedSnapshot);
            restoreMcSnapshot(savedMcSnapshot);
            this.actionToast = null;
            rebuildUI();
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY2, btnW, btnH, actions[3], btn -> {
            onClose();
        }));

        String[] categories = localizedCategories();
        for (int i = 0; i < categories.length; i++) {
            final int catIdx = i;
            int[] rect = JZMenuChrome.computeCategoryBounds(i, categories.length, leftWidth);
            addRenderableWidget(new HitboxButton(
                    rect[0], rect[1], rect[2], rect[3],
                    categories[i],
                    btn -> {
                        this.waitingForAction = null;
                        this.waitingForKeyMapping = null;
                        this.gamepad.cancelCaptureBinding();
                        this.activeCategory = catIdx;
                        this.scrollOffset = 0;
                        this.visualScrollOffset = 0.0f;
                        this.actionToast = null;
                        rebuildUI();
                    }
            ));
        }

        int contentLeft = leftWidth + 24;
        int contentWidth = Math.max(140, (this.width - leftWidth) - 48);
        int childLeft = contentLeft + TREE_INDENT;
        int childWidth = Math.max(110, contentWidth - TREE_INDENT);
        int rowH = 24;
        int[] cursorY = {48};

        if (activeCategory == 0) {
            buildInputAndMouseTab(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        } else if (activeCategory == 1) {
            buildAnalogAndHapticsTab(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        } else if (activeCategory == 2) {
            buildKeyboardBindingsTab(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        } else {
            buildGamepadBindingsTab(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        }

        int totalRowsH = Math.max(0, cursorY[0] - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        updateAnimatedLayout(0.0f);
    }

    private void buildInputAndMouseTab(int contentLeft, int contentWidth, int childLeft, int childWidth, int rowH, int[] cursorY) {
        addTreeGroup(
                "ctrl_api_device",
                tr("jz.controls.grp.api"),
                () -> tr("jz.controls.grp.api.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                Arrays.asList(
                        y -> new CyberDropdownWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.input_api"),
                                List.of(
                                        tr("jz.controls.api.glfw"),
                                        tr("jz.controls.api.sdl3")
                                ),
                                cfg.inputApiBackend == InputApiBackend.GLFW ? 0 : 1,
                                idx -> {
                                    cfg.inputApiBackend = (idx == 0) ? InputApiBackend.GLFW : InputApiBackend.SDL3;
                                    if (cfg.inputApiBackend == InputApiBackend.SDL3) {
                                        Sdl3HapticBackend.getInstance().ensureInitialized();
                                        this.actionToast = tr("jz.controls.toast.sdl3_enabled");
                                    } else {
                                        Sdl3HapticBackend.getInstance().stopAllRumble();
                                        this.actionToast = tr("jz.controls.toast.glfw_locked");
                                    }
                                    syncRumbleWidgetLockStates();
                                },
                                tr("jz.controls.opt.input_api.desc"),
                                null
                        ),
                        y -> new CyberDropdownWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.device_mode"),
                                List.of(
                                        tr("jz.controls.device.auto"),
                                        tr("jz.controls.device.kbm"),
                                        tr("jz.controls.device.gamepad")
                                ),
                                cfg.inputDeviceMode.id,
                                idx -> cfg.inputDeviceMode = InputDeviceMode.fromId(idx),
                                tr("jz.controls.opt.device_mode.desc"),
                                null
                        ),
                        y -> {
                            List<GlfwGamepadManager.ConnectedController> ctrls = gamepad.listConnectedControllers();
                            List<String> slotLabels = new ArrayList<>();
                            slotLabels.add(ctrls.isEmpty()
                                    ? tr("jz.controls.slot.auto_empty")
                                    : tr("jz.controls.slot.auto_active", ctrls.get(0).name()));
                            for (int s = 0; s < 4; s++) {
                                String found = null;
                                for (GlfwGamepadManager.ConnectedController c : ctrls) {
                                    if (c.slot() == s) {
                                        found = c.displayLabel();
                                        break;
                                    }
                                }
                                slotLabels.add(found != null ? found : tr("jz.controls.slot.empty_n", s + 1));
                            }
                            int initialIdx = cfg.activeGamepadSlot < 0 ? 0 : Math.min(4, cfg.activeGamepadSlot + 1);
                            return new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    tr("jz.controls.opt.gamepad_slot"),
                                    slotLabels,
                                    initialIdx,
                                    idx -> cfg.activeGamepadSlot = (idx == 0) ? -1 : (idx - 1),
                                    tr("jz.controls.opt.gamepad_slot.desc"),
                                    null
                            );
                        }
                )
        );

        if (options != null) {
            addTreeGroup(
                    "ctrl_mouse_settings",
                    tr("jz.controls.grp.mouse_movement"),
                    () -> tr("jz.controls.grp.mouse_movement.desc"),
                    true,
                    contentLeft,
                    contentWidth,
                    rowH,
                    cursorY,
                    Arrays.asList(
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    tr("jz.controls.opt.mouse_sens"),
                                    options.sensitivity().get(),
                                    v -> {
                                        int pct = (int) Math.round(v * 200.0);
                                        if (pct == 0) return "*yawn*";
                                        if (pct >= 200) return "HYPERSPEED!!!";
                                        return pct + "%";
                                    },
                                    v -> options.sensitivity().set(v),
                                    tr("jz.controls.opt.mouse_sens.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.invert_mouse")),
                                    options.invertYMouse().get(),
                                    val -> options.invertYMouse().set(val),
                                    tr("jz.controls.opt.invert_mouse.desc"),
                                    null
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    tr("jz.controls.opt.wheel_sens"),
                                    (options.mouseWheelSensitivity().get() - 0.10) / 9.90,
                                    v -> String.format(Locale.ROOT, "%.2f", 0.10 + v * 9.90),
                                    v -> options.mouseWheelSensitivity().set(0.10 + v * 9.90),
                                    tr("jz.controls.opt.wheel_sens.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.discrete_scroll")),
                                    options.discreteMouseScroll().get(),
                                    val -> options.discreteMouseScroll().set(val),
                                    tr("jz.controls.opt.discrete_scroll.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.raw_mouse")),
                                    options.rawMouseInput().get(),
                                    val -> {
                                        cfg.rawMouseInput = val;
                                        options.rawMouseInput().set(val);
                                    },
                                    tr("jz.controls.opt.raw_mouse.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.toggle_crouch")),
                                    options.toggleCrouch().get(),
                                    val -> options.toggleCrouch().set(val),
                                    tr("jz.controls.opt.toggle_crouch.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.toggle_sprint")),
                                    options.toggleSprint().get(),
                                    val -> options.toggleSprint().set(val),
                                    tr("jz.controls.opt.toggle_sprint.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.auto_jump")),
                                    options.autoJump().get(),
                                    val -> options.autoJump().set(val),
                                    tr("jz.controls.opt.auto_jump.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.operator_items")),
                                    options.operatorItemsTab().get(),
                                    val -> options.operatorItemsTab().set(val),
                                    tr("jz.controls.opt.operator_items.desc"),
                                    null
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.touchscreen")),
                                    options.touchscreen().get(),
                                    val -> options.touchscreen().set(val),
                                    tr("jz.controls.opt.touchscreen.desc"),
                                    null
                            )
                    )
            );
        }
    }

    private void buildAnalogAndHapticsTab(int contentLeft, int contentWidth, int childLeft, int childWidth, int rowH, int[] cursorY) {
        addTreeGroup(
                "ctrl_analog_curves",
                tr("jz.controls.grp.analog"),
                () -> tr("jz.controls.grp.analog.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                Arrays.asList(
                        y -> new CyberSliderWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.deadzone"),
                                (cfg.stickDeadzone - 0.05f) / 0.35f,
                                v -> Math.round((0.05f + v.floatValue() * 0.35f) * 100.0f) + "%",
                                v -> cfg.stickDeadzone = 0.05f + v.floatValue() * 0.35f,
                                tr("jz.controls.opt.deadzone.desc"),
                                null
                        ),
                        y -> new CyberSliderWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.trigger_thresh"),
                                (cfg.triggerThreshold - 0.10f) / 0.80f,
                                v -> Math.round((0.10f + v.floatValue() * 0.80f) * 100.0f) + "%",
                                v -> cfg.triggerThreshold = 0.10f + v.floatValue() * 0.80f,
                                tr("jz.controls.opt.trigger_thresh.desc"),
                                null
                        ),
                        y -> new CyberSliderWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.look_sens"),
                                (cfg.lookSensitivity - 0.25f) / 3.75f,
                                v -> String.format(Locale.ROOT, "%.2fx", 0.25f + v.floatValue() * 3.75f),
                                v -> cfg.lookSensitivity = 0.25f + v.floatValue() * 3.75f,
                                tr("jz.controls.opt.look_sens.desc"),
                                null
                        ),
                        y -> new CyberSliderWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.look_curve"),
                                (cfg.lookCurveExponent - 1.00f) / 2.00f,
                                v -> String.format(Locale.ROOT, "%.2f", 1.00f + v.floatValue() * 2.00f),
                                v -> cfg.lookCurveExponent = 1.00f + v.floatValue() * 2.00f,
                                tr("jz.controls.opt.look_curve.desc"),
                                null
                        ),
                        y -> new CyberSwitchWidget(
                                childLeft, y, childWidth, 20,
                                Component.literal(tr("jz.controls.opt.invert_y")),
                                cfg.invertLookY,
                                val -> cfg.invertLookY = val,
                                tr("jz.controls.opt.invert_y.desc"),
                                null
                        ),
                        y -> new CyberSliderWidget(
                                childLeft, y, childWidth, 20,
                                tr("jz.controls.opt.gui_cursor_speed"),
                                (cfg.guiCursorSpeed - 200.0f) / 1200.0f,
                                v -> Math.round(200.0f + v.floatValue() * 1200.0f) + " px/s",
                                v -> cfg.guiCursorSpeed = 200.0f + v.floatValue() * 1200.0f,
                                tr("jz.controls.opt.gui_cursor_speed.desc"),
                                null
                        )
                )
        );

        addTreeGroup(
                "ctrl_haptics_master",
                tr("jz.controls.grp.haptics_master"),
                () -> tr("jz.controls.grp.haptics_master.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                Arrays.asList(
                        y -> {
                            CyberSwitchWidget sw = new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.haptics_enabled")),
                                    cfg.hapticsEnabled,
                                    val -> {
                                        cfg.hapticsEnabled = val;
                                        if (!val) {
                                            Sdl3HapticBackend.getInstance().stopAllRumble();
                                        }
                                        syncRumbleWidgetLockStates();
                                    },
                                    tr("jz.controls.opt.haptics_enabled.desc"),
                                    null
                            );
                            rumbleControlledWidgets.add(sw);
                            return sw;
                        },
                        y -> {
                            CyberSwitchWidget sw = new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.impulse_triggers")),
                                    cfg.impulseTriggersEnabled,
                                    val -> cfg.impulseTriggersEnabled = val,
                                    tr("jz.controls.opt.impulse_triggers.desc"),
                                    null
                            );
                            rumbleControlledWidgets.add(sw);
                            return sw;
                        },
                        y -> {
                            CyberSwitchWidget sw = new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal(tr("jz.controls.opt.directional_haptics")),
                                    cfg.directionalHapticsEnabled,
                                    val -> cfg.directionalHapticsEnabled = val,
                                    tr("jz.controls.opt.directional_haptics.desc"),
                                    null
                            );
                            rumbleControlledWidgets.add(sw);
                            return sw;
                        },
                        y -> {
                            CyberSliderWidget sl = new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    tr("jz.controls.opt.haptics_master_gain"),
                                    cfg.hapticIntensity,
                                    v -> {
                                        int pct = Math.round(v.floatValue() * 100.0f);
                                        return pct == 0 ? tr("jz.menu.state.off") : (pct + "%");
                                    },
                                    v -> cfg.hapticIntensity = v.floatValue(),
                                    tr("jz.controls.opt.haptics_master_gain.desc"),
                                    null
                            );
                            rumbleControlledWidgets.add(sl);
                            return sl;
                        }
                )
        );

        HapticEvent[] events = HapticEvent.values();
        for (int i = 0; i < events.length; i++) {
            final HapticEvent evt = events[i];
            boolean defaultOpen = (i < 2);
            addTreeGroup(
                    "ctrl_haptic_evt_" + evt.configKey,
                    tr("jz.controls.evt." + evt.configKey),
                    () -> tr("jz.controls.evt." + evt.configKey + ".desc"),
                    defaultOpen,
                    contentLeft,
                    contentWidth,
                    rowH,
                    cursorY,
                    Arrays.asList(
                            y -> {
                                CyberSliderWidget amountSlider = new CyberSliderWidget(
                                        childLeft, y, childWidth, 20,
                                        tr("jz.controls.opt.evt_intensity"),
                                        cfg.getEventIntensity(evt),
                                        v -> {
                                            int pct = Math.round(v.floatValue() * 100.0f);
                                            return pct == 0 ? tr("jz.menu.state.off") : (pct + "%");
                                        },
                                        v -> cfg.setEventIntensity(evt, v.floatValue()),
                                        tr("jz.controls.opt.evt_intensity.desc"),
                                        null
                                );
                                rumbleControlledWidgets.add(amountSlider);
                                return amountSlider;
                            },
                            y -> {
                                CyberSliderWidget balanceSlider = new CyberSliderWidget(
                                        childLeft, y, childWidth, 20,
                                        tr("jz.controls.opt.evt_balance"),
                                        (cfg.getEventBalance(evt) + 1.0f) * 0.5f,
                                        v -> formatStereoBalance(snapCenterBalance(v.floatValue() * 2.0f - 1.0f)),
                                        v -> cfg.setEventBalance(evt, snapCenterBalance(v.floatValue() * 2.0f - 1.0f)),
                                        tr("jz.controls.opt.evt_balance.desc"),
                                        null
                                ).withMarkers(
                                        new double[]{0.5},
                                        new int[]{JZVideoPalette.PALETTE_8D8477}
                                );
                                rumbleControlledWidgets.add(balanceSlider);
                                return balanceSlider;
                            },
                            y -> {
                                CyberInlineActionButton testBtn = new CyberInlineActionButton(
                                        childLeft, y, childWidth, 20,
                                        () -> buildTestButtonLabel(evt),
                                        () -> {
                                            if (cfg.isSdl3ApiSelected() && cfg.hapticsEnabled) {
                                                gamepad.testHapticEvent(evt);
                                                this.actionToast = tr("jz.controls.toast.tested", tr("jz.controls.evt." + evt.configKey));
                                            }
                                        },
                                        tr("jz.controls.opt.test_rumble.desc")
                                );
                                rumbleControlledWidgets.add(testBtn);
                                return testBtn;
                            }
                    )
            );
        }

        syncRumbleWidgetLockStates();
    }

    private List<WidgetAtYFactory> buildBindingFactories(int childLeft, int childWidth, GamepadAction... actions) {
        List<WidgetAtYFactory> list = new ArrayList<>(actions.length);
        for (GamepadAction action : actions) {
            list.add(y -> createBindingRow(childLeft, y, childWidth, action));
        }
        return list;
    }

    private void buildKeyboardBindingsTab(int contentLeft, int contentWidth, int childLeft, int childWidth, int rowH, int[] cursorY) {
        if (options == null || options.keyMappings == null) {
            return;
        }
        Map<String, List<KeyMapping>> byCategory = new LinkedHashMap<>();
        KeyMapping[] sorted = options.keyMappings.clone();
        Arrays.sort(sorted);
        for (KeyMapping km : sorted) {
            byCategory.computeIfAbsent(km.getCategory(), k -> new ArrayList<>()).add(km);
        }

        // Top reset group
        addTreeGroup(
                "ctrl_kb_actions",
                tr("jz.controls.grp.kb_actions"),
                () -> tr("jz.controls.grp.kb_actions.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                List.of(y -> new CyberInlineActionButton(
                        childLeft, y, childWidth, 20,
                        () -> tr("jz.controls.opt.reset_kb_defaults"),
                        () -> {
                            waitingForKeyMapping = null;
                            for (KeyMapping km : options.keyMappings) {
                                km.setKey(km.getDefaultKey());
                            }
                            KeyMapping.resetMapping();
                            this.actionToast = tr("jz.controls.toast.kb_reset_done");
                        },
                        tr("jz.controls.opt.reset_kb_defaults.desc")
                ))
        );

        int idx = 0;
        for (Map.Entry<String, List<KeyMapping>> entry : byCategory.entrySet()) {
            String catKey = entry.getKey();
            String catLabel = Component.translatable(catKey).getString();
            List<KeyMapping> kms = entry.getValue();
            List<WidgetAtYFactory> factories = new ArrayList<>(kms.size());
            for (KeyMapping km : kms) {
                factories.add(y -> new CyberKeyboardBindingWidget(
                        childLeft, y, childWidth, 20,
                        km,
                        () -> waitingForKeyMapping == km,
                        () -> {
                            waitingForAction = null;
                            gamepad.cancelCaptureBinding();
                            waitingForKeyMapping = km;
                        },
                        tr("jz.controls.kb_bind_desc", Component.translatable(km.getName()).getString())
                ));
            }
            addTreeGroup(
                    "ctrl_kb_cat_" + catKey,
                    catLabel,
                    () -> catLabel,
                    idx < 2,
                    contentLeft,
                    contentWidth,
                    rowH,
                    cursorY,
                    factories
            );
            idx++;
        }
    }

    private String localizedActionName(GamepadAction action) {
        return tr("jz.controls.act." + action.name().toLowerCase(Locale.ROOT));
    }

    private String buildTestButtonLabel(HapticEvent evt) {
        if (!cfg.isSdl3ApiSelected()) {
            return tr("jz.controls.test_locked_glfw");
        }
        if (!cfg.hapticsEnabled) {
            return tr("jz.controls.test_locked_disabled");
        }
        int pct = Math.round(cfg.getEventIntensity(evt) * 100.0f);
        String bal = formatStereoBalance(cfg.getEventBalance(evt));
        return tr("jz.controls.test_rumble_fmt", pct + "%", bal);
    }

    private void buildGamepadBindingsTab(int contentLeft, int contentWidth, int childLeft, int childWidth, int rowH, int[] cursorY) {
        addTreeGroup(
                "ctrl_binds_combat",
                tr("jz.controls.grp.binds_combat"),
                () -> tr("jz.controls.grp.binds_combat.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                buildBindingFactories(childLeft, childWidth,
                        GamepadAction.ATTACK,
                        GamepadAction.USE_ITEM,
                        GamepadAction.INTERACT,
                        GamepadAction.JUMP,
                        GamepadAction.SNEAK,
                        GamepadAction.SPRINT,
                        GamepadAction.SWAP_OFFHAND
                )
        );

        addTreeGroup(
                "ctrl_binds_inventory",
                tr("jz.controls.grp.binds_inventory"),
                () -> tr("jz.controls.grp.binds_inventory.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                buildBindingFactories(childLeft, childWidth,
                        GamepadAction.INVENTORY,
                        GamepadAction.HOTBAR_PREV,
                        GamepadAction.HOTBAR_NEXT,
                        GamepadAction.DROP_ITEM,
                        GamepadAction.PICK_BLOCK
                )
        );

        addTreeGroup(
                "ctrl_binds_system",
                tr("jz.controls.grp.binds_system"),
                () -> tr("jz.controls.grp.binds_system.desc"),
                true,
                contentLeft,
                contentWidth,
                rowH,
                cursorY,
                Arrays.asList(
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.PERSPECTIVE),
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.PAUSE_MENU),
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.CHAT),
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.TELEMETRY_F3),
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.PLAYER_LIST),
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.GUI_CLICK),
                        y -> createBindingRow(childLeft, y, childWidth, GamepadAction.GUI_BACK),
                        y -> new CyberInlineActionButton(
                                childLeft, y, childWidth, 20,
                                () -> tr("jz.controls.opt.reset_defaults"),
                                () -> {
                                    waitingForAction = null;
                                    gamepad.cancelCaptureBinding();
                                    cfg.resetBindingsToDefaults();
                                    cfg.resetHapticsToDefaults();
                                    this.actionToast = tr("jz.controls.toast.reset_done");
                                },
                                tr("jz.controls.opt.reset_defaults.desc")
                        )
                )
        );
    }

    private String formatStereoBalance(float balance) {
        float b = Math.max(-1.0f, Math.min(1.0f, balance));
        if (Math.abs(b) < 0.02f) {
            return tr("jz.controls.balance.center");
        }
        int sidePct = Math.round(Math.abs(b) * 100.0f);
        if (b < 0.0f) {
            return tr("jz.controls.balance.left", sidePct, String.format(Locale.ROOT, "%.2f", b));
        }
        return tr("jz.controls.balance.right", sidePct, String.format(Locale.ROOT, "+%.2f", b));
    }

    private void syncRumbleWidgetLockStates() {
        boolean sdlAllowed = cfg.isSdl3ApiSelected();
        for (int i = 0; i < rumbleControlledWidgets.size(); i++) {
            AbstractWidget w = rumbleControlledWidgets.get(i);
            if (i == 0) {
                w.active = sdlAllowed;
            } else {
                w.active = sdlAllowed && cfg.hapticsEnabled;
            }
        }
    }

    private CyberBindingWidget createBindingRow(int x, int y, int w, GamepadAction action) {
        return new CyberBindingWidget(
                x, y, w, 20,
                action,
                () -> waitingForAction == action,
                () -> {
                    waitingForKeyMapping = null;
                    waitingForAction = action;
                    gamepad.beginCaptureBinding();
                },
                tr("jz.controls.bind_desc", localizedActionName(action))
        );
    }

    private boolean isKeyMappingConflicting(KeyMapping target) {
        if (options == null || options.keyMappings == null || target == null || target.isUnbound()) {
            return false;
        }
        for (KeyMapping other : options.keyMappings) {
            if (other != target && target.same(other)) {
                return true;
            }
        }
        return false;
    }

    private void toggleGroup(String groupId, boolean defaultOpen) {
        boolean next = !isGroupExpanded(groupId, defaultOpen);
        GROUP_EXPANDED.put(groupId, next);
        for (TreeGroupRecord grp : activeTreeGroups) {
            if (grp.header().getGroupId().equals(groupId)) {
                grp.header().setExpanded(next);
                break;
            }
        }
    }

    private void addTreeGroup(
            String groupId,
            String title,
            Supplier<String> dynamicDescription,
            boolean defaultOpen,
            int contentLeft,
            int contentWidth,
            int rowH,
            int[] cursorY,
            List<WidgetAtYFactory> childFactories) {
        boolean expanded = isGroupExpanded(groupId, defaultOpen);
        CyberCollapsibleGroupWidget header = new CyberCollapsibleGroupWidget(
                contentLeft, cursorY[0], contentWidth, 21,
                groupId, title, childFactories.size(), expanded,
                () -> toggleGroup(groupId, defaultOpen),
                "", null
        );
        dynamicDescriptions.put(header, dynamicDescription);
        registerRightWidget(header);
        cursorY[0] += 25;

        List<AbstractWidget> children = new ArrayList<>(childFactories.size());
        for (WidgetAtYFactory factory : childFactories) {
            AbstractWidget child = factory.create(cursorY[0]);
            registerRightWidget(child);
            children.add(child);
            if (expanded) {
                cursorY[0] += rowH;
            }
        }
        cursorY[0] += expanded ? 4 : 2;
        activeTreeGroups.add(new TreeGroupRecord(header, children, rowH));
    }

    private int computeLeftPanelWidth() {
        return Math.max(176, (int) (this.width / 4.2f));
    }

    private void renderTreeConnectorsSkia(Skia2DRenderer skia) {
        int viewTop = 44;
        int viewBot = this.height - 10;

        for (TreeGroupRecord group : activeTreeGroups) {
            float eT = group.header().getExpandAnimationProgress();
            if (eT <= 0.05f || group.children().isEmpty()) continue;

            int trunkColor = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_003D7D, eT);
            int branchAccent = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_17458F, eT);
            int nodeDotColor = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_8D8477, eT);

            float trunkX = group.header().getTreeAnchorX();
            float trunkStartY = Math.max(viewTop + 1.0f, group.header().getTreeAnchorBottomY());
            float lastVisibleChildMidY = -1.0f;

            for (AbstractWidget child : group.children()) {
                if (!child.visible) continue;
                float childMidY = child.getY() + child.getHeight() * 0.5f;
                if (childMidY >= viewTop && childMidY <= viewBot) {
                    lastVisibleChildMidY = Math.max(lastVisibleChildMidY, childMidY);
                }
            }
            if (lastVisibleChildMidY < trunkStartY) continue;

            skia.drawVectorLine(trunkX, trunkStartY, trunkX, lastVisibleChildMidY, trunkColor, 1.55f);
            for (AbstractWidget child : group.children()) {
                if (!child.visible) continue;
                float childMidY = child.getY() + child.getHeight() * 0.5f;
                if (childMidY < viewTop || childMidY > viewBot) continue;

                float branchEndX = child.getX() - 2.0f;
                skia.drawVectorLine(trunkX, childMidY, branchEndX, childMidY, branchAccent, 1.35f);
                skia.drawVectorCircle(trunkX, childMidY, 1.6f, nodeDotColor, 0, 0f);
            }
        }
    }

    private void updateAnimatedLayout(float dtSec) {
        int yCursor = 48;
        int viewTop = 44;
        int viewBot = this.height - 10;

        int totalAnimatedH = 0;
        for (TreeGroupRecord grp : activeTreeGroups) {
            grp.header().advanceExpandAnimation(dtSec);
            float eT = grp.header().getExpandAnimationProgress();
            int childrenSpan = Math.round(grp.children().size() * grp.rowH() * eT);
            totalAnimatedH += 25 + childrenSpan + (eT > 0.5f ? 4 : 2);
        }
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalAnimatedH - visibleRowsH);
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, this.scrollOffset));
        this.visualScrollOffset = JZUiAnimator.approach(this.visualScrollOffset, (float) this.scrollOffset, dtSec, 18.0f);
        int scrollPx = Math.round(this.visualScrollOffset);

        for (TreeGroupRecord grp : activeTreeGroups) {
            CyberCollapsibleGroupWidget hdr = grp.header();
            float eT = hdr.getExpandAnimationProgress();
            int hdrY = yCursor - scrollPx;
            hdr.setY(hdrY);
            boolean hdrInside = (hdrY >= viewTop - 2) && (hdrY + hdr.getHeight() <= viewBot + 2);
            hdr.visible = hdrInside;
            hdr.active = hdrInside;
            yCursor += 25;

            int childCount = grp.children().size();
            int fullSpan = childCount * grp.rowH();
            int revealSpan = Math.round(fullSpan * eT);
            int groupRevealBottom = yCursor + revealSpan;

            for (int c = 0; c < childCount; c++) {
                AbstractWidget child = grp.children().get(c);
                int naturalChildY = yCursor + c * grp.rowH();
                int slideOffset = Math.round((1.0f - eT) * Math.min(18.0f, (c + 1) * 5.0f));
                int animBaseY = naturalChildY - slideOffset;
                int childY = animBaseY - scrollPx;
                child.setY(childY);

                boolean revealed = eT >= 0.08f && (animBaseY + child.getHeight() - 4 <= groupRevealBottom);
                boolean inside = revealed && (childY >= viewTop - 2) && (childY + child.getHeight() <= viewBot + 2);
                child.visible = inside;
                boolean canInteract = inside && eT >= 0.45f;
                if (rumbleControlledWidgets.contains(child)) {
                    boolean sdlOk = cfg.isSdl3ApiSelected();
                    boolean isMasterSwitch = (!rumbleControlledWidgets.isEmpty() && rumbleControlledWidgets.get(0) == child);
                    child.active = canInteract && (isMasterSwitch ? sdlOk : (sdlOk && cfg.hapticsEnabled));
                } else {
                    child.active = canInteract;
                }
            }
            yCursor += revealSpan + (eT > 0.5f ? 4 : 2);
        }
    }

    private String resolveWidgetDescription(AbstractWidget widget) {
        Supplier<String> dynamic = dynamicDescriptions.get(widget);
        if (dynamic != null) {
            return dynamic.get();
        }
        if (widget instanceof CyberInlineActionButton btn) {
            return btn.getDescription();
        }
        if (widget instanceof CyberBindingWidget bw) {
            return bw.getDescription();
        }
        if (widget instanceof CyberKeyboardBindingWidget kbw) {
            return kbw.getDescription();
        }
        return JZRichTooltipRenderer.defaultWidgetDescription(widget);
    }

    private void registerRightWidget(AbstractWidget widget) {
        addRenderableWidget(widget);
        rightWidgets.add(widget);
        if (widget instanceof CyberDropdownWidget cdw) {
            openDropdowns.add(cdw);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (waitingForAction != null) {
            GamepadBinding captured = gamepad.pollCapturedBinding();
            if (captured != null) {
                cfg.setBinding(waitingForAction, captured);
                this.actionToast = localizedActionName(waitingForAction) + " -> " + captured.displayName;
                waitingForAction = null;
            }
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (waitingForKeyMapping != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                waitingForKeyMapping.setKey(InputConstants.UNKNOWN);
            } else {
                waitingForKeyMapping.setKey(InputConstants.getKey(keyCode, scanCode));
            }
            KeyMapping.resetMapping();
            this.actionToast = Component.translatable(waitingForKeyMapping.getName()).getString()
                    + " -> " + waitingForKeyMapping.getTranslatedKeyMessage().getString();
            waitingForKeyMapping = null;
            return true;
        }
        if (waitingForAction != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                gamepad.cancelCaptureBinding();
                waitingForAction = null;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_DELETE || keyCode == GLFW.GLFW_KEY_BACKSPACE) {
                gamepad.cancelCaptureBinding();
                cfg.setBinding(waitingForAction, GamepadBinding.UNBOUND);
                waitingForAction = null;
                return true;
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen() && drop.mouseScrolled(mouseX, mouseY, delta)) {
                return true;
            }
        }
        if (mouseX > computeLeftPanelWidth() && maxScroll > 0) {
            for (CyberDropdownWidget drop : openDropdowns) {
                drop.setOpen(false);
            }
            int next = (int) Math.round(scrollOffset - delta * 24.0);
            scrollOffset = Math.max(0, Math.min(maxScroll, next));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (waitingForKeyMapping != null) {
            waitingForKeyMapping.setKey(InputConstants.Type.MOUSE.getOrCreate(button));
            KeyMapping.resetMapping();
            this.actionToast = Component.translatable(waitingForKeyMapping.getName()).getString()
                    + " -> " + waitingForKeyMapping.getTranslatedKeyMessage().getString();
            waitingForKeyMapping = null;
            return true;
        }
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen()) {
                drop.mouseClicked(mouseX, mouseY, button);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        long nowNanos = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastLayoutAnimNanos, nowNanos);
        lastLayoutAnimNanos = nowNanos;
        updateAnimatedLayout(dtSec);

        int leftWidth = computeLeftPanelWidth();
        String[] categories = localizedCategories();
        String[] actions = localizedActions();
        String leftOverview = tr("jz.controls.cat_overview." + activeCategory);

        List<GlfwGamepadManager.ConnectedController> ctrls = gamepad.listConnectedControllers();
        if (!ctrls.isEmpty() && gamepad.getActiveSlot() < 0) {
            gamepad.scanActiveController();
        }
        int motorCount = gamepad.getActiveMotorCount();
        String apiBadge = cfg.isSdl3ApiSelected()
                ? (motorCount > 0 ? ("SDL3 " + motorCount + "M") : (gamepad.isHapticsSupported() ? "SDL3 Haptics" : "SDL3"))
                : "GLFW (No Rumble)";
        String ctrlBadge = ctrls.isEmpty()
                ? tr("jz.controls.badge.no_pad")
                : ("#" + (Math.max(0, gamepad.getActiveSlot()) + 1) + " " + gamepad.getActiveControllerName());

        String rightDetail;
        if (waitingForKeyMapping != null) {
            rightDetail = tr("jz.controls.kb_capture_prompt", Component.translatable(waitingForKeyMapping.getName()).getString());
        } else if (waitingForAction != null) {
            rightDetail = tr("jz.controls.capture_prompt", localizedActionName(waitingForAction));
        } else if (actionToast != null) {
            rightDetail = actionToast;
        } else {
            rightDetail = categories[activeCategory] + "  [" + apiBadge + " | " + ctrlBadge + "]";
        }

        JZRichTooltipRenderer.updateHoverFromWidgets(
                hoverTracker, rightWidgets, openDropdowns, this::resolveWidgetDescription, mouseX, mouseY);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.controls.title"), tr("jz.menu.workspace"), rightDetail,
                    categories, activeCategory, leftOverview, actions, mouseX, mouseY);
            renderTreeConnectorsSkia(skia);
            super.render(guiGraphics, mouseX, mouseY, partialTick);
            JZMenuChrome.renderScrollbarSkia(skia, this.width, this.height, Math.round(visualScrollOffset), maxScroll);
            for (CyberDropdownWidget drop : openDropdowns) {
                drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
            }
            JZRichTooltipRenderer.renderOverlayIfReady(
                    skia, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
            return;
        }

        JZMenuChrome.renderFallbackChrome(
                guiGraphics, this.font, this.width, this.height, leftWidth,
                tr("jz.controls.title"), tr("jz.menu.workspace"), rightDetail,
                categories, activeCategory, leftOverview, actions);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
        JZRichTooltipRenderer.renderOverlayIfReady(
                null, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
    }

    public void switchCategory(int delta) {
        this.waitingForAction = null;
        this.waitingForKeyMapping = null;
        this.gamepad.cancelCaptureBinding();
        int count = localizedCategories().length;
        int next = (this.activeCategory + delta) % count;
        if (next < 0) next += count;
        if (next != this.activeCategory) {
            this.activeCategory = next;
            this.scrollOffset = 0;
            this.visualScrollOffset = 0.0f;
            this.actionToast = null;
            rebuildUI();
        }
    }

    public void gamepadSaveAndExit() {
        saveAllConfigs();
        gamepad.cancelCaptureBinding();
        waitingForAction = null;
        waitingForKeyMapping = null;
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    public void gamepadResetAll() {
        waitingForAction = null;
        waitingForKeyMapping = null;
        gamepad.cancelCaptureBinding();
        cfg.resetBindingsToDefaults();
        cfg.resetHapticsToDefaults();
        if (options != null && options.keyMappings != null) {
            for (KeyMapping km : options.keyMappings) {
                km.setKey(km.getDefaultKey());
            }
            KeyMapping.resetMapping();
        }
        this.actionToast = tr("jz.controls.toast.reset_done");
        rebuildUI();
    }

    public void gamepadNavigateDpad(int dx, int dy, double mx, double my) {
        AbstractWidget hovered = findRightWidgetAt(mx, my);
        if (dx != 0 && hovered != null && hovered.active) {
            if (hovered instanceof CyberSliderWidget slider) {
                slider.setNormalizedValue(slider.getNormalizedValue() + dx * 0.05);
                return;
            }
            if (hovered instanceof CyberSwitchWidget sw) {
                sw.onClick(mx, my);
                return;
            }
            if (hovered instanceof CyberDropdownWidget drop) {
                drop.cycleOption(dx);
                return;
            }
        }
        if (dy != 0 && !rightWidgets.isEmpty()) {
            List<AbstractWidget> navList = new ArrayList<>();
            for (AbstractWidget w : rightWidgets) {
                if (w.active || w.visible) navList.add(w);
            }
            if (navList.isEmpty()) return;
            int idx = (hovered != null) ? navList.indexOf(hovered) : -1;
            int nextIdx = (idx < 0) ? (dy > 0 ? 0 : navList.size() - 1) : Math.floorMod(idx + dy, navList.size());
            AbstractWidget target = navList.get(nextIdx);
            int viewTop = 44;
            int viewBot = this.height - 12;
            if (target.getY() < viewTop) {
                scrollOffset = Math.max(0, scrollOffset - (viewTop - target.getY() + 8));
                updateAnimatedLayout(0.0f);
            } else if (target.getY() + target.getHeight() > viewBot) {
                scrollOffset = Math.min(maxScroll, scrollOffset + (target.getY() + target.getHeight() - viewBot + 8));
                updateAnimatedLayout(0.0f);
            }
            this.setFocused(target);
            if (minecraft != null && minecraft.getWindow() != null) {
                double guiScale = Math.max(1.0, minecraft.getWindow().getGuiScale());
                double tx = (target.getX() + target.getWidth() * 0.5) * guiScale;
                double ty = (target.getY() + target.getHeight() * 0.5) * guiScale;
                gamepad.setCursorPosSynthetic(minecraft.getWindow().getWindow(), tx, ty);
            }
        }
    }

    public void gamepadActivateR3(double mx, double my) {
        AbstractWidget hovered = findRightWidgetAt(mx, my);
        if (hovered instanceof CyberCollapsibleGroupWidget || hovered instanceof CyberInlineActionButton) {
            hovered.onClick(mx, my);
        }
    }

    private AbstractWidget findRightWidgetAt(double mx, double my) {
        for (AbstractWidget w : rightWidgets) {
            if (w.visible && mx >= w.getX() && mx < w.getX() + w.getWidth()
                    && my >= w.getY() && my < w.getY() + w.getHeight()) {
                return w;
            }
        }
        return null;
    }

    @Override
    public void onClose() {
        waitingForAction = null;
        waitingForKeyMapping = null;
        gamepad.cancelCaptureBinding();
        cfg.restoreSnapshot(savedSnapshot);
        restoreMcSnapshot(savedMcSnapshot);
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @FunctionalInterface
    private interface WidgetAtYFactory {
        AbstractWidget create(int y);
    }

    private record TreeGroupRecord(CyberCollapsibleGroupWidget header, List<AbstractWidget> children, int rowH) {
    }

    private record McControlSnapshot(
            double sensitivity,
            boolean invertYMouse,
            double mouseWheelSensitivity,
            boolean discreteMouseScroll,
            boolean rawMouseInput,
            boolean toggleCrouch,
            boolean toggleSprint,
            boolean autoJump,
            boolean touchscreen,
            boolean operatorItemsTab,
            Map<KeyMapping, InputConstants.Key> keyMap
    ) {
    }

    private static final class HitboxButton extends Button {
        HitboxButton(int x, int y, int w, int h, String label, OnPress onPress) {
            super(x, y, w, h, Component.literal(label), onPress, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        }
    }

    private static final class CyberInlineActionButton extends AbstractWidget {
        private final Supplier<String> labelSupplier;
        private final Runnable onPress;
        private final String description;
        private float hoverAnim = 0.0f;
        private long lastAnimNanos = 0L;

        CyberInlineActionButton(int x, int y, int w, int h, Supplier<String> labelSupplier, Runnable onPress, String description) {
            super(x, y, w, h, Component.empty());
            this.labelSupplier = labelSupplier;
            this.onPress = onPress;
            this.description = description;
        }

        public String getDescription() {
            return description;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            if (this.active && onPress != null) {
                onPress.run();
            }
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            long now = System.nanoTime();
            float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
            lastAnimNanos = now;

            boolean enabled = this.active;
            boolean hovered = enabled && isHoveredOrFocused();
            hoverAnim = JZUiAnimator.approach(hoverAnim, hovered ? 1.0f : 0.0f, dtSec, 15.0f);
            float hT = JZUiAnimator.smoothstep(hoverAnim);

            int fillCol = enabled
                    ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_00285F, hT)
                    : JZVideoPalette.PALETTE_484336;
            int borderCol = enabled
                    ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_003D7D, 0xFF0080FF, hT)
                    : JZVideoPalette.PALETTE_585349;
            int textCol = enabled ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_696259;

            String text = labelSupplier.get();
            Skia2DRenderer skia = Skia2DRenderer.getInstance();
            if (skia.isVectorUiReady()) {
                skia.drawVectorCard(getX(), getY(), getWidth(), getHeight(), 4.0f,
                        fillCol, borderCol, 1.0f + 0.35f * hT, false);
                String fit = skia.truncateToWidth(text, getWidth() - 14.0f, true);
                skia.drawCenteredText(fit, getX() + getWidth() * 0.5f, getY() + (getHeight() - 8.0f) * 0.5f,
                        textCol, hovered, true);
                return;
            }
            guiGraphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), fillCol);
            guiGraphics.renderOutline(getX(), getY(), getWidth(), getHeight(), borderCol);
            guiGraphics.drawCenteredString(Minecraft.getInstance().font, text,
                    getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, textCol);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
            defaultButtonNarrationText(narrationElementOutput);
        }
    }

    private final class CyberBindingWidget extends AbstractWidget {
        private final GamepadAction action;
        private final Supplier<Boolean> isWaiting;
        private final Runnable onStartCapture;
        private final String description;
        private float hoverAnim = 0.0f;
        private long lastAnimNanos = 0L;

        CyberBindingWidget(int x, int y, int w, int h, GamepadAction action,
                           Supplier<Boolean> isWaiting, Runnable onStartCapture, String description) {
            super(x, y, w, h, Component.empty());
            this.action = action;
            this.isWaiting = isWaiting;
            this.onStartCapture = onStartCapture;
            this.description = description;
        }

        public String getDescription() {
            return description;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            if (this.active && onStartCapture != null) {
                onStartCapture.run();
            }
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            long now = System.nanoTime();
            float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
            lastAnimNanos = now;

            boolean waiting = isWaiting.get();
            boolean hovered = this.active && isHoveredOrFocused();
            hoverAnim = JZUiAnimator.approach(hoverAnim, (hovered || waiting) ? 1.0f : 0.0f, dtSec, 15.0f);
            float hT = JZUiAnimator.smoothstep(hoverAnim);

            int rowBg = JZUiAnimator.lerpArgb(
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00082E, 150),
                    JZVideoPalette.PALETTE_000E3C, hT);
            int rowBorder = waiting
                    ? 0xFF0080FF
                    : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_003D7C, hT);

            GamepadBinding current = cfg.getBinding(action);
            String badgeText = waiting ? tr("jz.controls.press_gamepad_key") : current.displayName;
            int badgeFill = waiting ? JZVideoPalette.PALETTE_00337C
                    : (current == GamepadBinding.UNBOUND ? JZVideoPalette.PALETTE_484336 : JZVideoPalette.PALETTE_001D45);
            int badgeBorder = waiting ? 0xFF0080FF : JZVideoPalette.PALETTE_133A72;

            renderBindingRow(guiGraphics, localizedActionName(action), badgeText, rowBg, rowBorder, badgeFill, badgeBorder, hovered, waiting);
        }

        private void renderBindingRow(GuiGraphics guiGraphics, String leftText, String badgeText,
                                      int rowBg, int rowBorder, int badgeFill, int badgeBorder, boolean hovered, boolean waiting) {
            float badgeW = Math.min(138.0f, Math.max(92.0f, getWidth() * 0.42f));
            float badgeX = getX() + getWidth() - badgeW - 4.0f;
            float badgeY = getY() + 2.0f;
            float badgeH = getHeight() - 4.0f;

            Skia2DRenderer skia = Skia2DRenderer.getInstance();
            if (skia.isVectorUiReady()) {
                skia.drawVectorCard(getX(), getY(), getWidth(), getHeight(), 4.0f,
                        rowBg, rowBorder, waiting ? 1.4f : (0.95f + 0.25f * hoverAnim), false);
                String leftLabel = skia.truncateToWidth(leftText, getWidth() - badgeW - 18.0f, true);
                skia.drawText(leftLabel, getX() + 8.0f, getY() + (getHeight() - 8.0f) * 0.5f,
                        JZVideoPalette.PALETTE_8D8477, hovered || waiting, true);

                skia.drawVectorCard(badgeX, badgeY, badgeW, badgeH, 3.5f, badgeFill, badgeBorder, 1.0f, false);
                String fitBadge = skia.truncateToWidth(badgeText, badgeW - 8.0f, true);
                skia.drawCenteredText(fitBadge, badgeX + badgeW * 0.5f, badgeY + (badgeH - 8.0f) * 0.5f,
                        JZVideoPalette.PALETTE_8D8477, waiting, true);
                return;
            }

            guiGraphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), rowBg);
            guiGraphics.renderOutline(getX(), getY(), getWidth(), getHeight(), rowBorder);
            guiGraphics.drawString(Minecraft.getInstance().font, leftText,
                    getX() + 8, getY() + (getHeight() - 8) / 2, JZVideoPalette.PALETTE_8D8477, true);
            guiGraphics.fill((int) badgeX, (int) badgeY, (int) (badgeX + badgeW), (int) (badgeY + badgeH), badgeFill);
            guiGraphics.renderOutline((int) badgeX, (int) badgeY, (int) badgeW, (int) badgeH, badgeBorder);
            guiGraphics.drawCenteredString(Minecraft.getInstance().font, badgeText,
                    (int) (badgeX + badgeW * 0.5f), (int) (badgeY + (badgeH - 8) * 0.5f), JZVideoPalette.PALETTE_8D8477);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
            defaultButtonNarrationText(narrationElementOutput);
        }
    }

    private final class CyberKeyboardBindingWidget extends AbstractWidget {
        private final KeyMapping keyMapping;
        private final Supplier<Boolean> isWaiting;
        private final Runnable onStartCapture;
        private final String description;
        private float hoverAnim = 0.0f;
        private long lastAnimNanos = 0L;

        CyberKeyboardBindingWidget(int x, int y, int w, int h, KeyMapping keyMapping,
                                   Supplier<Boolean> isWaiting, Runnable onStartCapture, String description) {
            super(x, y, w, h, Component.empty());
            this.keyMapping = keyMapping;
            this.isWaiting = isWaiting;
            this.onStartCapture = onStartCapture;
            this.description = description;
        }

        public String getDescription() {
            return description;
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            if (this.active && onStartCapture != null) {
                onStartCapture.run();
            }
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            long now = System.nanoTime();
            float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
            lastAnimNanos = now;

            boolean waiting = isWaiting.get();
            boolean conflict = !waiting && isKeyMappingConflicting(keyMapping);
            boolean hovered = this.active && isHoveredOrFocused();
            hoverAnim = JZUiAnimator.approach(hoverAnim, (hovered || waiting) ? 1.0f : 0.0f, dtSec, 15.0f);
            float hT = JZUiAnimator.smoothstep(hoverAnim);

            int rowBg = JZUiAnimator.lerpArgb(
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00082E, 150),
                    JZVideoPalette.PALETTE_000E3C, hT);
            int rowBorder = waiting ? 0xFF0080FF
                    : (conflict ? 0xFFB83A3A : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_003D7C, hT));

            String badgeText = waiting
                    ? tr("jz.controls.press_keyboard_key")
                    : keyMapping.getTranslatedKeyMessage().getString();
            int badgeFill = waiting ? JZVideoPalette.PALETTE_00337C
                    : (keyMapping.isUnbound() ? JZVideoPalette.PALETTE_484336
                    : (conflict ? 0xFF5A1C1C : JZVideoPalette.PALETTE_001D45));
            int badgeBorder = waiting ? 0xFF0080FF
                    : (conflict ? 0xFFE05252 : JZVideoPalette.PALETTE_133A72);

            String leftText = Component.translatable(keyMapping.getName()).getString();
            float badgeW = Math.min(138.0f, Math.max(92.0f, getWidth() * 0.42f));
            float badgeX = getX() + getWidth() - badgeW - 4.0f;
            float badgeY = getY() + 2.0f;
            float badgeH = getHeight() - 4.0f;

            Skia2DRenderer skia = Skia2DRenderer.getInstance();
            if (skia.isVectorUiReady()) {
                skia.drawVectorCard(getX(), getY(), getWidth(), getHeight(), 4.0f,
                        rowBg, rowBorder, waiting ? 1.4f : (0.95f + 0.25f * hT), false);
                String leftLabel = skia.truncateToWidth(leftText, getWidth() - badgeW - 18.0f, true);
                skia.drawText(leftLabel, getX() + 8.0f, getY() + (getHeight() - 8.0f) * 0.5f,
                        JZVideoPalette.PALETTE_8D8477, hovered || waiting, true);

                skia.drawVectorCard(badgeX, badgeY, badgeW, badgeH, 3.5f, badgeFill, badgeBorder, 1.0f, false);
                String fitBadge = skia.truncateToWidth(badgeText, badgeW - 8.0f, true);
                skia.drawCenteredText(fitBadge, badgeX + badgeW * 0.5f, badgeY + (badgeH - 8.0f) * 0.5f,
                        conflict ? 0xFFFFB0B0 : JZVideoPalette.PALETTE_8D8477, waiting, true);
                return;
            }

            guiGraphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), rowBg);
            guiGraphics.renderOutline(getX(), getY(), getWidth(), getHeight(), rowBorder);
            guiGraphics.drawString(Minecraft.getInstance().font, leftText,
                    getX() + 8, getY() + (getHeight() - 8) / 2, JZVideoPalette.PALETTE_8D8477, true);
            guiGraphics.fill((int) badgeX, (int) badgeY, (int) (badgeX + badgeW), (int) (badgeY + badgeH), badgeFill);
            guiGraphics.renderOutline((int) badgeX, (int) badgeY, (int) badgeW, (int) badgeH, badgeBorder);
            guiGraphics.drawCenteredString(Minecraft.getInstance().font, badgeText,
                    (int) (badgeX + badgeW * 0.5f), (int) (badgeY + (badgeH - 8) * 0.5f),
                    conflict ? 0xFFFFB0B0 : JZVideoPalette.PALETTE_8D8477);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
            defaultButtonNarrationText(narrationElementOutput);
        }
    }
}
