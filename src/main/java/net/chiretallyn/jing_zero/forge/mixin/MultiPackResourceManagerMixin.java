package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.resource.JingZeroDominantPackResources;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/**
 * Guarantees that JingZero's built-in resources (both client assets and server data)
 * always sit at the very END (highest priority) of {@link MultiPackResourceManager}.
 * <p>
 * Even if another mod or a user resource pack is moved to the top of the Resource Packs
 * screen, JingZero's own resources unconditionally win on every lookup.
 */
@Mixin(value = MultiPackResourceManager.class, remap = false)
public abstract class MultiPackResourceManagerMixin {

    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static List<PackResources> jingZero$enforceAbsoluteDominance(List<PackResources> packs) {
        if (packs == null) {
            return null;
        }
        List<PackResources> reordered = new ArrayList<>(packs.size() + 1);
        List<PackResources> jzPacks = new ArrayList<>(2);
        boolean alreadyHasDominant = false;

        for (PackResources p : packs) {
            if (p == null) continue;
            String id = p.packId();
            if (JingZeroDominantPackResources.PACK_ID.equals(id)) {
                alreadyHasDominant = true;
                jzPacks.add(p);
            } else if (id != null && (id.equals("mod:jing_zero") || id.contains("jing_zero"))) {
                jzPacks.add(p);
            } else {
                reordered.add(p);
            }
        }

        reordered.addAll(jzPacks);
        if (!alreadyHasDominant) {
            JingZeroDominantPackResources dominant = JingZeroDominantPackResources.createOrNull(null);
            if (dominant != null) {
                reordered.add(dominant);
            }
        }
        return reordered;
    }
}
