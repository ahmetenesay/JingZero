package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.stats.Stats;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.ForgeEventFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Directly rewrites {@link Player#tick()} via {@code @Overwrite} to expand the per-tick horizontal
 * position clamp from {@code ±29,999,999} blocks to {@code ±10^18} blocks without {@code @ModifyConstant}.
 */
@Mixin(value = Player.class, remap = false)
public abstract class PlayerBoundaryMixin extends LivingEntity {

    @Shadow(aliases = {"f_36101_"})
    public int takeXpDelay;
    @Shadow(aliases = {"f_36096_"})
    public AbstractContainerMenu containerMenu;
    @Shadow(aliases = {"f_36095_"})
    @Final
    public InventoryMenu inventoryMenu;
    @Shadow(aliases = {"f_36097_"})
    protected FoodData foodData;
    @Shadow(aliases = {"f_36110_"})
    private int sleepCounter;
    @Shadow(aliases = {"f_36086_"})
    private ItemStack lastItemInMainHand;

    @Shadow(aliases = {"f_36087_"})
    @Final
    private ItemCooldowns cooldowns;

    protected PlayerBoundaryMixin(EntityType<? extends LivingEntity> entityType, Level level) {
        super(entityType, level);
    }

    @Shadow
    public abstract boolean isSpectator();

    @Shadow
    public abstract void stopSleepInBed(boolean wakeImmediatly, boolean updateLevelForSleepingPlayers);

    @Shadow
    protected abstract boolean updateIsUnderwater();

    @Shadow
    protected abstract void closeContainer();

    @Shadow(aliases = {"m_36377_"})
    protected abstract void moveCloak();

    @Shadow
    public abstract void awardStat(ResourceLocation stat);

    @Shadow
    public abstract void resetAttackStrengthTicker();

    @Shadow(aliases = {"m_36372_"})
    protected abstract void turtleHelmetTick();

    @Shadow(aliases = {"m_7594_"})
    protected abstract void updatePlayerPose();

    /**
     * @author JingZero
     * @reason Replace ±29,999,999 horizontal clamp with FP64PrecisionEngine quintillion bounds directly
     */
    @Overwrite(aliases = {"m_8119_", "tick"})
    @Override
    public void tick() {
        Player self = (Player) (Object) this;
        ForgeEventFactory.onPlayerPreTick(self);
        this.noPhysics = this.isSpectator();
        if (this.isSpectator()) {
            this.setOnGround(false);
        }

        if (this.takeXpDelay > 0) {
            --this.takeXpDelay;
        }

        if (this.isSleeping()) {
            ++this.sleepCounter;
            if (this.sleepCounter > 100) {
                this.sleepCounter = 100;
            }

            if (!this.level().isClientSide && !ForgeEventFactory.fireSleepingTimeCheck(self, this.getSleepingPos())) {
                this.stopSleepInBed(false, true);
            }
        } else if (this.sleepCounter > 0) {
            ++this.sleepCounter;
            if (this.sleepCounter >= 110) {
                this.sleepCounter = 0;
            }
        }

        this.updateIsUnderwater();
        super.tick();
        if (!this.level().isClientSide && this.containerMenu != null && !this.containerMenu.stillValid(self)) {
            this.closeContainer();
            this.containerMenu = this.inventoryMenu;
        }

        this.moveCloak();
        if (!this.level().isClientSide) {
            this.foodData.tick(self);
            this.awardStat(Stats.PLAY_TIME);
            this.awardStat(Stats.TOTAL_WORLD_TIME);
            if (this.isAlive()) {
                this.awardStat(Stats.TIME_SINCE_DEATH);
            }

            if (this.isDiscrete()) {
                this.awardStat(Stats.CROUCH_TIME);
            }

            if (!this.isSleeping()) {
                this.awardStat(Stats.TIME_SINCE_REST);
            }
        }

        double clampedX = Mth.clamp(this.getX(), FP64PrecisionEngine.MIN_QUINTILLION_COORD, FP64PrecisionEngine.QUINTILLION_COORD);
        double clampedZ = Mth.clamp(this.getZ(), FP64PrecisionEngine.MIN_QUINTILLION_COORD, FP64PrecisionEngine.QUINTILLION_COORD);
        if (clampedX != this.getX() || clampedZ != this.getZ()) {
            this.setPos(clampedX, this.getY(), clampedZ);
        }

        ++this.attackStrengthTicker;
        ItemStack mainHand = this.getMainHandItem();
        if (!ItemStack.matches(this.lastItemInMainHand, mainHand)) {
            if (!ItemStack.isSameItem(this.lastItemInMainHand, mainHand)) {
                this.resetAttackStrengthTicker();
            }

            this.lastItemInMainHand = mainHand.copy();
        }

        this.turtleHelmetTick();
        this.cooldowns.tick();
        this.updatePlayerPose();
        ForgeEventFactory.onPlayerPostTick(self);
    }
}
