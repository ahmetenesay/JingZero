package malte0811.ferritecore.mixin.config;

/**
 * Runtime feature flags for FerriteCore modules integrated into JingZero.
 * System property overrides ({@code -Dferritecore.<option>=true|false}) remain supported.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public final class FerriteConfig {
    public static final Option NEIGHBOR_LOOKUP = new Option("replaceNeighborLookup", true);
    public static final Option PROPERTY_MAP = new Option("replacePropertyMap", true);
    public static final Option PREDICATES = new Option("cacheMultipartPredicates", true);
    public static final Option MRL_CACHE = new Option("modelResourceLocations", true);
    public static final Option DEDUP_MULTIPART = new Option("multipartDeduplication", true);
    public static final Option DEDUP_BLOCKSTATE_CACHE = new Option("blockstateCacheDeduplication", true);
    public static final Option DEDUP_QUADS = new Option("bakedQuadDeduplication", true);
    public static final Option COMPACT_FAST_MAP = new Option("compactFastMap", false);
    public static final Option POPULATE_NEIGHBOR_TABLE = new Option("populateNeighborTable", false);

    private FerriteConfig() {
    }

    public static final class Option {
        private final String name;
        private final boolean enabled;

        private Option(String name, boolean defaultValue) {
            this.name = name;
            String prop = System.getProperty("ferritecore." + name);
            this.enabled = prop != null ? Boolean.parseBoolean(prop) : defaultValue;
        }

        public String getName() {
            return name;
        }

        public boolean isEnabled() {
            return enabled;
        }
    }
}
