package net.caffeinemc.lithium.common.util.collections;

import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.util.Mth;

import java.util.function.Predicate;

/**
 * A bounded, lock-free lossy hashtable storing a mapping from object keys to booleans.
 * Collisions safely overwrite the slot because deterministic predicates can always recompute.
 * <p>
 * Ported from CaffeineMC Lithium (LGPLv3). See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public final class Object2BooleanCacheTable<T> {
    private final int mask;
    private final Node<T>[] nodes;
    private final Predicate<T> operator;

    @SuppressWarnings("unchecked")
    public Object2BooleanCacheTable(int capacity, Predicate<T> operator) {
        int pow2 = Mth.smallestEncompassingPowerOfTwo(Math.max(2, capacity));
        this.mask = pow2 - 1;
        this.nodes = (Node<T>[]) new Node[pow2];
        this.operator = operator;
    }

    private static <T> int hash(T key) {
        return HashCommon.mix(key.hashCode());
    }

    public boolean get(T key) {
        int idx = hash(key) & this.mask;
        Node<T> node = this.nodes[idx];
        if (node != null && key.equals(node.key)) {
            return node.value;
        }
        boolean value = this.operator.test(key);
        this.nodes[idx] = new Node<>(key, value);
        return value;
    }

    private record Node<T>(T key, boolean value) {
    }
}
