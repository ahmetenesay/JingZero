package net.chiretallyn.mkl;

import net.chiretallyn.jing_zero.NativeLoader;
import net.chiretallyn.jing_zero.platform.PlatformConstants;
import net.chiretallyn.jing_zero.platform.annotations.NativeCapability;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * High-performance native library loader for Intel oneAPI Math Kernel Library (oneMKL) Java bindings.
 * Delegates extraction and cryptographic validation directly to {@link NativeLoader}.
 */
@NativeCapability(
        id = "mkl",
        platforms = {"windows-x64", "linux-x64", "macos-x64"},
        required = false,
        defaultTier = 0,
        fallbackHint = "JDK25-VectorAPI"
)
public final class MklLoader {

    private static final Logger LOGGER = Logger.getLogger(MklLoader.class.getName());

    public static final int MKL_THREADING_INTEL = 0;
    public static final int MKL_THREADING_SEQUENTIAL = 1;
    public static final int MKL_THREADING_PGI = 2;
    public static final int MKL_THREADING_GNU = 3;
    public static final int MKL_THREADING_TBB = 4;

    public static final NativeLoader.LibrarySpec SPEC = NativeLoader.spec("mkl")
            .primary("windows-x64", "mkl_rt.3.dll",
                    "libimalloc.dll", "tbb12.dll", "mkl_core.3.dll", "mkl_tbb_thread.3.dll",
                    "mkl_def.3.dll", "mkl_mc3.3.dll", "mkl_avx2.3.dll", "mkl_avx512.3.dll",
                    "mkl_vml_def.3.dll", "mkl_vml_avx2.3.dll", "mkl_vml_avx512.3.dll")
            .primary("linux-x64", "libmkl_rt.so.3",
                    "libtbb.so.12", "libmkl_core.so.3", "libmkl_tbb_thread.so.3",
                    "libmkl_def.so.3", "libmkl_avx2.so.3", "libmkl_avx512.so.3")
            .primary("macos-x64", "libmkl_rt.2.dylib",
                    "libmkl_core.2.dylib", "libmkl_tbb_thread.2.dylib")
            .systemFallbacks("mkl_rt.3", "mkl_rt", "mkl_rt.2", "libmkl_rt.so", "libmkl_rt.dylib");

    private static volatile boolean loaded = false;
    private static NativeLoader.LoadResult loadResult = null;

    private MklLoader() {}

    public static synchronized void load() {
        if (loaded) return;
        // Strict x64 architecture enforcement for oneMKL (JIT-folded via PlatformConstants.ALLOW_MKL)
        if (!PlatformConstants.ALLOW_MKL) {
            throw new UnsupportedOperationException("[MklLoader] Intel oneMKL is disabled or unsupported on "
                    + PlatformConstants.HOST_PLATFORM.getId() + " (falling back to JDK25 Vector API).");
        }

        // TBB must be active for MKL TBB threading layer
        TbbLoader.ensureLoaded();

        loadResult = NativeLoader.load(SPEC);
        if (!loadResult.isSuccess()) {
            throw new UnsatisfiedLinkError(loadResult.getDetail());
        }

        configureMklThreadingLayer();
        loaded = true;
    }

    private static void configureMklThreadingLayer() {
        try {
            SymbolLookup lookup = getLookup();
            var setThreadingOpt = lookup.find("MKL_Set_Threading_Layer");
            if (setThreadingOpt.isPresent()) {
                Linker linker = Linker.nativeLinker();
                MethodHandle setThreading = linker.downcallHandle(
                        setThreadingOpt.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
                );
                int result = (int) setThreading.invokeExact(MKL_THREADING_TBB);
                LOGGER.info("[MklLoader] Configured MKL threading layer to oneTBB (result=" + result + ")");
            }
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[MklLoader] Could not set MKL threading layer: " + t.getMessage());
        }
    }

    public static void ensureLoaded() {
        if (!loaded) load();
    }

    public static void initialize() {
        ensureLoaded();
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static boolean isAvailable() {
        try {
            ensureLoaded();
            return loaded;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Path getLoadedPath() {
        return loadResult != null ? loadResult.getLoadedPath() : null;
    }

    public static SymbolLookup getLookup() {
        return loadResult != null ? loadResult.getLookup() : SymbolLookup.loaderLookup();
    }

    public static NativeLoader.Platform getPlatform() {
        return NativeLoader.getCurrentPlatform();
    }
}
