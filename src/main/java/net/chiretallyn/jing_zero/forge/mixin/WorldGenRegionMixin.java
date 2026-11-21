package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Protects {@link WorldGenRegion} from out-of-bounds chunk requests caused by 32-bit
 * integer wrap-around (e.g. {@code Integer.MAX_VALUE + 1 -> Integer.MIN_VALUE} in
 * {@code SpringFeature} or {@code BlockPos.relative}) at extreme coordinates.
 */
@Mixin(value = WorldGenRegion.class, remap = false)
public abstract class WorldGenRegionMixin {

    @Shadow @Final private ChunkAccess center;
    @Shadow @Final private ChunkPos firstPos;
    @Shadow @Final private ChunkPos lastPos;

    @Shadow(aliases = {"m_6522_", "getChunk"})
    public abstract ChunkAccess getChunk(int pX, int pZ, ChunkStatus pRequiredStatus, boolean pNonnull);

    @Inject(method = {"getChunk(IILnet/minecraft/world/level/chunk/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", "m_6522_"},
            at = @At("HEAD"), cancellable = true)
    private void onGetChunk(int pX, int pZ, ChunkStatus pRequiredStatus, boolean pNonnull,
                            CallbackInfoReturnable<ChunkAccess> cir) {
        if (this.firstPos == null || this.lastPos == null) return;
        if (pX < this.firstPos.x || pX > this.lastPos.x || pZ < this.firstPos.z || pZ > this.lastPos.z) {
            if (!pNonnull) {
                cir.setReturnValue(null);
                return;
            }
            int cx = Math.clamp(pX, this.firstPos.x, this.lastPos.x);
            int cz = Math.clamp(pZ, this.firstPos.z, this.lastPos.z);
            ChunkAccess fallback = this.getChunk(cx, cz, pRequiredStatus, false);
            cir.setReturnValue(fallback != null ? fallback : this.center);
        }
    }

    @Inject(method = {"getBlockState", "m_8055_"}, at = @At("HEAD"), cancellable = true)
    private void onGetBlockState(BlockPos pPos, CallbackInfoReturnable<BlockState> cir) {
        if (this.firstPos == null || this.lastPos == null) return;
        int cx = SectionPos.blockToSectionCoord(pPos.getX());
        int cz = SectionPos.blockToSectionCoord(pPos.getZ());
        if (cx < this.firstPos.x || cx > this.lastPos.x || cz < this.firstPos.z || cz > this.lastPos.z) {
            cir.setReturnValue(Blocks.AIR.defaultBlockState());
        }
    }

    @Inject(method = {"ensureCanWrite", "m_180807_"}, at = @At("HEAD"), cancellable = true)
    private void onEnsureCanWrite(BlockPos pPos, CallbackInfoReturnable<Boolean> cir) {
        if (this.firstPos == null || this.lastPos == null) return;
        int cx = SectionPos.blockToSectionCoord(pPos.getX());
        int cz = SectionPos.blockToSectionCoord(pPos.getZ());
        if (cx < this.firstPos.x || cx > this.lastPos.x || cz < this.firstPos.z || cz > this.lastPos.z) {
            cir.setReturnValue(false);
        }
    }
}
