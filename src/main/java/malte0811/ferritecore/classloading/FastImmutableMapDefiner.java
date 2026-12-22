package malte0811.ferritecore.classloading;

import com.google.common.base.Preconditions;
import com.google.common.base.Suppliers;
import com.google.common.collect.ImmutableMap;
import malte0811.ferritecore.ducks.FastMapStateHolder;
import net.minecraft.world.level.block.state.properties.Property;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.function.Supplier;

/**
 * Defines Guava-package helper superclasses ({@code FerriteCoreEntrySetAccess},
 * {@code FerriteCoreImmutableMapAccess}) in the same {@link ClassLoader} as {@link ImmutableMap}
 * so ModLauncher/Forge classloader boundaries never break package-private method overrides.
 * Ported from malte0811's FerriteCore (MIT License) for Java 25 / JingZero.
 */
public class FastImmutableMapDefiner {
    public static final String GOOGLE_ACCESS_PREFIX = "/googleaccess/";
    public static final String GOOGLE_ACCESS_SUFFIX = ".class_manual";
    private static final Logger LOGGER = LogManager.getLogger("FerriteCore - class definer");
    private static final Supplier<Definer> DEFINE_CLASS = Suppliers.memoize(() -> {
        try {
            Method makePrivateLookup = MethodHandles.class.getMethod(
                    "privateLookupIn", Class.class, MethodHandles.Lookup.class
            );
            Object privateLookup = makePrivateLookup.invoke(null, ImmutableMap.class, MethodHandles.lookup());
            Method defineClass = MethodHandles.Lookup.class.getMethod("defineClass", byte[].class);
            LOGGER.info("Using Java 9+ class definer");
            return (bytes, name) -> (Class<?>) defineClass.invoke(privateLookup, (Object) bytes);
        } catch (Exception x) {
            try {
                Method defineClass = ClassLoader.class.getDeclaredMethod(
                        "defineClass", String.class, byte[].class, int.class, int.class
                );
                defineClass.setAccessible(true);
                ClassLoader loader = ImmutableMap.class.getClassLoader();
                LOGGER.info("Using legacy ClassLoader class definer");
                return (bytes, name) -> (Class<?>) defineClass.invoke(loader, name, bytes, 0, bytes.length);
            } catch (NoSuchMethodException e) {
                throw new RuntimeException(e);
            }
        }
    });

    private static final Supplier<MethodHandle> MAKE_IMMUTABLE_FAST_MAP = Suppliers.memoize(() -> {
        try {
            defineInAppClassloader("com.google.common.collect.FerriteCoreEntrySetAccess");
            defineInAppClassloader("com.google.common.collect.FerriteCoreImmutableMapAccess");
            Class<?> map = Class.forName("malte0811.ferritecore.fastmap.immutable.FastMapEntryImmutableMap");
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            return lookup.findConstructor(map, MethodType.methodType(void.class, FastMapStateHolder.class));
        } catch (Throwable x) {
            throw new RuntimeException(x);
        }
    });

    @SuppressWarnings("unchecked")
    public static ImmutableMap<Property<?>, Comparable<?>> makeMap(FastMapStateHolder<?> state) {
        try {
            return (ImmutableMap<Property<?>, Comparable<?>>) MAKE_IMMUTABLE_FAST_MAP.get().invoke(state);
        } catch (Error e) {
            throw e;
        } catch (Throwable x) {
            throw new RuntimeException(x);
        }
    }

    private static void defineInAppClassloader(String name) throws Exception {
        ClassLoader targetLoader = ImmutableMap.class.getClassLoader();
        if (targetLoader == FastImmutableMapDefiner.class.getClassLoader()) {
            // Same classloader (e.g. unit test / JavaExec classpath): already directly visible
            Class.forName(name, false, targetLoader);
            return;
        }
        try {
            Class.forName(name, false, targetLoader);
            return;
        } catch (ClassNotFoundException ignored) {
        }
        String resourcePath = GOOGLE_ACCESS_PREFIX + name.replace('.', '/') + GOOGLE_ACCESS_SUFFIX;
        try (InputStream byteInput = FastImmutableMapDefiner.class.getResourceAsStream(resourcePath)) {
            Preconditions.checkState(byteInput != null, "Missing FerriteCore googleaccess resource: %s", resourcePath);
            byte[] classBytes = byteInput.readAllBytes();
            Class<?> loaded = DEFINE_CLASS.get().define(classBytes, name);
            Preconditions.checkState(loaded.getClassLoader() == targetLoader,
                    "Unexpected classloader for %s", name);
        }
    }

    private interface Definer {
        Class<?> define(byte[] bytes, String name) throws Exception;
    }
}
