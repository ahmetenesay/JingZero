package net.chiretallyn;

/**
 * Global accessor bridge for {@link net.chiretallyn.jing_zero.NativeLoader}.
 *
 * @deprecated Use {@link net.chiretallyn.jing_zero.NativeLoader} directly.
 */
@Deprecated(since = "1.0.0")
public final class NativeLoader {
    private NativeLoader() {}

    public static net.chiretallyn.jing_zero.NativeLoader.Platform getCurrentPlatform() {
        return net.chiretallyn.jing_zero.NativeLoader.getCurrentPlatform();
    }

    public static java.nio.file.Path getMinecraftNativesDir() {
        return net.chiretallyn.jing_zero.NativeLoader.getMinecraftNativesDir();
    }

    public static net.chiretallyn.jing_zero.NativeLoader.LibrarySpec spec(String moduleName) {
        return net.chiretallyn.jing_zero.NativeLoader.spec(moduleName);
    }

    public static net.chiretallyn.jing_zero.NativeLoader.LoadResult load(net.chiretallyn.jing_zero.NativeLoader.LibrarySpec spec) {
        return net.chiretallyn.jing_zero.NativeLoader.load(spec);
    }
}
