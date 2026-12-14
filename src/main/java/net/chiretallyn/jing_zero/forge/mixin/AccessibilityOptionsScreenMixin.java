package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(value = AccessibilityOptionsScreen.class, remap = false)
public abstract class AccessibilityOptionsScreenMixin extends Screen {

    protected AccessibilityOptionsScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"), require = 0)
    private void jingZero$addButtonThemeOption(CallbackInfo ci) {
        JZVideoConfig cfg = JZVideoConfig.getInstance();
        List<Integer> values = List.of(0, 1, 2, 3);
        this.addRenderableWidget(
                CycleButton.<Integer>builder(val -> switch (val) {
                            case 1 -> Component.literal("Acacia Diamond");
                            case 2 -> Component.literal("Spruce Copper");
                            case 3 -> Component.literal("Vanilla");
                            default -> Component.literal("Beveled Stone");
                        })
                        .withValues(values)
                        .withInitialValue(Math.max(0, Math.min(3, cfg.genericButtonTheme)))
                        .create(this.width / 2 - 155, this.height - 52, 150, 20,
                                Component.literal("Buton Dokusu"),
                                (btn, val) -> {
                                    cfg.genericButtonTheme = val;
                                    cfg.save();
                                })
        );
    }
}
