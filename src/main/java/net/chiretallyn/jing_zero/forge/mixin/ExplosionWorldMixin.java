package net.chiretallyn.jing_zero.forge.mixin;

import com.google.common.collect.Sets;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.ProtectionEnchantment;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Unites all 3 native libraries for Minecraft {@link Explosion}s:
 * <ul>
 *   <li><b>Intel Embree 4:</b> 8/16-wide SIMD packet raycasting in {@link Explosion#getSeenPercent}.</li>
 *   <li><b>Intel oneTBB:</b> Parallel 1,352-ray block destruction march across pre-fetched read-only chunks.</li>
 *   <li><b>Intel oneMKL:</b> Pre-normalized 1,352 unit blast rays + vectorized entity blast damage and
 *       center-of-mass impulse computation (eliminating artificial upward eye-level bias in both parallel
 *       and fallback paths without any {@code @Redirect}).</li>
 * </ul>
 */
@Mixin(value = Explosion.class, remap = false)
public abstract class ExplosionWorldMixin {

    @Shadow(aliases = {"f_46012_", "level"}) @Final private Level level;
    @Shadow(aliases = {"f_46013_", "x"}) @Final private double x;
    @Shadow(aliases = {"f_46014_", "y"}) @Final private double y;
    @Shadow(aliases = {"f_46015_", "z"}) @Final private double z;
    @Shadow(aliases = {"f_46016_", "source"}) @Final @Nullable private Entity source;
    @Shadow(aliases = {"f_46017_", "radius"}) @Final private float radius;
    @Shadow(aliases = {"f_46019_", "damageCalculator"}) @Final private ExplosionDamageCalculator damageCalculator;
    @Shadow(aliases = {"f_46020_", "toBlow"}) @Final private ObjectArrayList<BlockPos> toBlow;
    @Shadow(aliases = {"f_46021_", "hitPlayers"}) @Final private Map<Player, Vec3> hitPlayers;

    @Shadow public abstract DamageSource getDamageSource();

    @Inject(method = {"finalizeExplosion", "m_46075_"}, at = @At("HEAD"))
    private void onFinalizeExplosionHead(boolean spawnParticles, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (this.level != null && this.level.isClientSide) {
            net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager.getInstance()
                    .onExplosionDetonated(this.level, this.x, this.y, this.z, this.radius, this.toBlow);
            net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance()
                    .spawnExplosionSmoke(this.x, this.y, this.z, this.radius,
                            this.toBlow != null ? this.toBlow.size() : 0);
        }
    }

    @Inject(method = {"getSeenPercent", "m_46064_"}, at = @At("HEAD"), cancellable = true)
    private static void onGetSeenPercent(Vec3 explosionVector, Entity entity, CallbackInfoReturnable<Float> cir) {
        if (entity == null || entity.level() == null) return;
        WorldSpatialManager mgr = WorldSpatialManager.getOrCreate(entity.level());
        if (mgr != null) {
            float seen = mgr.computeExplosionSeenPercentSingleSection(explosionVector, entity.getBoundingBox());
            if (seen >= 0.0F) {
                cir.setReturnValue(seen);
            }
        }
    }

    /**
     * @author JingZero
     * @reason Rewrite explosion block traversal + entity impulse calculation cleanly with oneTBB/oneMKL/Embree and center-of-mass impulse
     */
    @Overwrite(aliases = {"m_46061_", "explode"})
    public void explode() {
        if (this.level == null || this.radius <= 0.0F) {
            this.jingZero$vanillaExplodeFallback();
            return;
        }

        // Pre-fetch all chunks in the maximum blast reach on the calling thread for 100% thread-safe TBB reads
        int maxReach = (int) Math.ceil(this.radius * 1.3F / 0.225F * 0.3F) + 2;
        int minCX = (Mth.floor(this.x) - maxReach) >> 4;
        int maxCX = (Mth.floor(this.x) + maxReach) >> 4;
        int minCZ = (Mth.floor(this.z) - maxReach) >> 4;
        int maxCZ = (Mth.floor(this.z) + maxReach) >> 4;
        int spanX = maxCX - minCX + 1;
        int spanZ = maxCZ - minCZ + 1;

        // Guard extreme custom radius explosions -> fall back cleanly
        if (spanX > 16 || spanZ > 16) {
            this.jingZero$vanillaExplodeFallback();
            return;
        }

        ChunkAccess[] chunkGrid = new ChunkAccess[spanX * spanZ];
        for (int cz = minCZ; cz <= maxCZ; cz++) {
            for (int cx = minCX; cx <= maxCX; cx++) {
                ChunkAccess c = this.level.getChunk(cx, cz, ChunkStatus.FULL, false);
                if (c == null) {
                    this.jingZero$vanillaExplodeFallback();
                    return;
                }
                chunkGrid[(cz - minCZ) * spanX + (cx - minCX)] = c;
            }
        }

        Explosion self = (Explosion) (Object) this;
        this.level.gameEvent(this.source, GameEvent.EXPLODE, new Vec3(this.x, this.y, this.z));

        // Sample per-ray jitter deterministically on the calling thread (thread-safe RNG)
        float[] rayPowers = new float[MklWorldMath.EXPLOSION_RAY_COUNT];
        for (int i = 0; i < rayPowers.length; i++) {
            rayPowers[i] = this.radius * (0.7F + this.level.random.nextFloat() * 0.6F);
        }

        final int minBuildY = this.level.getMinBuildHeight();
        final int maxBuildY = this.level.getMaxBuildHeight();

        // Parallel TBB + MKL 1,352-ray blast traversal
        long[] blown = TbbWorldEngine.parallelComputeExplosionBlastBlocks(
                this.x, this.y, this.z, rayPowers,
                (bx, by, bz) -> {
                    if (by < minBuildY || by >= maxBuildY) return Float.NaN;
                    int cx = bx >> 4;
                    int cz = bz >> 4;
                    if (cx < minCX || cx > maxCX || cz < minCZ || cz > maxCZ) return Float.NaN;
                    ChunkAccess chunk = chunkGrid[(cz - minCZ) * spanX + (cx - minCX)];
                    BlockPos pos = new BlockPos(bx, by, bz);
                    BlockState bs = chunk.getBlockState(pos);
                    FluidState fs = chunk.getFluidState(pos);
                    Optional<Float> res = this.damageCalculator.getBlockExplosionResistance(self, this.level, pos, bs, fs);
                    return res.isPresent() ? (res.get() + 0.3F) * 0.3F : 0.0F;
                },
                (bx, by, bz, remPower) -> {
                    int cx = bx >> 4;
                    int cz = bz >> 4;
                    ChunkAccess chunk = chunkGrid[(cz - minCZ) * spanX + (cx - minCX)];
                    BlockPos pos = new BlockPos(bx, by, bz);
                    return this.damageCalculator.shouldBlockExplode(self, this.level, pos, chunk.getBlockState(pos), remPower);
                }
        );

        for (long packed : blown) {
            this.toBlow.add(BlockPos.of(packed));
        }

        // Entity damage & impulse via MKL batch math + Embree getSeenPercent (preserving center-of-mass impulse!)
        float f2 = this.radius * 2.0F;
        int k1 = Mth.floor(this.x - f2 - 1.0D);
        int l1 = Mth.floor(this.x + f2 + 1.0D);
        int i2 = Mth.floor(this.y - f2 - 1.0D);
        int i1 = Mth.floor(this.y + f2 + 1.0D);
        int j2 = Mth.floor(this.z - f2 - 1.0D);
        int j1 = Mth.floor(this.z + f2 + 1.0D);
        List<Entity> entities = this.level.getEntities(this.source, new AABB(k1, i2, j2, l1, i1, j1));
        ForgeEventFactory.onExplosionDetonate(this.level, self, entities, f2);
        Vec3 expPos = new Vec3(this.x, this.y, this.z);

        int nEnt = entities.size();
        if (nEnt > 0) {
            Entity[] active = new Entity[nEnt];
            double[] ex = new double[nEnt];
            double[] ey = new double[nEnt];
            double[] ez = new double[nEnt];
            double[] seen = new double[nEnt];
            double[] kbDamp = new double[nEnt];
            int activeCount = 0;

            for (int idx = 0; idx < nEnt; idx++) {
                Entity ent = entities.get(idx);
                if (!ent.ignoreExplosion()) {
                    double dSq = ent.distanceToSqr(expPos);
                    if (dSq <= (double) f2 * (double) f2) {
                        active[activeCount] = ent;
                        ex[activeCount] = ent.getX();
                        // Center-of-mass Y — no upward eye-level bias
                        ey[activeCount] = (ent instanceof PrimedTnt) ? ent.getY() : (ent.getY() + ent.getBbHeight() * 0.5D);
                        ez[activeCount] = ent.getZ();
                        seen[activeCount] = Explosion.getSeenPercent(expPos, ent);
                        kbDamp[activeCount] = 1.0D;
                        activeCount++;
                    }
                }
            }

            if (activeCount > 0) {
                float[] damages = new float[activeCount];
                double[] impX = new double[activeCount];
                double[] impY = new double[activeCount];
                double[] impZ = new double[activeCount];

                MklWorldMath.computeExplosionEntityImpulsesBatch(
                        this.x, this.y, this.z, f2,
                        ex, ey, ez, seen, kbDamp,
                        damages, impX, impY, impZ, activeCount
                );

                for (int i = 0; i < activeCount; i++) {
                    Entity ent = active[i];
                    if (damages[i] > 0.0F || impX[i] != 0.0D || impY[i] != 0.0D || impZ[i] != 0.0D) {
                        ent.hurt(this.getDamageSource(), damages[i]);
                        double ix = impX[i];
                        double iy = impY[i];
                        double iz = impZ[i];
                        if (ent instanceof LivingEntity living) {
                            double exposure = Math.sqrt(ix * ix + iy * iy + iz * iz);
                            if (exposure > 0.0D) {
                                double dampened = ProtectionEnchantment.getExplosionKnockbackAfterDampener(living, exposure);
                                double scale = dampened / exposure;
                                ix *= scale;
                                iy *= scale;
                                iz *= scale;
                            }
                        }
                        Vec3 impulse = new Vec3(ix, iy, iz);
                        ent.setDeltaMovement(ent.getDeltaMovement().add(impulse));
                        if (ent instanceof Player player) {
                            if (!player.isSpectator() && (!player.isCreative() || !player.getAbilities().flying)) {
                                this.hitPlayers.put(player, impulse);
                            }
                        }
                    }
                }
            }
        }
    }

    @Unique
    private void jingZero$vanillaExplodeFallback() {
        Explosion self = (Explosion) (Object) this;
        this.level.gameEvent(this.source, GameEvent.EXPLODE, new Vec3(this.x, this.y, this.z));
        Set<BlockPos> set = Sets.newHashSet();
        for (int j = 0; j < 16; ++j) {
            for (int k = 0; k < 16; ++k) {
                for (int l = 0; l < 16; ++l) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        double d0 = (float) j / 15.0F * 2.0F - 1.0F;
                        double d1 = (float) k / 15.0F * 2.0F - 1.0F;
                        double d2 = (float) l / 15.0F * 2.0F - 1.0F;
                        double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                        d0 /= d3;
                        d1 /= d3;
                        d2 /= d3;
                        float f = this.radius * (0.7F + this.level.random.nextFloat() * 0.6F);
                        double d4 = this.x;
                        double d6 = this.y;
                        double d8 = this.z;

                        while (f > 0.0F) {
                            BlockPos blockpos = BlockPos.containing(d4, d6, d8);
                            BlockState blockstate = this.level.getBlockState(blockpos);
                            FluidState fluidstate = this.level.getFluidState(blockpos);
                            if (!this.level.isInWorldBounds(blockpos)) {
                                break;
                            }

                            Optional<Float> optional = this.damageCalculator.getBlockExplosionResistance(
                                    self, this.level, blockpos, blockstate, fluidstate);
                            if (optional.isPresent()) {
                                f -= (optional.get() + 0.3F) * 0.3F;
                            }

                            if (f > 0.0F && this.damageCalculator.shouldBlockExplode(self, this.level, blockpos, blockstate, f)) {
                                set.add(blockpos);
                            }

                            d4 += d0 * (double) 0.3F;
                            d6 += d1 * (double) 0.3F;
                            d8 += d2 * (double) 0.3F;
                            f -= 0.22500001F;
                        }
                    }
                }
            }
        }

        this.toBlow.addAll(set);
        float f2 = this.radius * 2.0F;
        int k1 = Mth.floor(this.x - (double) f2 - 1.0D);
        int l1 = Mth.floor(this.x + (double) f2 + 1.0D);
        int i2 = Mth.floor(this.y - (double) f2 - 1.0D);
        int i1 = Mth.floor(this.y + (double) f2 + 1.0D);
        int j2 = Mth.floor(this.z - (double) f2 - 1.0D);
        int j1 = Mth.floor(this.z + (double) f2 + 1.0D);
        List<Entity> list = this.level.getEntities(this.source, new AABB(k1, i2, j2, l1, i1, j1));
        ForgeEventFactory.onExplosionDetonate(this.level, self, list, f2);
        Vec3 vec3 = new Vec3(this.x, this.y, this.z);

        for (int k2 = 0; k2 < list.size(); ++k2) {
            Entity entity = list.get(k2);
            if (!entity.ignoreExplosion()) {
                double d12 = Math.sqrt(entity.distanceToSqr(vec3)) / (double) f2;
                if (d12 <= 1.0D) {
                    double d5 = entity.getX() - this.x;
                    double d7 = (entity instanceof PrimedTnt ? entity.getY() : (entity.getY() + entity.getBbHeight() * 0.5D)) - this.y;
                    double d9 = entity.getZ() - this.z;
                    double d13 = Math.sqrt(d5 * d5 + d7 * d7 + d9 * d9);
                    if (d13 != 0.0D) {
                        d5 /= d13;
                        d7 /= d13;
                        d9 /= d13;
                        double d14 = Explosion.getSeenPercent(vec3, entity);
                        double d10 = (1.0D - d12) * d14;
                        entity.hurt(this.getDamageSource(), (float) ((int) ((d10 * d10 + d10) / 2.0D * 7.0D * (double) f2 + 1.0D)));
                        double d11 = d10;
                        if (entity instanceof LivingEntity livingentity) {
                            d11 = ProtectionEnchantment.getExplosionKnockbackAfterDampener(livingentity, d10);
                        }

                        Vec3 impulse = new Vec3(d5 * d11, d7 * d11, d9 * d11);
                        entity.setDeltaMovement(entity.getDeltaMovement().add(impulse));
                        if (entity instanceof Player player) {
                            if (!player.isSpectator() && (!player.isCreative() || !player.getAbilities().flying)) {
                                this.hitPlayers.put(player, impulse);
                            }
                        }
                    }
                }
            }
        }
    }
}
