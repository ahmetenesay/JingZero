package malte0811.ferritecore.impl;

import com.google.common.base.Suppliers;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import malte0811.ferritecore.ducks.BlockStateCacheAccess;
import malte0811.ferritecore.ducks.VSArrayAccess;
import malte0811.ferritecore.ducks.VoxelShapeAccess;
import malte0811.ferritecore.hash.VoxelShapeArrayHash;
import malte0811.ferritecore.hash.VoxelShapeHash;
import net.minecraft.world.level.block.state.BlockBehaviour.BlockStateBase;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.SliceShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Deduplicates identical collision and occlusion {@link VoxelShape} caches across {@link BlockStateBase}
 * instances using structural FastUtil hashing without reflection.
 * Adapted from malte0811's FerriteCore (MIT License) for MC 1.20.1 / JingZero.
 */
public final class BlockStateCacheImpl {
    public static final Map<ArrayVoxelShape, ArrayVoxelShape> CACHE_COLLIDE =
            new Object2ObjectOpenCustomHashMap<>(VoxelShapeArrayHash.INSTANCE);
    public static final Map<VoxelShape, Pair<VoxelShape, VoxelShape[]>> CACHE_PROJECT =
            new Object2ObjectOpenCustomHashMap<>(VoxelShapeHash.INSTANCE);

    private static final Supplier<MethodHandle> CACHE_GETTER = Suppliers.memoize(() -> {
        try {
            Field f;
            try {
                f = BlockStateBase.class.getDeclaredField("cache");
            } catch (NoSuchFieldException ignored) {
                f = BlockStateBase.class.getDeclaredField("f_60593_");
            }
            f.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(f);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Failed to resolve BlockStateBase.cache", e);
        }
    });

    private static final ThreadLocal<BlockStateCacheAccess> LAST_CACHE = new ThreadLocal<>();

    private BlockStateCacheImpl() {
    }

    @Nullable
    private static BlockStateCacheAccess getCache(BlockStateBase state) {
        try {
            return (BlockStateCacheAccess) CACHE_GETTER.get().invoke(state);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void deduplicateCachePre(BlockStateBase state) {
        LAST_CACHE.set(getCache(state));
    }

    public static void deduplicateCachePost(BlockStateBase state) {
        BlockStateCacheAccess newCache = getCache(state);
        if (newCache != null) {
            final BlockStateCacheAccess oldCache = LAST_CACHE.get();
            synchronized (CACHE_COLLIDE) {
                deduplicateCollisionShape(newCache, oldCache);
                deduplicateRenderShapes(newCache, oldCache);
            }
            LAST_CACHE.remove();
        }
    }

    private static void deduplicateCollisionShape(
            BlockStateCacheAccess newCache, @Nullable BlockStateCacheAccess oldCache
    ) {
        VoxelShape dedupedCollisionShape;
        if (oldCache != null && VoxelShapeHash.INSTANCE.equals(
                oldCache.ferritecore$getCollisionShape(), newCache.ferritecore$getCollisionShape()
        )) {
            dedupedCollisionShape = oldCache.ferritecore$getCollisionShape();
        } else {
            dedupedCollisionShape = newCache.ferritecore$getCollisionShape();
            if (dedupedCollisionShape instanceof ArrayVoxelShape arrayShape) {
                dedupedCollisionShape = CACHE_COLLIDE.computeIfAbsent(arrayShape, Function.identity());
            }
        }
        replaceInternals(dedupedCollisionShape, newCache.ferritecore$getCollisionShape());
        newCache.ferritecore$setCollisionShape(dedupedCollisionShape);
    }

    private static void deduplicateRenderShapes(
            BlockStateCacheAccess newCache, @Nullable BlockStateCacheAccess oldCache
    ) {
        final VoxelShape newRenderShape = getRenderShape(newCache.ferritecore$getOcclusionShapes());
        if (newRenderShape == null) {
            return;
        }
        Pair<VoxelShape, VoxelShape[]> dedupedRenderShapes = null;
        if (oldCache != null) {
            final VoxelShape oldRenderShape = getRenderShape(oldCache.ferritecore$getOcclusionShapes());
            if (VoxelShapeHash.INSTANCE.equals(newRenderShape, oldRenderShape)) {
                dedupedRenderShapes = Pair.of(oldRenderShape, oldCache.ferritecore$getOcclusionShapes());
            }
        }
        if (dedupedRenderShapes == null) {
            Pair<VoxelShape, VoxelShape[]> newPair = Pair.of(newRenderShape, newCache.ferritecore$getOcclusionShapes());
            dedupedRenderShapes = CACHE_PROJECT.putIfAbsent(newRenderShape, newPair);
            if (dedupedRenderShapes == null) {
                dedupedRenderShapes = newPair;
            }
        }
        replaceInternals(dedupedRenderShapes.getLeft(), newRenderShape);
        newCache.ferritecore$setOcclusionShapes(dedupedRenderShapes.getRight());
    }

    private static void replaceInternals(VoxelShape toKeep, VoxelShape toReplace) {
        if (toKeep instanceof ArrayVoxelShape keepArr && toReplace instanceof ArrayVoxelShape replaceArr) {
            replaceInternals(keepArr, replaceArr);
        }
    }

    public static void replaceInternals(ArrayVoxelShape toKeep, ArrayVoxelShape toReplace) {
        if (toKeep == toReplace) {
            return;
        }
        VSArrayAccess keepArr = (VSArrayAccess) toKeep;
        VSArrayAccess repArr = (VSArrayAccess) toReplace;
        repArr.ferritecore$setXs(keepArr.ferritecore$getXs());
        repArr.ferritecore$setYs(keepArr.ferritecore$getYs());
        repArr.ferritecore$setZs(keepArr.ferritecore$getZs());

        VoxelShapeAccess keepVs = (VoxelShapeAccess) toKeep;
        VoxelShapeAccess repVs = (VoxelShapeAccess) toReplace;
        repVs.ferritecore$setFaces(keepVs.ferritecore$getFaces());
        repVs.ferritecore$setShape(keepVs.ferritecore$getShape());
    }

    @Nullable
    private static VoxelShape getRenderShape(@Nullable VoxelShape[] projected) {
        if (projected != null) {
            for (VoxelShape side : projected) {
                if (side instanceof SliceShape slice) {
                    return ((malte0811.ferritecore.ducks.VSSplitAccess) slice).ferritecore$getDelegate();
                }
            }
        }
        return null;
    }
}
