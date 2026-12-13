package net.chiretallyn.jing_zero.ui.controls;

import com.mojang.blaze3d.platform.InputConstants;
import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.input.JZInputConfig.GamepadAction;
import net.chiretallyn.jing_zero.input.JZInputConfig.GamepadBinding;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * <h1>JZGamepadControlsScreen</h1>
 * Native Controls &amp; Gamepad Configuration Screen for JingZero's Panama GLFW 3.4 Input Subsystem.
 * <p>
 * Allows switching between <b>Keyboard &amp; Mouse</b>, <b>Gamepad</b>, and <b>Auto</b> input modes,
 * tuning analog deadzone, trigger threshold, look sensitivity, Y-invert, and raw mouse input,
 * viewing live connected GLFW controllers &amp; haptic backend status, and interactively rebinding
 * every {@link GamepadAction} by pressing any physical gamepad button or trigger.
 */
public final class JZGamepadControlsScreen extends OptionsSubScreen {

    private static final int VISIBLE_ROWS = 5;
    private final JZInputConfig cfg = JZInputConfig.getInstance();
    private final GlfwGamepadManager gamepad = GlfwGamepadManager.getInstance();
    private final Map<GamepadAction, Button> bindButtons = new EnumMap<>(GamepadAction.class);
    private GamepadAction waitingForAction = null;
    private int scrollRowOffset = 0;

    public JZGamepadControlsScreen(Screen lastScreen, Options options) {
        super(lastScreen, options, Component.literal("JingZero Girdi Aygıtı & Oyun Kumandası Ayarları (GLFW)"));
    }

