package com.google.common.collect;

import java.util.Map;

/**
 * Redeclares the package-private members of Guava's {@code ImmutableMap} as public so
 * {@code FastMapEntryImmutableMap} can extend it cleanly across Forge/ModLauncher classloaders.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public abstract class FerriteCoreImmutableMapAccess<K, V> extends ImmutableMap<K, V> {

    public FerriteCoreImmutableMapAccess() {
    }

    @Override
    public abstract ImmutableSet<Map.Entry<K, V>> createEntrySet();

    @Override
    public abstract boolean isPartialView();

    @Override
    public abstract ImmutableSet<K> createKeySet();

    @Override
    public abstract ImmutableCollection<V> createValues();
}
