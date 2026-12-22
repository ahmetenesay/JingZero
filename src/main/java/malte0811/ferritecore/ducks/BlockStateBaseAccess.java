package malte0811.ferritecore.ducks;

/**
 * Direct non-reflective accessor implemented on {@code BlockBehaviour$BlockStateBase}.
 * Eliminates fragile SRG field reflection across dev MCP and obfuscated Forge environments.
 * Adapted from malte0811's FerriteCore (MIT License) for MC 1.20.1 / JingZero.
 */
public interface BlockStateBaseAccess {
    BlockStateCacheAccess ferritecore$getCache();
}
