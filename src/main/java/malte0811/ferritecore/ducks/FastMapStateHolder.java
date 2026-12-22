package malte0811.ferritecore.ducks;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Table;
import malte0811.ferritecore.fastmap.FastMap;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Duck interface implemented on {@code StateHolder} replacing Guava tables and explicit property maps.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public interface FastMapStateHolder<S> {
    FastMap<S> getStateMap();

    void setStateMap(FastMap<S> newValue);

    int getStateIndex();

    void setStateIndex(int newValue);

    ImmutableMap<Property<?>, Comparable<?>> getVanillaPropertyMap();

    void replacePropertyMap(ImmutableMap<Property<?>, Comparable<?>> newMap);

    Table<Property<?>, Comparable<?>, S> getNeighborTable();

    void setNeighborTable(Table<Property<?>, Comparable<?>, S> table);
}
