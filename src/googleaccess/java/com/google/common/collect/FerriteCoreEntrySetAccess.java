package com.google.common.collect;

import java.util.Map;

/**
 * Redeclares the package-private members of Guava's {@code ImmutableSet} as public so
 * {@code FastMapEntryEntrySet} can extend it cleanly across Forge/ModLauncher classloaders.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public abstract class FerriteCoreEntrySetAccess<K, V> extends ImmutableSet<Map.Entry<K, V>> {

    public FerriteCoreEntrySetAccess() {
    }

    @Override
    public abstract boolean isPartialView();
}
