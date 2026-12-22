package malte0811.ferritecore.fastmap;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Shared multi-dimensional lookup table across all states of a block/fluid container,
 * eliminating per-state Guava neighbor tables and explicit property maps.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public class FastMap<Value> {
    private final List<FastMapKey<?>> keys;
    private final List<Value> valueMatrix;
    private final Map<Property<?>, Integer> toKeyIndex;
    private final ImmutableSet<Property<?>> propertySet;

    public FastMap(
            Collection<Property<?>> properties, Map<Map<Property<?>, Comparable<?>>, Value> valuesMap, boolean compact
    ) {
        List<FastMapKey<?>> keys = new ArrayList<>(properties.size());
        int factorUpTo = 1;
        ImmutableMap.Builder<Property<?>, Integer> toKeyIndex = ImmutableMap.builder();
        for (Property<?> prop : properties) {
            toKeyIndex.put(prop, keys.size());
            FastMapKey<?> nextKey = compact
                    ? new CompactFastMapKey<>(prop, factorUpTo)
                    : new BinaryFastMapKey<>(prop, factorUpTo);
            keys.add(nextKey);
            factorUpTo *= nextKey.getFactorToNext();
        }
        this.keys = ImmutableList.copyOf(keys);
        this.toKeyIndex = toKeyIndex.build();

        List<Value> valuesList = new ArrayList<>(factorUpTo);
        for (int i = 0; i < factorUpTo; ++i) {
            valuesList.add(null);
        }
        for (Map.Entry<Map<Property<?>, Comparable<?>>, Value> state : valuesMap.entrySet()) {
            valuesList.set(getIndexOf(state.getKey()), state.getValue());
        }
        this.valueMatrix = Collections.unmodifiableList(valuesList);
        this.propertySet = ImmutableSet.copyOf(properties);
    }

    @Nullable
    public <T extends Comparable<T>> Value with(int oldIndex, Property<T> prop, T value) {
        final FastMapKey<T> keyToChange = getKeyFor(prop);
        if (keyToChange == null) {
            return null;
        }
        int newIndex = keyToChange.replaceIn(oldIndex, value);
        if (newIndex < 0) {
            return null;
        }
        return valueMatrix.get(newIndex);
    }

    public int getIndexOf(Map<Property<?>, Comparable<?>> state) {
        int id = 0;
        for (FastMapKey<?> k : keys) {
            id += k.toPartialMapIndex(state.get(k.getProperty()));
        }
        return id;
    }

    @Nullable
    public <T extends Comparable<T>> T getValue(int stateIndex, Property<T> property) {
        final FastMapKey<T> propId = getKeyFor(property);
        if (propId == null) {
            return null;
        }
        return propId.getValue(stateIndex);
    }

    @Nullable
    public Comparable<?> getValue(int stateIndex, Object key) {
        if (key instanceof Property<?> prop) {
            return getValue(stateIndex, prop);
        }
        return null;
    }

    public Map.Entry<Property<?>, Comparable<?>> getEntry(int propertyIndex, int stateIndex) {
        FastMapKey<?> key = getKey(propertyIndex);
        return new AbstractMap.SimpleImmutableEntry<>(key.getProperty(), key.getValue(stateIndex));
    }

    public Comparable<?> getValueByPropertyIndex(int propertyIndex, int stateIndex) {
        return getKey(propertyIndex).getValue(stateIndex);
    }

    @SuppressWarnings("unchecked")
    public <T extends Comparable<T>> Value withUnsafe(int globalTableIndex, Property<T> property, Object newValue) {
        return with(globalTableIndex, property, (T) newValue);
    }

    public int numProperties() {
        return keys.size();
    }

    public FastMapKey<?> getKey(int keyIndex) {
        return keys.get(keyIndex);
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private <T extends Comparable<T>> FastMapKey<T> getKeyFor(Property<T> prop) {
        Integer index = toKeyIndex.get(prop);
        return index == null ? null : (FastMapKey<T>) getKey(index);
    }

    public boolean isSingleState() {
        return valueMatrix.size() == 1;
    }

    public ImmutableSet<Property<?>> getPropertySet() {
        return propertySet;
    }
}
