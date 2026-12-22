package malte0811.ferritecore.fastmap;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import net.minecraft.Util;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Converts between block/fluid {@link Property} values and dense zero-based indices.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public abstract class PropertyIndexer<T extends Comparable<T>> {
    private static final Map<Property<?>, PropertyIndexer<?>> KNOWN_INDEXERS = new Object2ObjectOpenCustomHashMap<>(
            Util.identityStrategy()
    );

    private final Property<T> property;
    private final int numValues;

    protected PropertyIndexer(Property<T> property) {
        this.property = property;
        this.numValues = property.getPossibleValues().size();
    }

    @SuppressWarnings("unchecked")
    public static <T extends Comparable<T>> PropertyIndexer<T> makeIndexer(Property<T> prop) {
        synchronized (KNOWN_INDEXERS) {
            PropertyIndexer<?> unchecked = KNOWN_INDEXERS.computeIfAbsent(prop, propInner -> {
                PropertyIndexer<?> result = null;
                if (propInner instanceof BooleanProperty bp) {
                    result = new BoolIndexer(bp);
                } else if (propInner instanceof IntegerProperty ip) {
                    result = new IntIndexer(ip);
                } else if (WeirdVanillaDirectionIndexer.isApplicable(propInner)) {
                    result = new WeirdVanillaDirectionIndexer((Property<Direction>) propInner);
                } else if (propInner instanceof EnumProperty<?> ep) {
                    result = new EnumIndexer<>(ep);
                }
                if (result == null || !result.isValid()) {
                    return new GenericIndexer<>(propInner);
                }
                return result;
            });
            return (PropertyIndexer<T>) unchecked;
        }
    }

    public Property<T> getProperty() {
        return property;
    }

    public int numValues() {
        return numValues;
    }

    @Nullable
    public abstract T byIndex(int index);

    public abstract int toIndex(T value);

    protected boolean isValid() {
        Collection<T> allowed = getProperty().getPossibleValues();
        int index = 0;
        for (T val : allowed) {
            if (toIndex(val) != index || !val.equals(byIndex(index))) {
                return false;
            }
            ++index;
        }
        return true;
    }

    private static class BoolIndexer extends PropertyIndexer<Boolean> {
        protected BoolIndexer(BooleanProperty property) {
            super(property);
        }

        @Override
        @Nullable
        public Boolean byIndex(int index) {
            return switch (index) {
                case 0 -> Boolean.TRUE;
                case 1 -> Boolean.FALSE;
                default -> null;
            };
        }

        @Override
        public int toIndex(Boolean value) {
            return value ? 0 : 1;
        }
    }

    private static class IntIndexer extends PropertyIndexer<Integer> {
        private final int min;

        protected IntIndexer(IntegerProperty property) {
            super(property);
            this.min = property.getPossibleValues().stream().min(Comparator.naturalOrder()).orElse(0);
        }

        @Override
        @Nullable
        public Integer byIndex(int index) {
            return (index >= 0 && index < numValues()) ? index + min : null;
        }

        @Override
        public int toIndex(Integer value) {
            return value - min;
        }
    }

    private static class EnumIndexer<E extends Enum<E> & StringRepresentable> extends PropertyIndexer<E> {
        private final int ordinalOffset;
        private final E[] enumValues;

        protected EnumIndexer(EnumProperty<E> property) {
            super(property);
            this.ordinalOffset = property.getPossibleValues().stream().mapToInt(Enum::ordinal).min().orElse(0);
            this.enumValues = getProperty().getValueClass().getEnumConstants();
        }

        @Override
        @Nullable
        public E byIndex(int index) {
            final int arrayIndex = index + ordinalOffset;
            return (arrayIndex >= 0 && arrayIndex < enumValues.length) ? enumValues[arrayIndex] : null;
        }

        @Override
        public int toIndex(E value) {
            return value.ordinal() - ordinalOffset;
        }
    }

    private static class WeirdVanillaDirectionIndexer extends PropertyIndexer<Direction> {
        private static final Direction[] ORDER = {
                Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.UP, Direction.DOWN
        };

        WeirdVanillaDirectionIndexer(Property<Direction> prop) {
            super(prop);
            Preconditions.checkState(isValid());
        }

        static boolean isApplicable(Property<?> prop) {
            Collection<?> values = prop.getPossibleValues();
            return values.size() == ORDER.length && Arrays.equals(ORDER, values.toArray());
        }

        @Override
        @Nullable
        public Direction byIndex(int index) {
            return (index >= 0 && index < ORDER.length) ? ORDER[index] : null;
        }

        @Override
        public int toIndex(Direction value) {
            return switch (value) {
                case NORTH -> 0;
                case EAST -> 1;
                case SOUTH -> 2;
                case WEST -> 3;
                case UP -> 4;
                case DOWN -> 5;
            };
        }
    }

    private static class GenericIndexer<T extends Comparable<T>> extends PropertyIndexer<T> {
        private final Map<Comparable<?>, Integer> toValueIndex;
        private final List<T> values;

        protected GenericIndexer(Property<T> property) {
            super(property);
            this.values = ImmutableList.copyOf(property.getPossibleValues());
            ImmutableMap.Builder<Comparable<?>, Integer> builder = ImmutableMap.builder();
            for (int i = 0; i < this.values.size(); i++) {
                builder.put(this.values.get(i), i);
            }
            this.toValueIndex = builder.build();
        }

        @Override
        @Nullable
        public T byIndex(int index) {
            return (index >= 0 && index < values.size()) ? values.get(index) : null;
        }

        @Override
        public int toIndex(T value) {
            return toValueIndex.getOrDefault(value, -1);
        }
    }
}
