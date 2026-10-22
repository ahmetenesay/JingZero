package net.chiretallyn.mkl;

import net.chiretallyn.mkl.types.*;
import net.chiretallyn.mkl.callbacks.*;
import net.chiretallyn.tbb.TbbLoader;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * High-performance native library loader for Intel oneAPI Math Kernel Library (oneMKL) Java bindings.
 * <p>
 * Constraints & Guarantees:
 * <ul>
 *   <li>Strictly supported on <b>x64 architectures only across 3 operating systems</b>:
 *       Windows-x64, Linux-x64, macOS-x64. All other architectures (ARM64, x86) are explicitly rejected.</li>
 *   <li>Extracts native libraries to Minecraft's natives directory (or .minecraft/natives/jing_zero/mkl)</li>
 *   <li>Bridges Intel oneTBB binaries from {@code /natives/tbb/} and {@link TbbLoader} directly into MKL's runtime scope</li>
 *   <li>Explicitly configures MKL Single Dynamic Library (SDL) to use oneTBB threading layer (bypassing missing OpenMP)</li>
 *   <li>Performs SHA-256 cryptographic integrity verification on every startup</li>
 *   <li>Integrates directly with Java 25 Panama {@link SymbolLookup#loaderLookup()}</li>
 * </ul>
 */
public final class MklLoader {

    private static final Logger LOGGER = Logger.getLogger(MklLoader.class.getName());

    /** MKL_Set_Threading_Layer constants (from mkl_service.h) */
    public static final int MKL_THREADING_INTEL = 0;
    public static final int MKL_THREADING_SEQUENTIAL = 1;
    public static final int MKL_THREADING_PGI = 2;
    public static final int MKL_THREADING_GNU = 3;
    public static final int MKL_THREADING_TBB = 4;

    public enum Platform {
        WINDOWS_X64("windows-x64", "mkl_rt.3.dll", "tbb12.dll", new String[] {
                "libimalloc.dll",
                "tbb12.dll",
                "mkl_core.3.dll",
                "mkl_tbb_thread.3.dll",
                "mkl_sequential.3.dll",
                "mkl_def.3.dll",
                "mkl_mc3.3.dll",
                "mkl_avx2.3.dll",
                "mkl_avx512.3.dll",
                "mkl_avx10.3.dll",
                "mkl_vml_def.3.dll",
                "mkl_vml_mc3.3.dll",
                "mkl_vml_avx2.3.dll",
                "mkl_vml_avx512.3.dll",
                "mkl_vml_avx10.3.dll",
                "mkl_vml_cmpt.3.dll",
                "mkl_tbb_threadd.3.dll",
                "mkl_intel_thread.3.dll",
                "mkl_cdft_core.2.dll",
                "mkl_scalapack_lp64.2.dll",
                "mkl_scalapack_ilp64.2.dll",
                "mkl_blacs_lp64.2.dll",
                "mkl_blacs_ilp64.2.dll",
                "mkl_blacs_intelmpi_lp64.2.dll",
                "mkl_blacs_intelmpi_ilp64.2.dll",
                "mkl_blacs_msmpi_lp64.2.dll",
                "mkl_blacs_msmpi_ilp64.2.dll",
                "mkl_sycl_blas.6.dll",
                "mkl_sycl_blasd.6.dll",
                "mkl_sycl_data_fitting.6.dll",
                "mkl_sycl_data_fittingd.6.dll",
                "mkl_sycl_dft.6.dll",
                "mkl_sycl_dftd.6.dll",
                "mkl_sycl_lapack.6.dll",
                "mkl_sycl_lapackd.6.dll",
                "mkl_sycl_rng.6.dll",
                "mkl_sycl_rngd.6.dll",
                "mkl_sycl_sparse.6.dll",
                "mkl_sycl_sparsed.6.dll",
                "mkl_sycl_stats.6.dll",
                "mkl_sycl_statsd.6.dll",
                "mkl_sycl_vm.6.dll",
                "mkl_sycl_vmd.6.dll"
        }),
        LINUX_X64("linux-x64", "libmkl_rt.so.3", "libtbb.so.12", new String[] {
                "libtbb.so.12",
                "libmkl_core.so.3",
                "libmkl_core.so",
                "libmkl_tbb_thread.so.3",
                "libmkl_tbb_thread.so",
                "libmkl_sequential.so.3",
                "libmkl_sequential.so",
                "libmkl_def.so.3",
                "libmkl_mc3.so.3",
                "libmkl_avx2.so.3",
                "libmkl_avx512.so.3",
                "libmkl_avx10.so.3",
                "libmkl_vml_def.so.3",
                "libmkl_vml_avx2.so.3",
                "libmkl_vml_avx512.so.3",
                "libmkl_vml_avx10.so.3",
                "libmkl_vml_mc3.so.3",
                "libmkl_vml_cmpt.so.3",
                "libmkl_intel_lp64.so.3",
                "libmkl_intel_lp64.so",
                "libmkl_intel_ilp64.so.3",
                "libmkl_intel_ilp64.so",
                "libmkl_intel_thread.so.3",
                "libmkl_intel_thread.so",
                "libmkl_gnu_thread.so.3",
                "libmkl_gnu_thread.so",
                "libmkl_gf_lp64.so.3",
                "libmkl_gf_lp64.so",
                "libmkl_gf_ilp64.so.3",
                "libmkl_gf_ilp64.so",
                "libmkl_rt.so"
        }),
        MACOS_X64("macos-x64", "libmkl_rt.2.dylib", "libtbb.12.dylib", new String[] {
                "libtbb.12.dylib",
                "libmkl_core.2.dylib",
                "libmkl_core.dylib",
                "libmkl_tbb_thread.2.dylib",
                "libmkl_tbb_thread.dylib",
                "libmkl_sequential.2.dylib",
                "libmkl_sequential.dylib",
                "libmkl_mc3.2.dylib",
                "libmkl_avx.2.dylib",
                "libmkl_avx2.2.dylib",
                "libmkl_avx512.2.dylib",
                "libmkl_vml_avx.2.dylib",
                "libmkl_vml_avx2.2.dylib",
                "libmkl_vml_avx512.2.dylib",
                "libmkl_vml_mc3.2.dylib",
                "libmkl_intel_lp64.2.dylib",
                "libmkl_intel_lp64.dylib",
                "libmkl_intel_ilp64.2.dylib",
                "libmkl_intel_ilp64.dylib",
                "libmkl_intel_thread.2.dylib",
                "libmkl_intel_thread.dylib",
                "libmkl_cdft_core.2.dylib",
                "libmkl_cdft_core.dylib",
                "libmkl_scalapack_lp64.2.dylib",
                "libmkl_scalapack_lp64.dylib",
                "libmkl_scalapack_ilp64.2.dylib",
                "libmkl_scalapack_ilp64.dylib",
                "libmkl_blacs_mpich_lp64.2.dylib",
                "libmkl_blacs_mpich_lp64.dylib",
                "libmkl_blacs_mpich_ilp64.2.dylib",
                "libmkl_blacs_mpich_ilp64.dylib",
                "libmkl_rt.dylib",
                "mkl_msg.cat"
        });

        private final String id;
        private final String primaryLib;
        private final String tbbLib;
        private final String[] companions;

        Platform(String id, String primaryLib, String tbbLib, String[] companions) {
            this.id = id;
            this.primaryLib = primaryLib;
            this.tbbLib = tbbLib;
            this.companions = companions != null ? companions : new String[0];
        }

        public String getId() {
            return id;
        }

        public String getPrimaryLib() {
            return primaryLib;
        }

        public String getTbbLib() {
            return tbbLib;
        }

        public String[] getCompanions() {
            return companions;
        }

        public String getResourcePath() {
            return "/natives/mkl/" + id + "/" + primaryLib;
        }

        public String getResourcePath(String fileName) {
            return "/natives/mkl/" + id + "/" + fileName;
        }

        public String getTbbResourcePath(String fileName) {
            return "/natives/tbb/" + id + "/" + fileName;
        }

        public String getFallbackResourcePath() {
            return "/natives/" + id + "/" + primaryLib;
        }

        public String getFallbackResourcePath(String fileName) {
            return "/natives/" + id + "/" + fileName;
        }
    }

    private static volatile boolean loaded = false;
    private static Platform currentPlatform = null;
    private static Path loadedPath = null;
    private static SymbolLookup mklLookup = null;

    private static final String[] KNOWN_ONEAPI_PATHS = {
            "C:\\Program Files (x86)\\Intel\\oneAPI\\mkl\\latest\\bin",
            "C:\\Program Files (x86)\\Intel\\oneAPI\\mkl\\latest\\redist\\intel64",
            "C:\\Program Files\\Intel\\oneAPI\\mkl\\latest\\bin",
            "C:\\Program Files\\Intel\\oneAPI\\mkl\\latest\\redist\\intel64"
    };

    private MklLoader() {
        // Utility class
    }

    /**
     * Ensures that Intel oneMKL and its dispatch modules are loaded.
     * Strictly x64 only. Thread-safe and idempotent.
     */
    public static synchronized void load() {
        if (loaded) {
            return;
        }

        currentPlatform = detectPlatform();
        LOGGER.info("[MklLoader] Initializing Intel oneMKL native loader for x64 platform: " + currentPlatform.getId());

        // 0. Ensure Intel oneTBB runtime dependency is loaded first via TbbLoader
        Path preloadedTbbPath = null;
        try {
            TbbLoader.ensureLoaded();
            preloadedTbbPath = resolveLoadedTbbPath();
            if (preloadedTbbPath != null) {
                LOGGER.info("[MklLoader] Detected active TbbLoader binary at: " + preloadedTbbPath);
            }
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[MklLoader] TBB dependency pre-load warning: " + t.getMessage());
        }

        Throwable lastError = null;

        // 1. Explicit override via System property (-Dmkl.library.path=...)
        String customPath = System.getProperty("mkl.library.path");
        if (customPath != null && !customPath.isBlank()) {
            Path path = Path.of(customPath);
            if (Files.isDirectory(path)) {
                tryLoadFromDirectory(path, preloadedTbbPath);
                if (loaded) return;
            } else if (Files.isRegularFile(path)) {
                try {
                    tryLoadFromDirectory(path.getParent(), preloadedTbbPath);
                    if (loaded) return;
                } catch (Throwable t) {
                    LOGGER.log(Level.WARNING, "[MklLoader] Failed loading from custom path: " + customPath, t);
                    lastError = t;
                }
            }
        }

        // 2. Development mode: check local project file paths (bridges src/main/resources/natives/tbb as well)
        Path devDir = Path.of("src", "main", "resources", "natives", "mkl", currentPlatform.getId());
        if (Files.isDirectory(devDir)) {
            tryLoadFromDirectory(devDir, preloadedTbbPath);
            if (loaded) return;
        }

        Path[] devPaths = new Path[] {
                devDir.resolve(currentPlatform.getPrimaryLib()),
                Path.of("src", "main", "resources", "natives", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
                Path.of("natives", "mkl", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
                Path.of("natives", "jing_zero", "mkl", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
                Path.of("natives", currentPlatform.getId(), currentPlatform.getPrimaryLib()),
                Path.of(currentPlatform.getPrimaryLib())
        };

        for (Path candidate : devPaths) {
            if (Files.isRegularFile(candidate)) {
                try {
                    tryLoadFromDirectory(candidate.getParent(), preloadedTbbPath);
                    if (loaded) return;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[MklLoader] Dev candidate not loadable: " + candidate, t);
                    if (lastError == null) lastError = t;
                }
            }
        }

        // 3. Classpath extraction to Minecraft's natives directory with SHA-256 integrity validation
        String resourcePath = currentPlatform.getResourcePath();
        try {
            byte[] resourceBytes = readResourceBytes(resourcePath);
            if (resourceBytes == null || resourceBytes.length == 0) {
                resourceBytes = readResourceBytes(currentPlatform.getFallbackResourcePath());
            }

            if (resourceBytes != null && resourceBytes.length > 0) {
                Path targetBinary = getOrExtractNativeBinary(resourceBytes, currentPlatform);
                if (targetBinary != null) {
                    Path targetDir = targetBinary.getParent();

                    // Bridge TBB binary into MKL's extraction directory so OS loader (LoadLibraryEx) finds it side-by-side
                    bridgeTbbDependency(targetDir, currentPlatform, preloadedTbbPath);

                    // Extract companion modules (checks /natives/mkl/, /natives/tbb/, and fallback paths)
                    extractCompanionBinaries(targetDir, currentPlatform);

                    // Preload companion libraries in strict dependency order
                    preloadCompanions(targetDir, currentPlatform);

                    loadFromPath(targetBinary);
                    return;
                }
            } else {
                LOGGER.fine("[MklLoader] Native library resource not found on classpath: " + resourcePath);
            }
        } catch (Throwable t) {
            LOGGER.log(Level.SEVERE, "[MklLoader] Failed resolving/extracting native library from JAR: " + resourcePath, t);
            lastError = t;
        }

        // 4. Intel oneAPI System Directory Discovery Fallback
        for (String p : KNOWN_ONEAPI_PATHS) {
            File oneapiDir = new File(p);
            if (oneapiDir.exists() && oneapiDir.isDirectory()) {
                File mklRt = new File(oneapiDir, currentPlatform.getPrimaryLib());
                if (mklRt.exists() && mklRt.isFile()) {
                    try {
                        tryLoadFromDirectory(mklRt.toPath().getParent(), preloadedTbbPath);
                        if (loaded) return;
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[MklLoader] Failed loading from oneAPI candidate: " + mklRt, t);
                        if (lastError == null) lastError = t;
                    }
                }
            }
        }

        // 5. Fallback: System.loadLibrary (standard OS library path)
        String[] fallbackLibs = new String[] { "mkl_rt.3", "mkl_rt", "mkl_rt.2" };
        for (String lib : fallbackLibs) {
            try {
                LOGGER.info("[MklLoader] Attempting System.loadLibrary(\"" + lib + "\")...");
                System.loadLibrary(lib);
                loaded = true;
                mklLookup = SymbolLookup.loaderLookup();
                configureMklThreadingLayer();
                LOGGER.info("[MklLoader] Successfully loaded " + lib + " via System.loadLibrary");
                return;
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[MklLoader] System.loadLibrary fallback failed for " + lib, t);
                if (lastError == null) lastError = t;
            }
        }

        throw new UnsatisfiedLinkError("[MklLoader] Could not load Intel oneMKL native library for platform "
                + currentPlatform.getId() + ". Last error: " + (lastError != null ? lastError.getMessage() : "unknown"));
    }

    /**
     * Queries TbbLoader or local dev paths to locate the already-extracted tbb12 binary.
     */
    private static Path resolveLoadedTbbPath() {
        try {
            // Try calling TbbLoader.getLoadedPath() reflectively or directly if available
            var method = TbbLoader.class.getMethod("getLoadedPath");
            Object result = method.invoke(null);
            if (result instanceof Path p && Files.isRegularFile(p)) {
                return p;
            }
        } catch (Throwable ignored) {
        }

        if (currentPlatform != null) {
            Path devTbb = Path.of("src", "main", "resources", "natives", "tbb",
                    currentPlatform.getId(), currentPlatform.getTbbLib());
            if (Files.isRegularFile(devTbb)) {
                return devTbb;
            }
        }
        return null;
    }

    /**
     * Ensures the TBB shared library is physically present in MKL's target directory
     * (or preloaded from TBB's directory) so Windows/Linux dynamic linkers can resolve
     * mkl_tbb_thread.3.dll -> tbb12.dll without PATH modifications.
     */
    private static void bridgeTbbDependency(Path mklDir, Platform platform, Path preloadedTbbPath) {
        if (mklDir == null) return;
        String tbbLib = platform.getTbbLib();
        Path targetTbb = mklDir.resolve(tbbLib);

        try {
            // 1. Check sibling dev directory: src/main/resources/natives/tbb/<platform>/<tbbLib>
            Path siblingTbbDir = mklDir.getParent() != null && mklDir.getParent().getParent() != null
                    ? mklDir.getParent().getParent().resolve("tbb").resolve(platform.getId()).resolve(tbbLib)
                    : null;

            if (siblingTbbDir != null && Files.isRegularFile(siblingTbbDir)) {
                try {
                    System.load(siblingTbbDir.toAbsolutePath().normalize().toString());
                    LOGGER.info("[MklLoader] Preloaded TBB directly from sibling TBB directory: " + siblingTbbDir);
                } catch (Throwable ignored) {}
            }

            // 2. If targetMklDir is writable and doesn't have tbb12.dll yet, copy from TbbLoader path or classpath /natives/tbb/
            if (!Files.isRegularFile(targetTbb) || getRealFileSize(targetTbb) == 0) {
                // Only write into non-source directories (avoid polluting src/main/resources/natives/mkl in git)
                boolean isSourceResourcesDir = mklDir.toString().replace('\\', '/').contains("src/main/resources");
                if (!isSourceResourcesDir) {
                    if (preloadedTbbPath != null && Files.isRegularFile(preloadedTbbPath)) {
                        Files.copy(preloadedTbbPath, targetTbb, StandardCopyOption.REPLACE_EXISTING);
                        LOGGER.info("[MklLoader] Bridged TBB binary from TbbLoader into MKL directory: " + targetTbb);
                    } else if (siblingTbbDir != null && Files.isRegularFile(siblingTbbDir)) {
                        Files.copy(siblingTbbDir, targetTbb, StandardCopyOption.REPLACE_EXISTING);
                        LOGGER.info("[MklLoader] Bridged TBB binary from sibling directory into MKL directory: " + targetTbb);
                    } else {
                        byte[] tbbBytes = readResourceBytes(platform.getTbbResourcePath(tbbLib));
                        if (tbbBytes != null && tbbBytes.length > 0) {
                            Files.write(targetTbb, tbbBytes);
                            LOGGER.info("[MklLoader] Extracted TBB binary from /natives/tbb/ into MKL directory: " + targetTbb);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[MklLoader] Could not bridge TBB binary to MKL directory: " + t.getMessage());
        }
    }

    private static void preloadCompanions(Path dir, Platform platform) {
        for (String comp : platform.getCompanions()) {
            Path compPath = dir.resolve(comp);

            // If companion is tbb12.dll and not in mkl dir (e.g. dev mode), check sibling /tbb/ dir
            if (!Files.isRegularFile(compPath) && comp.equalsIgnoreCase(platform.getTbbLib())) {
                Path devTbb = Path.of("src", "main", "resources", "natives", "tbb", platform.getId(), comp);
                if (Files.isRegularFile(devTbb)) {
                    compPath = devTbb;
                }
            }

            if (Files.isRegularFile(compPath) && getRealFileSize(compPath) > 0) {
                try {
                    System.load(compPath.toAbsolutePath().normalize().toString());
                    LOGGER.info("[MklLoader] Preloaded MKL companion binary: " + comp);
                } catch (Throwable t) {
                    // Note: mkl_intel_thread.3.dll is expected to fail if libiomp5md.dll is absent; we use TBB
                    LOGGER.log(Level.FINE, "[MklLoader] Companion binary preload skipped: " + comp + " (" + t.getMessage() + ")");
                }
            }
        }
    }

    private static void tryLoadFromDirectory(Path dir, Path preloadedTbbPath) {
        if (dir == null || !Files.isDirectory(dir)) return;

        Path primary = dir.resolve(currentPlatform.getPrimaryLib());
        if (!Files.isRegularFile(primary) || getRealFileSize(primary) == 0) {
            return;
        }

        bridgeTbbDependency(dir, currentPlatform, preloadedTbbPath);
        preloadCompanions(dir, currentPlatform);

        try {
            loadFromPath(primary);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[MklLoader] Failed loading primary oneMKL binary from " + primary + ": " + t.getMessage(), t);
        }
    }

    private static void extractCompanionBinaries(Path targetDir, Platform platform) {
        for (String comp : platform.getCompanions()) {
            Path targetFile = targetDir.resolve(comp);
            try {
                // 1. Check /natives/mkl/<platform>/<comp>
                byte[] bytes = readResourceBytes(platform.getResourcePath(comp));
                // 2. Check /natives/tbb/<platform>/<comp> (critical for tbb12.dll, tbbmalloc.dll, etc.)
                if (bytes == null || bytes.length == 0) {
                    bytes = readResourceBytes(platform.getTbbResourcePath(comp));
                }
                // 3. Check fallback /natives/<platform>/<comp>
                if (bytes == null || bytes.length == 0) {
                    bytes = readResourceBytes(platform.getFallbackResourcePath(comp));
                }
                if (bytes != null && bytes.length > 0) {
                    String hash = computeSha256(bytes);
                    if (!Files.isRegularFile(targetFile) || !computeSha256(targetFile).equalsIgnoreCase(hash)) {
                        Files.write(targetFile, bytes);
                        LOGGER.info("[MklLoader] Extracted companion binary from JAR: " + comp);
                    }
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[MklLoader] Could not extract companion binary: " + comp, t);
            }
        }
    }

    private static void loadFromPath(Path path) {
        Path abs = path.toAbsolutePath().normalize();
        LOGGER.info("[MklLoader] Loading native library: " + abs + " (" + (abs.toFile().length() / 1024) + " KB)");
        System.load(abs.toString());
        loadedPath = abs;
        loaded = true;
        mklLookup = SymbolLookup.loaderLookup();

        // Immediately bind MKL SDL to oneTBB threading so it never searches for missing libiomp5md.dll
        configureMklThreadingLayer();

        boolean hasVersion = mklLookup.find("MKL_Get_Version").isPresent();
        boolean hasCblas = mklLookup.find("cblas_sgemm").isPresent()
                || mklLookup.find("cblas_gemm_s16s16s32_pack").isPresent();
        LOGGER.info("[MklLoader] Intel oneMKL library loaded and verified. Panama native functions: MKL_Get_Version="
                + hasVersion + ", CBLAS=" + hasCblas);
    }

    /**
     * Explicitly instructs mkl_rt (Single Dynamic Library) to use Intel oneTBB (MKL_THREADING_TBB = 4)
     * instead of defaulting to Intel OpenMP (libiomp5md.dll), preventing runtime crashes on first BLAS call.
     */
    private static void configureMklThreadingLayer() {
        if (mklLookup == null) return;
        try {
            var setThreadingSymbol = mklLookup.find("MKL_Set_Threading_Layer")
                    .or(() -> mklLookup.find("mkl_set_threading_layer"));

            if (setThreadingSymbol.isPresent()) {
                MemorySegment symbol = setThreadingSymbol.get();
                MethodHandle mh = Linker.nativeLinker().downcallHandle(
                        symbol,
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
                );
                int activeLayer = (int) mh.invokeExact(MKL_THREADING_TBB);
                if (activeLayer == MKL_THREADING_TBB) {
                    LOGGER.info("[MklLoader] Successfully locked MKL threading layer to oneTBB (MKL_THREADING_TBB = 4).");
                } else {
                    // Fallback to sequential if TBB threading couldn't initialize
                    int seqLayer = (int) mh.invokeExact(MKL_THREADING_SEQUENTIAL);
                    LOGGER.warning("[MklLoader] MKL TBB threading returned " + activeLayer
                            + "; fell back to MKL_THREADING_SEQUENTIAL (" + seqLayer + ").");
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[MklLoader] Failed to set MKL_THREADING_TBB explicitly: " + t.getMessage());
        }
    }

    private static long getRealFileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return 0L;
        }
    }

    private static byte[] readResourceBytes(String path) throws IOException {
        InputStream in = MklLoader.class.getResourceAsStream(path);
        if (in == null && !path.startsWith("/")) {
            in = MklLoader.class.getResourceAsStream("/" + path);
        }
        if (in == null) {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null) {
                in = cl.getResourceAsStream(path.startsWith("/") ? path.substring(1) : path);
            }
        }
        if (in == null) return null;
        try (InputStream stream = in) {
            return stream.readAllBytes();
        }
    }

    private static Path getOrExtractNativeBinary(byte[] resourceBytes, Platform platform) throws IOException {
        String expectedHash = computeSha256(resourceBytes);
        long expectedSize = resourceBytes.length;

        List<Path> candidateDirs = resolveNativesCandidateDirectories(platform);

        for (Path dir : candidateDirs) {
            try {
                if (!Files.exists(dir)) {
                    Files.createDirectories(dir);
                }

                Path targetFile = dir.resolve(platform.getPrimaryLib());

                if (Files.isRegularFile(targetFile)) {
                    long currentSize = Files.size(targetFile);
                    if (currentSize == expectedSize) {
                        String currentHash = computeSha256(targetFile);
                        if (currentHash.equalsIgnoreCase(expectedHash)) {
                            LOGGER.info("[MklLoader] Verified native library integrity: " + targetFile.toAbsolutePath()
                                    + " [SHA-256: " + expectedHash.substring(0, Math.min(12, expectedHash.length())) + "...]. Extraction skipped.");
                            return targetFile;
                        } else {
                            LOGGER.warning("[MklLoader] Checksum mismatch for existing binary: " + targetFile
                                    + ". Restoring intact binary from JAR...");
                        }
                    } else {
                        LOGGER.warning("[MklLoader] Size mismatch for existing binary: " + targetFile
                                + ". Restoring intact binary from JAR...");
                    }
                } else {
                    LOGGER.info("[MklLoader] Native library not found at: " + targetFile.toAbsolutePath()
                            + ". Extracting from mod JAR...");
                }

                Path tempFile = dir.resolve(platform.getPrimaryLib() + ".tmp." + System.nanoTime());
                try {
                    Files.write(tempFile, resourceBytes);
                    Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException moveEx) {
                    Files.write(targetFile, resourceBytes);
                } finally {
                    Files.deleteIfExists(tempFile);
                }

                String extractedHash = computeSha256(targetFile);
                if (extractedHash.equalsIgnoreCase(expectedHash)) {
                    LOGGER.info("[MklLoader] Native library successfully extracted and verified: "
                            + targetFile.toAbsolutePath());
                    return targetFile;
                } else {
                    LOGGER.severe("[MklLoader] Extraction integrity check failed! Expected " + expectedHash + ", got " + extractedHash);
                }

            } catch (Exception ex) {
                LOGGER.log(Level.WARNING, "[MklLoader] Could not extract to directory: " + dir + " (" + ex.getMessage() + "). Trying next location...", ex);
            }
        }

        return null;
    }

    private static List<Path> resolveNativesCandidateDirectories(Platform platform) {
        List<Path> dirs = new ArrayList<>();

        String lwjgl = System.getProperty("org.lwjgl.librarypath");
        if (lwjgl != null && !lwjgl.isBlank()) {
            Path p = Path.of(lwjgl);
            dirs.add(p);
            dirs.add(p.resolve("jing_zero").resolve("mkl").resolve(platform.getId()));
            dirs.add(p.resolve("jing_zero"));
        }

        Path mcRoot = findMinecraftRoot();
        if (mcRoot != null && Files.isDirectory(mcRoot)) {
            Path versionsDir = mcRoot.resolve("versions");
            if (Files.isDirectory(versionsDir)) {
                try (var stream = Files.list(versionsDir)) {
                    for (Path ver : stream.toList()) {
                        if (Files.isDirectory(ver)) {
                            Path verNatives = ver.resolve("natives");
                            if (Files.isDirectory(verNatives)) {
                                dirs.add(verNatives);
                            }
                        }
                    }
                } catch (Exception ignored) {}
            }

            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve("mkl").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
            dirs.add(mcRoot.resolve("natives"));
        }

        Path gameDir = Path.of(System.getProperty("user.dir"));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve("mkl").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives").resolve("jing_zero").resolve(platform.getId()));
        dirs.add(gameDir.resolve("natives"));

        Path userHome = Path.of(System.getProperty("user.home"));
        dirs.add(userHome.resolve(".minecraft").resolve("natives").resolve("jing_zero").resolve("mkl").resolve(platform.getId()));

        dirs.add(Path.of(System.getProperty("java.io.tmpdir"), "minecraft_natives_jingzero", "mkl", platform.getId()));

        return dirs;
    }

    private static Path findMinecraftRoot() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String appData = System.getenv("APPDATA");
                if (appData != null) {
                    Path p = Path.of(appData, ".minecraft");
                    if (Files.isDirectory(p)) return p;
                }
                Path userMc = Path.of(System.getProperty("user.home"), ".minecraft");
                if (Files.isDirectory(userMc)) return userMc;
            } else if (os.contains("mac")) {
                Path p = Path.of(System.getProperty("user.home"), "Library", "Application Support", "minecraft");
                if (Files.isDirectory(p)) return p;
            } else {
                Path p = Path.of(System.getProperty("user.home"), ".minecraft");
                if (Files.isDirectory(p)) return p;
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static String computeSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 algorithm missing", e);
        }
    }

    public static String computeSha256(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    digest.update(buf, 0, n);
                }
            }
            byte[] hash = digest.digest();
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Strict x64 platform detection. Rejects all ARM64, 32-bit, or non-x64 architectures.
     */
    public static Platform detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        boolean isWin = os.contains("win");
        boolean isMac = os.contains("mac") || os.contains("darwin");
        boolean isLinux = os.contains("linux") || os.contains("nix") || os.contains("nux") || os.contains("aix");

        boolean isX86_64 = arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64");

        if (!isX86_64) {
            boolean isArm = arch.equals("aarch64") || arch.equals("arm64");
            if (isWin && isArm) {
                throw new UnsatisfiedLinkError(
                        "[MklLoader] Intel oneMKL is not supported on Windows on ARM (WOA). Intel oneAPI ecosystem currently lacks native WOA runtime support (MKL is strictly x64)."
                );
            }
            throw new UnsatisfiedLinkError(
                    String.format("[MklLoader] Intel oneMKL is strictly supported on x64 platforms only (windows-x64, linux-x64, macos-x64). Detected unsupported architecture '%s' on os '%s'.", arch, os)
            );
        }

        if (isWin) return Platform.WINDOWS_X64;
        if (isLinux) return Platform.LINUX_X64;
        if (isMac) return Platform.MACOS_X64;

        throw new UnsatisfiedLinkError(
                String.format("[MklLoader] Intel oneMKL is strictly supported on Windows-x64, Linux-x64, and macOS-x64 only. Detected os '%s', arch '%s'.", os, arch)
        );
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static Platform getPlatform() {
        return currentPlatform != null ? currentPlatform : detectPlatform();
    }

    public static Path getLoadedPath() {
        return loadedPath;
    }

    public static SymbolLookup getLookup() {
        return mklLookup != null ? mklLookup : SymbolLookup.loaderLookup();
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }
}