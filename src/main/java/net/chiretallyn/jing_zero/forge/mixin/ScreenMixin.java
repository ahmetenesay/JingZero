package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.chiretallyn.jing_zero.safety.security.ServerThreatShield;
import net.chiretallyn.jing_zero.ui.security.JZSecurityAlertScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Screen.class, remap = false)
public class ScreenMixin {

    @Unique
    private long jz$screenRenderStartNs = 0L;

    @Unique
    private String jz$screenLabel = null;

    @Inject(method = {"handleComponentClicked", "m_5561_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$guardClickedUrl(Style style, CallbackInfoReturnable<Boolean> cir) {
        if (style == null) {
            return;
        }
        ClickEvent click = style.getClickEvent();
        if (click != null) {
            ClickEvent.Action action = click.getAction();
            String val = click.getValue();
            boolean blocked = false;
            if (action == ClickEvent.Action.OPEN_URL) {
                blocked = !ServerThreatShield.validateClickUrl(val);
            } else if ((action == ClickEvent.Action.RUN_COMMAND || action == ClickEvent.Action.COPY_TO_CLIPBOARD)
                    && val != null) {
                if (ServerThreatShield.containsJndiOrLookupExploit(val)) {
                    ServerThreatShield.neutralizeExploitLookups(val);
                    blocked = true;
                } else if (action == ClickEvent.Action.RUN_COMMAND
                        && !net.chiretallyn.jing_zero.safety.security.RuntimeExecutionGuard.allowCommandExecution(
                        java.util.List.of(val), "ChatClickEvent.RUN_COMMAND")) {
                    blocked = true;
                }
            }
            if (blocked) {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && !(mc.screen instanceof JZSecurityAlertScreen)) {
                    mc.setScreen(new JZSecurityAlertScreen(mc.screen));
                }
                cir.setReturnValue(false);
            }
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"))
    private void onRenderHead(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        if (this.jz$screenLabel == null) {
            this.jz$screenLabel = "2D::Screen::" + self.getClass().getSimpleName();
        }
        this.jz$screenRenderStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.JZ_UI_SKIA, this.jz$screenLabel);
        GlfwGamepadManager.getInstance().pollGuiFrameIfNeeded(Minecraft.getInstance());
        if (FontRouter.isBookOrSignScreen(self)) {
            FontRouter.pushContext(FontRouter.FontContext.BOOK_SIGN);
        } else if (self instanceof AbstractContainerScreen<?> || FontRouter.isInGameInteractionOrHud(self)) {
            FontRouter.pushContext(FontRouter.FontContext.CONTAINER);
        } else {
            FontRouter.pushContext(FontRouter.FontContext.MENU);
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("RETURN"))
    private void onRenderReturn(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        FontRouter.popContext();
        String lbl = (this.jz$screenLabel != null) ? this.jz$screenLabel : "2D::Screen::render";
        JzProfilerManager.getInstance().end(ProfilerDomain.JZ_UI_SKIA, this.jz$screenRenderStartNs, lbl);
    }
}
