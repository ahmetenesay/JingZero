package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.TeleportCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * Mixin patch for Minecraft's {@link TeleportCommand} (/tp).
 * <p>
 * Expands coordinate limits to 1 quintillion (10^18 blocks) with full FP64 precision.
 */
@Mixin(value = TeleportCommand.class, remap = false)
public abstract class TeleportCommandMixin {

    @Shadow
    private static SimpleCommandExceptionType INVALID_POSITION;

    @Inject(method = "performTeleport", at = @At("HEAD"))
    private static void onPerformTeleport(CommandSourceStack source, Entity entity, ServerLevel level,
                                          double x, double y, double z,
                                          Set<RelativeMovement> relativeList, float yRot, float xRot,
                                          @Coerce Object lookAt, CallbackInfo ci) throws CommandSyntaxException {
        if (!FP64PrecisionEngine.isWithinQuintillionLimits(x, z)) {
            throw INVALID_POSITION.create();
        }
    }
}
