package net.caffeinemc.lithium.mixin.world.tick_scheduler;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ReferenceAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.caffeinemc.lithium.common.world.scheduler.OrderedTickQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickPriority;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Replaces vanilla's {@link PriorityQueue} + {@code ObjectOpenCustomHashSet} in {@link LevelChunkTicks}
 * with time-and-priority bucketed {@link OrderedTickQueue}s and a bit-packed {@link IntOpenHashSet}.
 * Ported from CaffeineMC Lithium ({@code world/tick_scheduler}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = LevelChunkTicks.class, remap = false)
public class LevelChunkTicksMixin<T> {
    @Unique
    private static volatile Reference2IntOpenHashMap<Object> LITHIUM_TYPE_2_INDEX;

    static {
        LITHIUM_TYPE_2_INDEX = new Reference2IntOpenHashMap<>();
        LITHIUM_TYPE_2_INDEX.defaultReturnValue(-1);
    }

    @Unique
    private final Long2ReferenceAVLTreeMap<OrderedTickQueue<T>> lithium$tickQueuesByTimeAndPriority =
            new Long2ReferenceAVLTreeMap<>();
    @Unique
    private final IntOpenHashSet lithium$allTicks = new IntOpenHashSet();
    @Unique
    private OrderedTickQueue<T> lithium$nextTickQueue;
    @Shadow(aliases = {"f_193166_"})
    @Nullable
    private BiConsumer<LevelChunkTicks<T>, ScheduledTick<T>> onTickAdded;

    @Mutable
    @Shadow(aliases = {"f_193165_"})
    @Final
    private Set<ScheduledTick<?>> ticksPerPosition;

    @Shadow(aliases = {"f_193164_"})
    @Nullable
    private List<SavedTick<T>> pendingTicks;

    @Mutable
    @Shadow(aliases = {"f_193163_"})
    @Final
    private Queue<ScheduledTick<T>> tickQueue;

    @Unique
    private static int lithium$tickToInt(BlockPos pos, Object type) {
        int typeIndex = LITHIUM_TYPE_2_INDEX.getInt(type);
        if (typeIndex == -1) {
            typeIndex = lithium$fixMissingType2Index(type);
        }
        int ret = ((pos.getX() & 0xF) << 16) | ((pos.getY() & 0xFFF) << 4) | (pos.getZ() & 0xF);
        ret |= typeIndex << 20;
        return ret;
    }

    @Unique
    private static synchronized int lithium$fixMissingType2Index(Object type) {
        int typeIndex = LITHIUM_TYPE_2_INDEX.getInt(type);
        if (typeIndex == -1) {
            Reference2IntOpenHashMap<Object> cloned = LITHIUM_TYPE_2_INDEX.clone();
            typeIndex = cloned.size();
            if (typeIndex >= 4096) {
                throw new IllegalStateException("Lithium tick scheduler supports at most 4096 unique tickable types!");
            }
            cloned.put(type, typeIndex);
            LITHIUM_TYPE_2_INDEX = cloned;
        }
        return typeIndex;
    }

    @Unique
    private static long lithium$getBucketKey(long time, TickPriority priority) {
        return (time << 4L) | (priority.ordinal() & 15L);
    }

    @Inject(method = {"<init>()V", "<init>(Ljava/util/List;)V"}, at = @At("RETURN"))
    private void lithium$reinit(CallbackInfo ci) {
        if (this.pendingTicks != null) {
            for (SavedTick<?> orderedTick : this.pendingTicks) {
                this.lithium$allTicks.add(lithium$tickToInt(orderedTick.pos(), orderedTick.type()));
            }
        }
        this.ticksPerPosition = null;
        this.tickQueue = null;
    }

    @Unique
    private void lithium$updateNextTickQueue(boolean checkEmpty) {
        if (checkEmpty && this.lithium$nextTickQueue != null && this.lithium$nextTickQueue.isEmpty()) {
            OrderedTickQueue<T> removed = this.lithium$tickQueuesByTimeAndPriority.remove(
                    this.lithium$tickQueuesByTimeAndPriority.firstLongKey());
            if (removed != this.lithium$nextTickQueue) {
                throw new IllegalStateException("Next tick queue doesn't have the lowest key!");
            }
        }
        if (this.lithium$tickQueuesByTimeAndPriority.isEmpty()) {
            this.lithium$nextTickQueue = null;
            return;
        }
        long firstKey = this.lithium$tickQueuesByTimeAndPriority.firstLongKey();
        this.lithium$nextTickQueue = this.lithium$tickQueuesByTimeAndPriority.get(firstKey);
    }

