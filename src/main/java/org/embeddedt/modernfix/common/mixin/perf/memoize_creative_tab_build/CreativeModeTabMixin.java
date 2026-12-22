package org.embeddedt.modernfix.common.mixin.perf.memoize_creative_tab_build;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CreativeModeTab.class, remap = false)
public abstract class CreativeModeTabMixin {
    @Unique
    private static boolean MFIX$REBUILT_NON_CATEGORY = false;
    @Unique
    private CreativeModeTab.ItemDisplayParameters mfix$oldParameters;

    @Shadow(aliases = {"m_257962_"})
    public abstract CreativeModeTab.Type getType();

    @Inject(method = {"buildContents", "m_269498_"}, at = @At("HEAD"), cancellable = true)
    private void mfix$skipIfUnchanged(CreativeModeTab.ItemDisplayParameters parameters, CallbackInfo ci) {
        synchronized (CreativeModeTab.class) {
            if (mfix$oldParameters != null
                    && !mfix$oldParameters.needsUpdate(parameters.enabledFeatures(), parameters.hasPermissions(), parameters.holders())) {
                mfix$oldParameters = parameters;
                ci.cancel();
            }
        }
    }

    @Inject(method = {"buildContents", "m_269498_"}, at = @At("RETURN"))
    private void mfix$recordBuild(CreativeModeTab.ItemDisplayParameters parameters, CallbackInfo ci) {
        synchronized (CreativeModeTab.class) {
            if (this.getType() == CreativeModeTab.Type.CATEGORY) {
                if (MFIX$REBUILT_NON_CATEGORY) {
                    for (CreativeModeTab tab : BuiltInRegistries.CREATIVE_MODE_TAB) {
                        if (tab.getType() != CreativeModeTab.Type.CATEGORY) {
                            ((CreativeModeTabMixin) (Object) tab).mfix$oldParameters = null;
                        }
                    }
                    MFIX$REBUILT_NON_CATEGORY = false;
                }
            } else {
                MFIX$REBUILT_NON_CATEGORY = true;
            }
            mfix$oldParameters = parameters;
        }
    }
}
