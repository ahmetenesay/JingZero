package net.chiretallyn.jing_zero.forge.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.SynchronizedLongLinkedOpenHashSet;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

/**
 * Hardens {@link SectionStorage} (superclass of {@code PoiManager}) against concurrent
 * FastUtil {@code Long2ObjectOpenHashMap} / {@code LongLinkedOpenHashSet} corruption
 * when Villagers, Iron Golems, Bees, Zombies, or Portals query POI sections across
 * parallel Intel oneTBB entity tick workers.
 */
@Mixin(value = SectionStorage.class, remap = false)
public abstract class SectionStorageMixin<R> {

    @Mutable
    @Shadow(aliases = {"f_63774_"})
    @Final
    private Long2ObjectMap<Optional<R>> storage;

    @Mutable
    @Shadow(aliases = {"f_63775_"})
    @Final
    private LongLinkedOpenHashSet dirty;

    @Shadow(aliases = {"m_5838_"})
    protected abstract void setDirty(long sectionPos);

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void jingZero$synchronizeBackingCollections(CallbackInfo ci) {
        if (this.storage != null) {
            this.storage = Long2ObjectMaps.synchronize(this.storage);
        }
        if (this.dirty != null && !(this.dirty instanceof SynchronizedLongLinkedOpenHashSet)) {
            this.dirty = new SynchronizedLongLinkedOpenHashSet(this.dirty);
        }
    }

    @Inject(method = {"setDirty", "m_5838_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onSetDirty(long sectionPos, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> this.setDirty(sectionPos));
            ci.cancel();
        }
    }
}
