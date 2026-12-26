package net.chiretallyn.jing_zero.compat.jei;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Official JEI plugin entry point for JingZero's Skia-themed JEI compatibility layer.
 */
@JeiPlugin
public final class JingZeroJeiPlugin implements IModPlugin {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-JeiPlugin");
    private static final ResourceLocation PLUGIN_UID = new ResourceLocation("jing_zero", "jei_skia_plugin");

    private static volatile IJeiRuntime activeRuntime;

    public static IJeiRuntime getActiveRuntime() {
        return activeRuntime;
    }

    @Override
    public ResourceLocation getPluginUid() {
        return PLUGIN_UID;
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        activeRuntime = jeiRuntime;
        JeiSkiaOverlayBridge.getInstance().setEnabled(true);
        LOGGER.info("[JingZero-JeiPlugin] JEI runtime attached — Acacia Bark & Dark Diamond Blue Skia theme active.");
    }

    @Override
    public void onRuntimeUnavailable() {
        activeRuntime = null;
    }
}
