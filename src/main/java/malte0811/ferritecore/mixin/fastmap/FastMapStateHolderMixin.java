package malte0811.ferritecore.mixin.fastmap;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Table;
import malte0811.ferritecore.ducks.FastMapStateHolder;
import malte0811.ferritecore.fastmap.FastMap;
import malte0811.ferritecore.impl.StateHolderImpl;
import malte0811.ferritecore.config.FerriteConfig;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.block.state.properties.Property;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Replaces per-state {@link Table} and explicit property {@link ImmutableMap} in {@link StateHolder}
 * with a shared {@link FastMap}, eliminating tens of megabytes of block/fluid state heap overhead.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = StateHolder.class, remap = false)
public abstract class FastMapStateHolderMixin<O, S> implements FastMapStateHolder<S> {

    @Mutable
    @Shadow(aliases = {"f_61111_"})
    @Final
    private ImmutableMap<Property<?>, Comparable<?>> values;

    @Shadow(aliases = {"f_61114_"})
    private Table<Property<?>, Comparable<?>, S> neighbours;

    @Unique
    private int ferritecore$globalTableIndex;

    @Unique
    private FastMap<S> ferritecore$globalTable;

    @Redirect(
            method = {"setValue", "m_61124_", "trySetValue", "m_263224_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/google/common/collect/Table;get(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
            ),
            require = 0
    )
    private Object ferritecore$getNeighborFromFastMap(Table<?, ?, ?> ignore, Object rowKey, Object columnKey) {
        if (this.ferritecore$globalTable != null) {
            return this.ferritecore$globalTable.withUnsafe(
                    this.ferritecore$globalTableIndex,
                    (Property<?>) rowKey,
                    columnKey
            );
        }
        return ignore.get(rowKey, columnKey);
    }

    @Inject(
            method = {"populateNeighbours", "m_61133_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void ferritecore$populateNeighbours(Map<Map<Property<?>, Comparable<?>>, S> states, CallbackInfo ci) {
        if (FerriteConfig.NEIGHBOR_LOOKUP.isEnabled()) {
            StateHolderImpl.populateNeighbors(states, this);
            ci.cancel();
        }
    }

    @Override
    public FastMap<S> getStateMap() {
        return ferritecore$globalTable;
    }

    @Override
    public void setStateMap(FastMap<S> newValue) {
        ferritecore$globalTable = newValue;
    }

    @Override
    public int getStateIndex() {
        return ferritecore$globalTableIndex;
    }

    @Override
    public void setStateIndex(int newValue) {
        ferritecore$globalTableIndex = newValue;
    }

    @Override
    public ImmutableMap<Property<?>, Comparable<?>> getVanillaPropertyMap() {
        return values;
    }

    @Override
    public void replacePropertyMap(ImmutableMap<Property<?>, Comparable<?>> newMap) {
        values = newMap;
    }

    @Override
    public Table<Property<?>, Comparable<?>, S> getNeighborTable() {
        return neighbours;
    }

    @Override
    public void setNeighborTable(Table<Property<?>, Comparable<?>, S> table) {
        neighbours = table;
    }
}
