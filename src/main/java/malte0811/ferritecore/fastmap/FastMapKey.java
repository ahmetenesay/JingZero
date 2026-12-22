package malte0811.ferritecore.fastmap;

import net.minecraft.world.level.block.state.properties.Property;

/**
 * Base indexing strategy for a single block/fluid {@link Property} inside a {@link FastMap}.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public abstract class FastMapKey<T extends Comparable<T>> {
    private final PropertyIndexer<T> indexer;

    protected FastMapKey(Property<T> property) {
        this.indexer = PropertyIndexer.makeIndexer(property);
    }

    abstract T getValue(int mapIndex);

    abstract int replaceIn(int mapIndex, T newValue);

    abstract int toPartialMapIndex(Comparable<?> value);

    abstract int getFactorToNext();

    public final int numValues() {
        return indexer.numValues();
    }

    public final Property<T> getProperty() {
        return indexer.getProperty();
    }

    @SuppressWarnings("unchecked")
    protected final int getInternalIndex(Comparable<?> value) {
        return indexer.toIndex((T) value);
    }

    protected final T byInternalIndex(int internalIndex) {
        return indexer.byIndex(internalIndex);
    }
}
