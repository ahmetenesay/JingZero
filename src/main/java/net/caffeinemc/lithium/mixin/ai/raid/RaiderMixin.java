package net.caffeinemc.lithium.mixin.ai.raid;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.Predicate;

/**
 * Caches {@link Raid#getLeaderBannerInstance()} instead of constructing fresh NBT banner compounds
 * on every raider banner pickup check.
 * Ported from CaffeineMC Lithium ({@code ai/raid}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = Raider.class, remap = false)
public abstract class RaiderMixin extends Entity {

    @Mutable
    @Shadow(aliases = {"f_37831_"})
    @Final
    static Predicate<ItemEntity> ALLOWED_ITEMS;

    @Unique
    private static volatile ItemStack LITHIUM_OMINOUS_BANNER_CACHE;

    static {
        ALLOWED_ITEMS = itemEntity -> !itemEntity.hasPickUpDelay() && itemEntity.isAlive()
                && ItemStack.matches(itemEntity.getItem(), lithium$getCachedBanner());
    }

    protected RaiderMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Unique
    private static ItemStack lithium$getCachedBanner() {
        ItemStack banner = LITHIUM_OMINOUS_BANNER_CACHE;
        if (banner == null) {
            banner = Raid.getLeaderBannerInstance();
            LITHIUM_OMINOUS_BANNER_CACHE = banner;
        }
        return banner;
    }

    @Redirect(
            method = {"pickUpItem", "m_7581_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/raid/Raid;getLeaderBannerInstance()Lnet/minecraft/world/item/ItemStack;"
            ),
            require = 0
    )
    private ItemStack lithium$getLeaderBannerFast() {
        return lithium$getCachedBanner();
    }
}