    @Override
    protected void init() {
        gamepad.ensureInitialized();
        gamepad.scanActiveController();
        bindButtons.clear();

        int leftX = this.width / 2 - 155;
        int rightX = this.width / 2 + 5;
        int y = 38;

        // Row 0: Input Device Mode & Switch to Keyboard/Mouse Key Binds
        this.addRenderableWidget(Button.builder(
                Component.literal("Girdi Aygıtı: " + cfg.inputDeviceMode.displayName),
                btn -> {
                    cfg.inputDeviceMode = cfg.inputDeviceMode.next();
                    cfg.save();
                    btn.setMessage(Component.literal("Girdi Aygıtı: " + cfg.inputDeviceMode.displayName));
                }).bounds(leftX, y, 200, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("Klavye Tuşları..."),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new KeyBindsScreen(this, this.options));
                    }
                }).bounds(leftX + 206, y, 104, 20).build());
        y += 24;

        // Row 1: Raw Mouse Motion (Panama GLFW) + Invert Look Y
        this.addRenderableWidget(Button.builder(
                Component.literal("Ham Fare Girdisi (GLFW): " + (cfg.rawMouseInput ? "Açık" : "Kapalı")),
                btn -> {
                    cfg.rawMouseInput = !cfg.rawMouseInput;
                    cfg.save();
                    if (this.minecraft != null && this.minecraft.getWindow() != null) {
                        InputConstants.updateRawMouseInput(this.minecraft.getWindow().getWindow(), cfg.rawMouseInput);
                    }
                    btn.setMessage(Component.literal("Ham Fare Girdisi (GLFW): " + (cfg.rawMouseInput ? "Açık" : "Kapalı")));
                }).bounds(leftX, y, 150, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("Y Ekseni Ters: " + (cfg.invertLookY ? "Açık" : "Kapalı")),
                btn -> {
                    cfg.invertLookY = !cfg.invertLookY;
                    cfg.save();
                    btn.setMessage(Component.literal("Y Ekseni Ters: " + (cfg.invertLookY ? "Açık" : "Kapalı")));
                }).bounds(rightX, y, 150, 20).build());
        y += 24;

        // Row 2: Deadzone & Look Sensitivity step cyclers
        this.addRenderableWidget(Button.builder(
                Component.literal(String.format(Locale.ROOT, "Stick Ölü Bölge: %.0f%%", cfg.stickDeadzone * 100f)),
                btn -> {
                    float next = cfg.stickDeadzone + 0.04f;
                    cfg.stickDeadzone = (next > 0.36f) ? 0.08f : next;
                    cfg.save();
                    btn.setMessage(Component.literal(String.format(Locale.ROOT, "Stick Ölü Bölge: %.0f%%", cfg.stickDeadzone * 100f)));
                }).bounds(leftX, y, 150, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal(String.format(Locale.ROOT, "Bakış Hassasiyeti: %.2fx", cfg.lookSensitivity)),
                btn -> {
                    float next = cfg.lookSensitivity + 0.25f;
                    cfg.lookSensitivity = (next > 3.00f) ? 0.50f : next;
                    cfg.save();
                    btn.setMessage(Component.literal(String.format(Locale.ROOT, "Bakış Hassasiyeti: %.2fx", cfg.lookSensitivity)));
                }).bounds(rightX, y, 150, 20).build());
        y += 24;

        // Row 3: Trigger Threshold + SDL3 Haptics Toggle & Test + Scan Gamepad
        this.addRenderableWidget(Button.builder(
                Component.literal(String.format(Locale.ROOT, "Tetik: %.0f%%", cfg.triggerThreshold * 100f)),
                btn -> {
                    float next = cfg.triggerThreshold + 0.10f;
                    cfg.triggerThreshold = (next > 0.80f) ? 0.15f : next;
                    cfg.save();
                    btn.setMessage(Component.literal(String.format(Locale.ROOT, "Tetik: %.0f%%", cfg.triggerThreshold * 100f)));
                }).bounds(leftX, y, 98, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("Titreşim: " + (cfg.hapticsEnabled ? "Açık" : "Kapalı")),
                btn -> {
                    cfg.hapticsEnabled = !cfg.hapticsEnabled;
                    cfg.save();
                    if (cfg.hapticsEnabled) {
                        gamepad.triggerRumble(0.55f, 0.70f, 160);
                    }
                    btn.setMessage(Component.literal("Titreşim: " + (cfg.hapticsEnabled ? "Açık" : "Kapalı")));
                }).bounds(leftX + 102, y, 102, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("Tara / Test"),
                btn -> {
                    gamepad.scanActiveController();
                    gamepad.triggerRumble(0.65f, 0.85f, 200);
                    this.rebuildWidgets();
                }).bounds(leftX + 208, y, 102, 20).build());
        y += 30;

        // Rebindable Gamepad Actions Grid (2 columns x VISIBLE_ROWS, scrollable with Prev/Next page buttons)
        GamepadAction[] allActions = GamepadAction.values();
        int totalRows = (allActions.length + 1) / 2;
        int maxOffset = Math.max(0, totalRows - VISIBLE_ROWS);
        scrollRowOffset = Math.max(0, Math.min(maxOffset, scrollRowOffset));

        for (int row = 0; row < VISIBLE_ROWS; row++) {
            int dataRow = scrollRowOffset + row;
            int idxL = dataRow * 2;
            int idxR = idxL + 1;
            int rowY = y + row * 22;

            if (idxL < allActions.length) {
                GamepadAction act = allActions[idxL];
                Button b = Button.builder(formatActionLabel(act), btn -> startCapture(act))
                        .bounds(leftX, rowY, 150, 20).build();
                bindButtons.put(act, b);
                this.addRenderableWidget(b);
            }
            if (idxR < allActions.length) {
                GamepadAction act = allActions[idxR];
                Button b = Button.builder(formatActionLabel(act), btn -> startCapture(act))
                        .bounds(rightX, rowY, 150, 20).build();
                bindButtons.put(act, b);
                this.addRenderableWidget(b);
            }
        }

        // Bottom Bar: Page Up / Page Down / Reset All / Done
        int botY = this.height - 28;
        this.addRenderableWidget(Button.builder(Component.literal("▲ Yukarı"), btn -> {
            if (scrollRowOffset > 0) {
                scrollRowOffset--;
                this.rebuildWidgets();
            }
        }).bounds(leftX, botY, 62, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("▼ Aşağı"), btn -> {
            if (scrollRowOffset < maxOffset) {
                scrollRowOffset++;
                this.rebuildWidgets();
            }
        }).bounds(leftX + 66, botY, 62, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Sıfırla"), btn -> {
            waitingForAction = null;
            gamepad.cancelCaptureBinding();
            cfg.resetBindingsToDefaults();
            cfg.save();
            refreshBindLabels();
        }).bounds(leftX + 132, botY, 72, 20).build());

        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, btn -> this.onClose())
                .bounds(leftX + 208, botY, 102, 20).build());
    }

    private void startCapture(GamepadAction action) {
        this.waitingForAction = action;
        gamepad.beginCaptureBinding();
        refreshBindLabels();
    }

    private Component formatActionLabel(GamepadAction action) {
        if (action == waitingForAction) {
            return Component.literal("> " + action.label + ": [TUŞA BAS] <");
        }
        GamepadBinding b = cfg.getBinding(action);
        return Component.literal(action.label + ": " + b.displayName);
    }

    private void refreshBindLabels() {
        for (Map.Entry<GamepadAction, Button> e : bindButtons.entrySet()) {
            e.getValue().setMessage(formatActionLabel(e.getKey()));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (waitingForAction != null && gamepad.isCapturingBinding()) {
            GamepadBinding captured = gamepad.pollCapturedBinding();
            if (captured != null) {
                cfg.setBinding(waitingForAction, captured);
                cfg.save();
                waitingForAction = null;
                refreshBindLabels();
            }
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (waitingForAction != null) {
            if (keyCode == InputConstants.KEY_ESCAPE) {
                waitingForAction = null;
                gamepad.cancelCaptureBinding();
                refreshBindLabels();
                return true;
            }
            if (keyCode == InputConstants.KEY_DELETE || keyCode == InputConstants.KEY_BACKSPACE) {
                cfg.setBinding(waitingForAction, GamepadBinding.UNBOUND);
                cfg.save();
                waitingForAction = null;
                gamepad.cancelCaptureBinding();
                refreshBindLabels();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        int totalRows = (GamepadAction.values().length + 1) / 2;
        int maxOffset = Math.max(0, totalRows - VISIBLE_ROWS);
        int next = scrollRowOffset + (delta < 0 ? 1 : -1);
        next = Math.max(0, Math.min(maxOffset, next));
        if (next != scrollRowOffset) {
            scrollRowOffset = next;
            this.rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics);
        guiGraphics.drawCenteredString(this.font, this.title, this.width / 2, 10, 0xFFFFFF);

        // Live GLFW Controller + Haptic Status Bar
        List<GlfwGamepadManager.ConnectedController> ctrls = gamepad.listConnectedControllers();
        String status = ctrls.isEmpty()
                ? "Bağlı Kumanda Yok (USB/Bluetooth bağlayın) | " + gamepad.getHapticStatusLabel()
                : "Aktif: " + gamepad.getActiveControllerName() + " (Slot #" + (gamepad.getActiveSlot() + 1) + ") | " + gamepad.getHapticStatusLabel();
        guiGraphics.drawCenteredString(this.font, status, this.width / 2, 23, ctrls.isEmpty() ? 0xFFAAAA : 0x80FF90);

        if (waitingForAction != null) {
            guiGraphics.drawCenteredString(this.font,
                    "Kumandada bir tuşa veya tetiğe basın (İptal: ESC | Temizle: DEL)",
                    this.width / 2, this.height - 42, 0xFFFF55);
        }

        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        waitingForAction = null;
        gamepad.cancelCaptureBinding();
        cfg.save();
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.lastScreen);
        }
    }
}
