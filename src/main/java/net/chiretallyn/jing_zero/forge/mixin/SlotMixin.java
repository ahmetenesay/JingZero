package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.JingZeroSlotAccess;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = Slot.class, remap = false)
public abstract class SlotMixin implements JingZeroSlotAccess {

    @Shadow(aliases = {"f_40220_", "x"})
    @Final
    @Mutable
    public int x;

    @Shadow(aliases = {"f_40221_", "y"})
    @Final
    @Mutable
    public int y;

    @Override
    public void jingZero$setPosition(int x, int y) {
        this.x = x;
        this.y = y;
    }
}
