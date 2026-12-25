package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.repair.DataRepairAiCoordinator;
import net.chiretallyn.jing_zero.ui.repair.JZWorldRepairScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Intercepts world entry in {@link WorldOpenFlows#loadLevel} to run JingZero's fast pre-load
 * corruption scan; if damaged {@code .dat} or {@code .mca} data is detected, presents
 * {@link JZWorldRepairScreen} so the player can interactively repair and recover chunks before loading.
 */
@Mixin(value = WorldOpenFlows.class, remap = false)
public abstract class WorldOpenFlowsMixin {

    @Unique
    private static final AtomicBoolean JZ_BYPASS_REPAIR_CHECK = new AtomicBoolean(false);

    @Shadow
    public abstract void loadLevel(Screen lastScreen, String levelName);

    @Inject(method = {"loadLevel", "m_233145_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onLoadLevelCheckCorruption(Screen lastScreen, String levelName, CallbackInfo ci) {
        if (JZ_BYPASS_REPAIR_CHECK.getAndSet(false) || levelName == null || levelName.isBlank()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getLevelSource() == null) {
            return;
        }
        try {
            Path worldPath = mc.getLevelSource().getBaseDir().resolve(levelName);
            DataRepairAiCoordinator.WorldCorruptionReport report =
                    DataRepairAiCoordinator.getInstance().scanWorldCorruption(worldPath);
            if (report.hasCorruption() || report.hasMissingModData()) {
                WorldOpenFlows self = (WorldOpenFlows) (Object) this;
                mc.setScreen(new JZWorldRepairScreen(lastScreen, levelName, report, () -> {
                    JZ_BYPASS_REPAIR_CHECK.set(true);
                    self.loadLevel(lastScreen, levelName);
                }));
                ci.cancel();
            }
        } catch (Throwable ignored) {
        }
    }
}
