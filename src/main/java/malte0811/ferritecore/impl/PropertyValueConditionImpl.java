package malte0811.ferritecore.impl;

import com.google.common.base.Splitter;
import malte0811.ferritecore.util.PredicateHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;
import org.apache.commons.lang3.tuple.Pair;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Caches and canonicalizes multipart {@code KeyValueCondition} predicates across models.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public final class PropertyValueConditionImpl {
    private static final Map<Pair<Property<?>, Comparable<?>>, Predicate<BlockState>> STATE_HAS_PROPERTY_CACHE =
            new ConcurrentHashMap<>();

    private PropertyValueConditionImpl() {
    }

    public static Predicate<BlockState> getPredicate(
            StateDefinition<Block, BlockState> stateContainer, String key, String value, Splitter splitter
    ) {
        Property<?> property = stateContainer.getProperty(key);
        if (property == null) {
            throw new RuntimeException(String.format(
                    "Unknown property '%s' on '%s'", key, stateContainer.getOwner()
            ));
        }
        String valueNoInvert = value;
        boolean invert = !valueNoInvert.isEmpty() && valueNoInvert.charAt(0) == '!';
        if (invert) {
            valueNoInvert = valueNoInvert.substring(1);
        }

        List<String> matchedStates = splitter.splitToList(valueNoInvert);
        if (matchedStates.isEmpty()) {
            throw new RuntimeException(String.format(
                    "Empty value '%s' for property '%s' on '%s'",
                    value, key, stateContainer.getOwner()
            ));
        }
        Predicate<BlockState> isMatchedState;
        if (matchedStates.size() == 1) {
            isMatchedState = makePropertyPredicate(stateContainer, property, valueNoInvert, key, value);
        } else {
            List<Predicate<BlockState>> subPredicates = new ArrayList<>(matchedStates.size());
            for (String subValue : matchedStates) {
                subPredicates.add(makePropertyPredicate(stateContainer, property, subValue, key, value));
            }
            PredicateHelper.canonize(subPredicates);
            isMatchedState = Deduplicator.or(subPredicates);
        }
        return invert ? isMatchedState.negate() : isMatchedState;
    }

    private static <T extends Comparable<T>> Predicate<BlockState> makePropertyPredicate(
            StateDefinition<Block, BlockState> container,
            Property<T> property,
            String subValue,
            String key,
            String value
    ) {
        Optional<T> optional = property.getValue(subValue);
        if (optional.isEmpty()) {
            throw new RuntimeException(String.format(
                    "Unknown value '%s' for property '%s' on '%s' in '%s'",
                    subValue, key, container.getOwner(), value
            ));
        }
        T unwrapped = optional.get();
        return STATE_HAS_PROPERTY_CACHE.computeIfAbsent(
                Pair.of(property, unwrapped),
                pair -> {
                    Comparable<?> valueInt = pair.getRight();
                    Property<?> propInt = pair.getLeft();
                    return state -> state.getValue(propInt).equals(valueInt);
                }
        );
    }

    public static void clearCache() {
        STATE_HAS_PROPERTY_CACHE.clear();
    }
}
