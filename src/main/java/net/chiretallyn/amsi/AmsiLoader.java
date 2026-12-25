package net.chiretallyn.amsi;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Windows Antimalware Scan Interface ({@code amsi.dll}) system loader.
 * <p>
 * Loads {@code amsi.dll} strictly by canonical absolute path from {@code %SystemRoot%\System32\amsi.dll}
 * using {@link System#load(String)} so {@link Amsi#SYMBOL_LOOKUP} ({@code SymbolLookup.loaderLookup()})
 * resolves all jextracted AMSI symbols without DLL search-order hijacking.
 * <p>
 * Not annotated with {@code @NativeCapability} because {@code amsi.dll} is a built-in Windows OS
 * component rather than a bundled library under {@code src/main/resources/natives/}.
 */
public final class AmsiLoader {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-AMSI");

    private static volatile boolean attempted = false;
    private static volatile boolean loaded = false;
    private static volatile Path loadedPath = null;
    private static volatile String failureReason = null;

    private AmsiLoader() {
    }

    public static synchronized void load() {
        if (loaded) {
            return;
        }
        if (attempted) {
            throw new UnsatisfiedLinkError(failureReason != null ? failureReason : "AMSI unavailable");
        }
        attempted = true;

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("win")) {
            failureReason = "AMSI is only supported on Windows (current OS: " + os + ")";
            throw new UnsatisfiedLinkError(failureReason);
        }

        String systemRoot = System.getenv("SystemRoot");
        if (systemRoot == null || systemRoot.isBlank()) {
            systemRoot = System.getenv("WINDIR");
        }
        if (systemRoot == null || systemRoot.isBlank()) {
            systemRoot = "C:\\Windows";
        }

        Path amsiDll = Path.of(systemRoot, "System32", "amsi.dll").toAbsolutePath().normalize();
        if (!Files.isRegularFile(amsiDll)) {
            failureReason = "Windows System32 amsi.dll not found at: " + amsiDll;
            LOGGER.warn("[AmsiLoader] {}", failureReason);
            throw new UnsatisfiedLinkError(failureReason);
        }

        try {
            System.load(amsiDll.toString());
            loadedPath = amsiDll;
            loaded = true;
            LOGGER.info("[AmsiLoader] Loaded Windows AMSI directly from {}", amsiDll);
        } catch (Throwable t) {
            failureReason = "Failed to load " + amsiDll + ": " + t.getMessage();
            LOGGER.warn("[AmsiLoader] {}", failureReason);
            throw new UnsatisfiedLinkError(failureReason);
        }
    }

    public static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    public static void initialize() {
        ensureLoaded();
    }

    public static boolean isLoaded() {
        return loaded;
    }

    public static boolean isAvailable() {
        if (loaded) {
            return true;
        }
        if (attempted) {
            return false;
        }
        try {
            ensureLoaded();
            return loaded;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Path getLoadedPath() {
        return loadedPath;
    }

    public static String getFailureReason() {
        return failureReason;
    }
}