    @Unique
    private synchronized void lithium$queueTick(ScheduledTick<T> orderedTick) {
        OrderedTickQueue<T> queue = this.lithium$tickQueuesByTimeAndPriority.computeIfAbsent(
                lithium$getBucketKey(orderedTick.triggerTick(), orderedTick.priority()),
                k -> new OrderedTickQueue<>());
        if (queue.isEmpty()) {
            this.lithium$updateNextTickQueue(false);
        }
        queue.offer(orderedTick);

        if (this.onTickAdded != null) {
            final BiConsumer<LevelChunkTicks<T>, ScheduledTick<T>> callback = this.onTickAdded;
            @SuppressWarnings("unchecked") final LevelChunkTicks<T> self = (LevelChunkTicks<T>) (Object) this;
            if (net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue.isOnParallelTickWorker()) {
                // LevelTicks.updateContainerScheduling mutates unsynchronized Long2LongOpenHashMap + Queue;
                // defer to Phase 3 Server Thread barrier to prevent FastUtil infinite probe loops!
                net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator.getInstance()
                        .getMutationQueue()
                        .defer(() -> callback.accept(self, orderedTick));
            } else {
                callback.accept(self, orderedTick);
            }
        }
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Use bucketed OrderedTickQueue + packed IntOpenHashSet
     */
    @Overwrite(aliases = {"m_183393_"})
    public synchronized void schedule(ScheduledTick<T> orderedTick) {
        int intTick = lithium$tickToInt(orderedTick.pos(), orderedTick.type());
        if (this.lithium$allTicks.add(intTick)) {
            this.lithium$queueTick(orderedTick);
        }
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Use bucketed OrderedTickQueue
     */
    @Overwrite(aliases = {"m_193189_"})
    @Nullable
    public synchronized ScheduledTick<T> peek() {
        return this.lithium$nextTickQueue == null ? null : this.lithium$nextTickQueue.peek();
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Use bucketed OrderedTickQueue
     */
    @Overwrite(aliases = {"m_193195_"})
    @Nullable
    public synchronized ScheduledTick<T> poll() {
        if (this.lithium$nextTickQueue == null) {
            return null;
        }
        ScheduledTick<T> orderedTick = this.lithium$nextTickQueue.poll();
        if (orderedTick != null) {
            if (this.lithium$nextTickQueue.isEmpty()) {
                this.lithium$updateNextTickQueue(true);
            }
            this.lithium$allTicks.remove(lithium$tickToInt(orderedTick.pos(), orderedTick.type()));
            return orderedTick;
        }
        return null;
    }

    /**
     * @author 2No2Name / Lithium
     * @reason O(1) packed hash lookup
     */
    @Overwrite(aliases = {"m_183582_"})
    public synchronized boolean hasScheduledTick(BlockPos pos, T type) {
        return this.lithium$allTicks.contains(lithium$tickToInt(pos, type));
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Batch in-place bucket filtering
     */
    @Overwrite(aliases = {"m_193183_"})
    public synchronized void removeIf(Predicate<ScheduledTick<T>> predicate) {
        Predicate<ScheduledTick<T>> removalPredicate = nextTick -> {
            if (predicate.test(nextTick)) {
                this.lithium$allTicks.remove(lithium$tickToInt(nextTick.pos(), nextTick.type()));
                return true;
            }
            return false;
        };

        for (ObjectIterator<OrderedTickQueue<T>> it = this.lithium$tickQueuesByTimeAndPriority.values().iterator(); it.hasNext(); ) {
            OrderedTickQueue<T> nextQueue = it.next();
            nextQueue.removeIf(removalPredicate);
            if (nextQueue.isEmpty()) {
                it.remove();
            }
        }
        this.lithium$updateNextTickQueue(false);
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Thread-safe snapshot stream across bucket queues
     */
    @Overwrite(aliases = {"m_193196_"})
    public synchronized Stream<ScheduledTick<T>> getAll() {
        List<ScheduledTick<T>> snapshot = new ArrayList<>(this.lithium$allTicks.size());
        for (OrderedTickQueue<T> queue : this.lithium$tickQueuesByTimeAndPriority.values()) {
            snapshot.addAll(queue);
        }
        return snapshot.stream();
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Use packed set count without touching null PriorityQueue
     */
    @Overwrite(aliases = {"m_183574_"})
    public synchronized int count() {
        return this.lithium$allTicks.size();
    }

    /**
     * @author 2No2Name / Lithium
     * @reason Serialize pendingTicks + bucketed OrderedTickQueues without touching null tickQueue
     */
    @Overwrite(aliases = {"m_183237_"})
    public synchronized ListTag save(long gameTime, Function<T, String> idSerializer) {
        ListTag listTag = new ListTag();
        if (this.pendingTicks != null) {
            for (SavedTick<T> savedTick : this.pendingTicks) {
                listTag.add(savedTick.save(idSerializer));
            }
        }
        for (OrderedTickQueue<T> queue : this.lithium$tickQueuesByTimeAndPriority.values()) {
            for (ScheduledTick<T> orderedTick : queue) {
                listTag.add(SavedTick.saveTick(orderedTick, idSerializer, gameTime));
            }
        }
        return listTag;
    }

    @Redirect(
            method = {"unpack", "m_193171_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/ticks/LevelChunkTicks;scheduleUnchecked(Lnet/minecraft/world/ticks/ScheduledTick;)V"
            ),
            require = 0
    )
    private void lithium$unpackRedirect(LevelChunkTicks<T> instance, ScheduledTick<T> tick) {
        //noinspection unchecked
        ((LevelChunkTicksMixin<T>) (Object) instance).lithium$queueTick(tick);
    }
}
