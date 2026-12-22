package malte0811.ferritecore.impl;

import com.mojang.datafixers.util.Unit;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import malte0811.ferritecore.ducks.BakedQuadAccess;
import malte0811.ferritecore.hash.LambdaBasedHash;
import malte0811.ferritecore.util.PredicateHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.MultiPartBakedModel;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.tuple.Pair;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Deduplicates model resource variant strings, multipart baked models, multipart predicates,
 * and baked quad vertex arrays during resource loading, trimming caches after resource reloads.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
public final class Deduplicator {
    private static final Map<String, String> VARIANT_IDENTITIES = new ConcurrentHashMap<>();
    private static final Map<List<Pair<Predicate<BlockState>, BakedModel>>, MultiPartBakedModel> KNOWN_MULTIPART_MODELS =
            new ConcurrentHashMap<>();
    private static final Map<List<Predicate<BlockState>>, Predicate<BlockState>> OR_PREDICATE_CACHE =
            new ConcurrentHashMap<>();
    private static final Map<List<Predicate<BlockState>>, Predicate<BlockState>> AND_PREDICATE_CACHE =
            new ConcurrentHashMap<>();
    private static final Object2ObjectOpenCustomHashMap<int[], int[]> BAKED_QUAD_CACHE =
            new Object2ObjectOpenCustomHashMap<>(new LambdaBasedHash<>(Arrays::hashCode, Arrays::equals));

    private Deduplicator() {
    }

    public static String deduplicateVariant(String variant) {
        return VARIANT_IDENTITIES.computeIfAbsent(variant, Function.identity());
    }

    public static MultiPartBakedModel makeMultipartModel(List<Pair<Predicate<BlockState>, BakedModel>> selectors) {
        return KNOWN_MULTIPART_MODELS.computeIfAbsent(selectors, MultiPartBakedModel::new);
    }

    public static Predicate<BlockState> or(List<Predicate<BlockState>> list) {
        return OR_PREDICATE_CACHE.computeIfAbsent(list, PredicateHelper::or);
    }

    public static Predicate<BlockState> and(List<Predicate<BlockState>> list) {
        return AND_PREDICATE_CACHE.computeIfAbsent(list, PredicateHelper::and);
    }

    public static void deduplicate(BakedQuad bq) {
        if (bq == null) {
            return;
        }
        int[] raw = bq.getVertices();
        if (raw == null) {
            return;
        }
        int[] deduped;
        synchronized (BAKED_QUAD_CACHE) {
            deduped = BAKED_QUAD_CACHE.computeIfAbsent(raw, Function.identity());
        }
        ((BakedQuadAccess) bq).ferritecore$setVertices(deduped);
    }

    public static void clearTransientCaches() {
        VARIANT_IDENTITIES.clear();
        KNOWN_MULTIPART_MODELS.clear();
        OR_PREDICATE_CACHE.clear();
        AND_PREDICATE_CACHE.clear();
        PropertyValueConditionImpl.clearCache();
        synchronized (BAKED_QUAD_CACHE) {
            BAKED_QUAD_CACHE.clear();
            BAKED_QUAD_CACHE.trim();
        }
    }

    public static PreparableReloadListener createReloadListener() {
        return new SimplePreparableReloadListener<Unit>() {
            @Override
            protected Unit prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
                return Unit.INSTANCE;
            }

            @Override
            protected void apply(Unit unit, ResourceManager resourceManager, ProfilerFiller profiler) {
                clearTransientCaches();
            }
        };
    }
}
