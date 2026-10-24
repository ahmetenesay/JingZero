package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin patch for {@link AbstractVillager} (Villagers and Wandering Traders).
 * <p>
 * Causes merchants to drop their currently available in-stock trading wares upon death.
 * Excludes exhausted trades (out-of-stock) and un-unlocked future level trades.
 */
@Mixin(value = AbstractVillager.class, remap = false)
public abstract class AbstractVillagerMixin {

    @Shadow public abstract MerchantOffers getOffers();

    @Inject(method = {"die", "m_6667_"}, at = @At("HEAD"))
    private void onTraderDeathDropStock(DamageSource damageSource, CallbackInfo ci) {
        AbstractVillager self = (AbstractVillager) (Object) this;
        if (self.level().isClientSide()) {
            return;
        }

        MerchantOffers merchantOffers = this.getOffers();
        if (merchantOffers == null || merchantOffers.isEmpty()) {
            return;
        }

        for (MerchantOffer offer : merchantOffers) {
            if (offer.isOutOfStock()) {
                continue;
            }
            int remainingStock = offer.getMaxUses() - offer.getUses();
            if (remainingStock <= 0) {
                continue;
            }
            ItemStack result = offer.getResult();
            if (result.isEmpty()) {
                continue;
            }

            int totalCount = remainingStock * result.getCount();
            while (totalCount > 0) {
                int dropCount = Math.min(totalCount, result.getMaxStackSize());
                ItemStack dropStack = result.copyWithCount(dropCount);
                self.spawnAtLocation(dropStack);
                totalCount -= dropCount;
            }
        }
    }
}
