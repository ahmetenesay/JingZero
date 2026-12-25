package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.core.jvm.JvmTopologyArgAdvisor;
import net.chiretallyn.jing_zero.safety.security.SecurityScanService;
import net.chiretallyn.jing_zero.ui.JvmArgsRequirementScreen;
import net.chiretallyn.jing_zero.ui.security.JZSecurityAlertScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;

/**
 * Enforces {@link JvmTopologyArgAdvisor} at initial Minecraft client startup.
 * <p>
 * Whenever the JVM was launched without JingZero's mandatory core + CPU-topology-tuned arguments,
 * attempting to enter the {@link TitleScreen} redirects cleanly onto the classic dirt-background
 * {@link JvmArgsRequirementScreen} (persisting {@code config/jing_zero_jvm_args.cache} and blocking
 * bypass until relaunched with the required arguments).
 */
@Mixin(value = Minecraft.class, remap = false)
public abstract class MinecraftStartupScreenMixin {

    @Shadow(aliases = {"f_91073_"})
    @Nullable
    public ClientLevel level;

    @Shadow(aliases = {"m_91152_"})
    public abstract void setScreen(@Nullable Screen guiScreen);

    @Inject(method = {"setScreen", "m_91152_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$enforceJvmTopologyArgsOnStartup(@Nullable Screen targetScreen, CallbackInfo ci) {
        if (targetScreen instanceof JvmArgsRequirementScreen || targetScreen instanceof JZSecurityAlertScreen) {
            return;
        }
        boolean isInitialMenu = (targetScreen instanceof TitleScreen)
                || (targetScreen == null && this.level == null);
        if (!isInitialMenu) {
            return;
        }
        JvmTopologyArgAdvisor.AuditResult audit = JvmTopologyArgAdvisor.getInstance().auditCurrentRuntime();
        if (!audit.compliant()) {
            ci.cancel();
            this.setScreen(new JvmArgsRequirementScreen(audit));
            return;
        }
        if (SecurityScanService.getInstance().shouldPresentStartupAlert()) {
            ci.cancel();
            this.setScreen(new JZSecurityAlertScreen(targetScreen instanceof TitleScreen ? targetScreen : new TitleScreen()));
        }
    }
}
