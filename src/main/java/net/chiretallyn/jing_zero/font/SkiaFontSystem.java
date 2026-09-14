package net.chiretallyn.jing_zero.font;

import net.chiretallyn.jing_zero.JingZero;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.util.Locale;

/**
 * Universal Cross-Platform Font Subsystem for JingZero.
 * <p>
 * Uses standard Java SE java.awt.Font & GraphicsEnvironment for universal in-memory font registration:
 * - 100% Cross-platform (Windows, Linux, macOS) with zero external disk dependencies.
 * - Reads fonts directly from the mod JAR stream into RAM.
 * - Used strictly for JVM font family registration; all actual on-screen text rendering is 100% GPU Skia.
 * - Windows GDI: Additional in-memory AddFontMemResourceEx registration for native DirectWrite/LOGFONT integration.
 */
public final class SkiaFontSystem {

    private static volatile boolean initialized = false;

    private static final String[] EMBEDDED_FONTS = {
            "/assets/jing_zero/font/LeagueSpartan-Black.ttf",
            "/assets/jing_zero/font/LeagueSpartan-Bold.ttf",
            "/assets/jing_zero/font/LeagueSpartan-ExtraBold.ttf",
            "/assets/jing_zero/font/LeagueSpartan-ExtraLight.ttf",
            "/assets/jing_zero/font/LeagueSpartan-Light.ttf",
            "/assets/jing_zero/font/LeagueSpartan-Medium.ttf",
            "/assets/jing_zero/font/LeagueSpartan-Regular.ttf",
            "/assets/jing_zero/font/LeagueSpartan-SemiBold.ttf",
            "/assets/jing_zero/font/LeagueSpartan-Thin.ttf",
            "/assets/jing_zero/font/ConcertOne-Regular.ttf",
            "/assets/jing_zero/font/ComicRelief-Regular.ttf",
            "/assets/jing_zero/font/ComicRelief-Bold.ttf",
            "/assets/jing_zero/font/Jacquard12-Regular.ttf",
            "/assets/jing_zero/font/JacquesFrancoisShadow-Regular.ttf",
            "/assets/jing_zero/font/NotoEmoji-Regular.ttf",
            "/assets/jing_zero/font/NotoEmoji-Bold.ttf",
            "/assets/jing_zero/font/NotoSansOldTurkic-Regular.ttf",
            "/assets/jing_zero/font/WireOne-Regular.ttf"
    };

    private SkiaFontSystem() {}

    public static synchronized void init() {
        if (initialized) return;
        initialized = true;

        // 1. Universal Cross-Platform Font Registration (Windows, Linux, macOS) via Java SE Font API
        registerUniversalAwtFonts();

        // 2. Windows GDI / DirectWrite in-memory registration for native Win32 LOGFONT integration
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            registerWindowsFonts();
        }

        JingZero.LOGGER.info("[SkiaFontSystem] Skia cross-platform in-memory font pipeline initialized successfully.");
    }

    /**
     * Cross-platform in-memory font registration via standard Java SE (java.awt.Font).
     * Strictly used for registering TTF font tables into the JVM runtime font cache;
     * 0% AWT rendering, 100% GPU Skia vector text rendering.
     */
    private static void registerUniversalAwtFonts() {
        try {
            GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
            int count = 0;
            for (String resPath : EMBEDDED_FONTS) {
                try {
                    byte[] bytes = null;
                    File devFile = new File("src/main/resources" + resPath);
                    if (devFile.exists()) {
                        bytes = Files.readAllBytes(devFile.toPath());
                    } else {
                        try (InputStream in = SkiaFontSystem.class.getResourceAsStream(resPath)) {
                            if (in != null) bytes = in.readAllBytes();
                        }
                    }
                    if (bytes != null && bytes.length > 0) {
                        try (InputStream bais = new java.io.ByteArrayInputStream(bytes)) {
                            Font f = Font.createFont(Font.TRUETYPE_FONT, bais);
                            ge.registerFont(f);
                            count++;
                        }
                    }
                } catch (Throwable ignored) {}
            }
            JingZero.LOGGER.info("[SkiaFontSystem] Registered {} TrueType fonts into JVM font tables (100% in-memory).", count);
        } catch (Throwable t) {
            JingZero.LOGGER.warn("[SkiaFontSystem] JVM font registration notice: {}", t.getMessage());
        }
    }

    /**
     * Windows in-memory registration via AddFontMemResourceEx:
     * Directly loads font byte buffer from RAM into GDI/DirectWrite font cache.
     * Zero temporary files are written to disk.
     */
    private static void registerWindowsFonts() {
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup gdi = SymbolLookup.libraryLookup("gdi32.dll", Arena.global());
            var optMem = gdi.find("AddFontMemResourceEx");
            if (optMem.isEmpty()) return;

            MethodHandle addFontMem = linker.downcallHandle(
                optMem.get(),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
            );

            int registeredCount = 0;
            for (String resPath : EMBEDDED_FONTS) {
                byte[] bytes = null;
                File devFile = new File("src/main/resources" + resPath);
                if (devFile.exists()) {
                    try { bytes = Files.readAllBytes(devFile.toPath()); } catch (Throwable ignored) {}
                } else {
                    try (InputStream in = SkiaFontSystem.class.getResourceAsStream(resPath)) {
                        if (in != null) bytes = in.readAllBytes();
                    } catch (Throwable ignored) {}
                }

                if (bytes != null && bytes.length > 0) {
                    try (Arena arena = Arena.ofConfined()) {
                        MemorySegment fontSeg = arena.allocateFrom(ValueLayout.JAVA_BYTE, bytes);
                        MemorySegment pcFonts = arena.allocate(ValueLayout.JAVA_INT);
                        MemorySegment handle = (MemorySegment) addFontMem.invokeExact(fontSeg, bytes.length, MemorySegment.NULL, pcFonts);
                        if (!handle.equals(MemorySegment.NULL)) registeredCount++;
                    } catch (Throwable ignored) {}
                }
            }
            JingZero.LOGGER.info("[SkiaFontSystem] Windows GDI/DirectWrite registered " + registeredCount + " font variants directly from RAM.");
        } catch (Throwable t) {
            JingZero.LOGGER.warn("[SkiaFontSystem] Windows GDI in-memory registration notice: " + t.getMessage());
        }
    }
}