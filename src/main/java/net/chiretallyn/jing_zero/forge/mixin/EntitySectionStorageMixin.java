package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.SectionPos;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents {@link IllegalArgumentException} in {@code LongAVLTreeSet.subSet} when
 * {@link SectionPos#asLong(int, int, int)} wraps its 22-bit X/Z fields at extreme coordinates.
 */
@Mixin(value = EntitySectionStorage.class, remap = false)
public abstract class EntitySectionStorageMixin<T extends EntityAccess> {

    private static final int MAX_22BIT_SECTION = 2_097_151;

    @Inject(method = {"forEachAccessibleNonEmptySection", "m_188362_"}, at = @At("HEAD"), cancellable = true)
    private void onForEachAccessibleNonEmptySection(
            AABB box, AbortableIterationConsumer<EntitySection<T>> consumer, CallbackInfo ci) {
        int minSX = SectionPos.posToSectionCoord(box.minX - 2.0D);
        int maxSX = SectionPos.posToSectionCoord(box.maxX + 2.0D);
        int minSZ = SectionPos.posToSectionCoord(box.minZ - 2.0D);
        int maxSZ = SectionPos.posToSectionCoord(box.maxZ + 2.0D);
        if (minSX > maxSX || minSZ > maxSZ
                || Math.abs(minSX) > MAX_22BIT_SECTION || Math.abs(maxSX) > MAX_22BIT_SECTION
                || Math.abs(minSZ) > MAX_22BIT_SECTION || Math.abs(maxSZ) > MAX_22BIT_SECTION) {
            ci.cancel();
        }
    }
}
