package net.minecraftforge.fml.earlydisplay;

import net.minecraftforge.fml.loading.FMLConfig;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.ImmediateWindowHandler;
import net.minecraftforge.fml.loading.ImmediateWindowProvider;
import net.minecraftforge.fml.loading.progress.ProgressMeter;
import net.minecraftforge.fml.loading.progress.StartupNotificationManager;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * JingZero Cross-Platform Skia Early Display replacement for Forge's {@code DisplayWindow},
 * injected at JVM startup by {@code JZNativeJVMManipulator} (JVMTI {@code ClassFileLoadHook})
 * before Forge, ModLauncher, or Mixin initializes.
 * <p>
 * Cross-platform architecture (Windows / Linux / macOS):
 * <ul>
 *   <li>Zero LWJGL / Zero OpenGL: creates a {@code GLFW_NO_API} Vulkan-ready window via Panama FFM.</li>
 *   <li>Pure Skia raster surface ({@code SkSurfaces_WrapPixels}) with dynamic resize/maximize support and
 *       the {@code dark_oak_copper.gpl} 12-color palette.</li>
 *   <li>Real OS + JVM hardware telemetry sampled every 10 ms, aggregated into smooth 250 ms macro graph buckets
 *       with Task-Manager-style Euclidean arc-length dashed Kernel Times overlay.</li>
 * </ul>
 */
public class DisplayWindow implements ImmediateWindowProvider {

    // === dark_oak_copper.gpl High-Contrast Palette ===
    private static final int OAK_OBSIDIAN = 0xFF19130A; // Deep shadow base to cut muddy brownness
    private static final int OAK_DEEP     = 0xFF241B0E;
    private static final int OAK_BASE     = 0xFF292011;
    private static final int OAK_TRACK    = 0xFF2D2212;
    private static final int OAK_PANEL    = 0xFF332715;
    private static final int OAK_GRID     = 0xFF3A2D18;
    private static final int OAK_BORDER   = 0xFF584428;

    private static final int COPPER_DARK  = 0xFF9A5038;
    private static final int COPPER_MID   = 0xFFA75A40;
    private static final int COPPER_WARM  = 0xFFB26247;
    private static final int COPPER_MAIN  = 0xFFC87456;
    private static final int COPPER_TEXT  = 0xFFD67B5B;
    private static final int COPPER_PEAK  = 0xFFE3826C;
    private static final int COPPER_SHINE = 0xFFF4B69C;
    private static final int TEXT_CREAM   = 0xFFFFF3EA;

    private static final int OS_WINDOWS = 0;
    private static final int OS_LINUX   = 1;
    private static final int OS_MACOS   = 2;

    private static final int GLFW_CLIENT_API = 0x00022001;
    private static final int GLFW_NO_API     = 0;
    private static final int GLFW_VISIBLE    = 0x00020004;
    private static final int GLFW_RESIZABLE  = 0x00020003;
    private static final int GLFW_TRUE       = 1;
    private static final int GLFW_FALSE      = 0;

    // 60 buckets pushed every 250 ms (each bucket aggregates 25 x 10 ms real OS samples = 15s smooth history)
    private static final int HISTORY_CAP = 60;
    private static final long SAMPLE_INTERVAL_NS = TimeUnit.MILLISECONDS.toNanos(10L);
    private static final long GRAPH_BUCKET_NS = TimeUnit.MILLISECONDS.toNanos(250L);

    private static final int OS_KIND = detectOs();
    private static final String ARCH_TAG = detectArch();

    // Window & geometry state
    private volatile long windowHandle = 0L;
    private volatile long nativeWindowPtr = 0L;
    private volatile long x11DisplayPtr = 0L;
    private volatile long x11GcPtr = 0L;
    private volatile int winWidth = 854;
    private volatile int winHeight = 480;
    private volatile int winX = 0;
    private volatile int winY = 0;
    private volatile int fbWidth = 854;
    private volatile int fbHeight = 480;
    private volatile boolean maximized = false;
    private volatile String mcVersion = "1.20.1";
    private volatile String forgeVersion = "47.4.10";

    // Lifecycle flags
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean handedOff = new AtomicBoolean(false);
    private final AtomicBoolean renderErrorLogged = new AtomicBoolean(false);
    private volatile Thread telemetryThread;
    private volatile Thread renderThread;

    // Decoupled 10 ms telemetry + 250 ms macro history ring buffer
    private final float[] cpuTotalHist = new float[HISTORY_CAP];
    private final float[] cpuKernelHist = new float[HISTORY_CAP];
    private volatile int histCursor = 0;
    private volatile int histCount = 0;
    private volatile float cpuTotalPct = 0f;
    private volatile float cpuKernelPct = 0f;
    private volatile float ramUsedGb = 0f;
    private volatile float ramTotalGb = 0f;
    private volatile float ramPct = 0f;
    private volatile long heapUsedMb = 0L;
    private volatile long heapCommittedMb = 0L;
    private volatile long heapMaxMb = 1L;
    private volatile float heapPct = 0f;

    private long prevIdleTicks = 0L;
    private long prevKernelTicks = 0L;
    private long prevTotalTicks = 0L;
    private boolean hasPrevCpuTicks = false;
    private float latestInstantTotal = 0f;
    private float latestInstantKernel = 0f;

    // Panama FFM native handles (GLFW)
    private Arena nativeArena;
    private Arena surfaceArena;
    private MethodHandle glfwInit;
    private MethodHandle glfwDefaultWindowHints;
    private MethodHandle glfwWindowHint;
    private MethodHandle glfwCreateWindow;
    private MethodHandle glfwGetPrimaryMonitor;
    private MethodHandle glfwGetVideoMode;
    private MethodHandle glfwGetMonitorPos;
    private MethodHandle glfwSetWindowPos;
    private MethodHandle glfwMaximizeWindow;
    private MethodHandle glfwShowWindow;
    private MethodHandle glfwFocusWindow;
    private MethodHandle glfwGetWindowSize;
    private MethodHandle glfwGetFramebufferSize;
    private MethodHandle glfwGetWindowPos;
    private MethodHandle glfwSetWindowTitle;
    private MethodHandle glfwPollEvents;
    private MethodHandle glfwDestroyWindow;

    // Windows presentation & telemetry
    private MethodHandle glfwGetWin32Window;
    private MethodHandle getDC;
    private MethodHandle releaseDC;
    private MethodHandle setDIBitsToDevice;
    private MethodHandle getSystemTimes;
    private MethodHandle globalMemoryStatusEx;

    // Linux X11 presentation
    private MethodHandle glfwGetX11Display;
    private MethodHandle glfwGetX11Window;
    private MethodHandle xDefaultScreen;
    private MethodHandle xDefaultVisual;
    private MethodHandle xDefaultDepth;
    private MethodHandle xCreateGC;
    private MethodHandle xFreeGC;
    private MethodHandle xCreateImage;
    private MethodHandle xPutImage;
    private MethodHandle xFlush;

    // macOS Mach telemetry
    private MethodHandle machHostSelf;
    private MethodHandle hostStatistics64;
    private MethodHandle sysctlByName;

    // Skia native handles
    private MethodHandle skImageInfoMakeN32Premul;
    private MethodHandle skSurfacesWrapPixels;
    private MethodHandle skSurfaceGetCanvas;
    private MethodHandle skRefCntBaseUnref;
    private MethodHandle skCanvasClear;
    private MethodHandle skCanvasSave;
    private MethodHandle skCanvasRestore;
    private MethodHandle skCanvasClipRect;
    private MethodHandle skCanvasDrawRect;
    private MethodHandle skCanvasDrawRoundRect;
    private MethodHandle skCanvasDrawLine;
    private MethodHandle skCanvasDrawCircle;
    private MethodHandle skCanvasDrawTextBlob;
    private MethodHandle skPaintReset;
    private MethodHandle skPaintSetAntiAlias;
    private MethodHandle skPaintSetARGB;
    private MethodHandle skPaintSetStroke;
    private MethodHandle skPaintSetStrokeWidth;
    private MethodHandle skPaintSetStrokeCap;
    private MethodHandle skPaintSetMaskFilter;
    private MethodHandle skMaskFilterMakeBlur;
    private MethodHandle skFontSetTypeface;
    private MethodHandle skFontSetSize;
    private MethodHandle skFontSetScaleX;
    private MethodHandle skFontSetSubpixel;
    private MethodHandle skFontSetBaselineSnap;
    private MethodHandle skFontSetEdging;
    private MethodHandle skFontMeasureText;
    private MethodHandle skTextBlobMakeFromString;
    private MethodHandle skTextBlobUnref;
    private MethodHandle skFontMgrNewDirectWrite;
    private MethodHandle skFontMgrMatchFamily;
    private MethodHandle skFontStyleSetCreateTypeface;

    // Reusable Skia off-heap objects
    private MemorySegment pixelBuf = MemorySegment.NULL;
    private MemorySegment skSurface = MemorySegment.NULL;
    private MemorySegment skCanvas = MemorySegment.NULL;
    private MemorySegment bitmapInfo;
    private MemorySegment scratchRect;
    private MemorySegment scratchPaint;
    private MemorySegment scratchStrokePaint;
    private MemorySegment scratchTextPaint;
    private MemorySegment blurLayerPaint;
    private MemorySegment cachedBlurFilter = MemorySegment.NULL;
    private float cachedBlurSigma = -1f;
    private MemorySegment fontTitle;
    private MemorySegment fontBody;
    private MemorySegment fontSmall;
    private MemorySegment fontMicro;
    private MemorySegment typeface = MemorySegment.NULL;
    private float appliedFontScale = -1f;

    // Live Forge log tailing & smooth auto-scroll state
    private static final int MAX_LOG_ENTRIES = 240;
    private final String[] logTags = new String[MAX_LOG_ENTRIES];
    private final String[] logMsgs = new String[MAX_LOG_ENTRIES];
    private int logHead = 0;
    private int logCount = 0;
    private long lastLogByteOffset = 0L;
    private String partialLogLine = "";
    private String lastStartupMsgSeen = "";
    private long lastLogPollNs = 0L;
    private float smoothLogScrollPx = 0f;

    public DisplayWindow() {
    }

    private static int detectOs() {
        String os = System.getProperty("os.name", "Windows").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return OS_WINDOWS;
        if (os.contains("mac") || os.contains("darwin")) return OS_MACOS;
        return OS_LINUX;
    }

    private static String detectArch() {
        String arch = System.getProperty("os.arch", "amd64").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) return "arm64";
        return "x64";
    }

    @Override
    public String name() {
        return "fmlearlywindow";
    }

    @Override
    public Runnable initialize(final String[] arguments) {
        parseArgs(arguments);
        this.winWidth = FMLConfig.getIntConfigValue(FMLConfig.ConfigValue.EARLY_WINDOW_WIDTH);
        this.winHeight = FMLConfig.getIntConfigValue(FMLConfig.ConfigValue.EARLY_WINDOW_HEIGHT);
        if (this.winWidth < 640) this.winWidth = 854;
        if (this.winHeight < 360) this.winHeight = 480;
        this.maximized = FMLConfig.getBoolConfigValue(FMLConfig.ConfigValue.EARLY_WINDOW_MAXIMIZED);

        StartupNotificationManager.modLoaderConsumer().ifPresent(c -> c.accept("Forge loading " + forgeVersion + " (JingZero Skia)"));

        try {
            initNativeBindings();
            if ((int) glfwInit.invokeExact() == 0) {
                throw new IllegalStateException("glfwInit failed");
            }
            if (OS_KIND != OS_WINDOWS) {
                initWindow();
                initSkiaObjects();
                allocateOrResizeSurface(fbWidth, fbHeight);
            }
            running.set(true);

            Thread tTel = new Thread(this::telemetryLoop10ms, "JZ-EarlyDisplay-Telemetry-10ms");
            tTel.setDaemon(true);
            tTel.start();
            this.telemetryThread = tTel;

            Thread tRen = new Thread(this::renderLoop, "JZ-EarlyDisplay-Skia");
            tRen.setDaemon(true);
            tRen.start();
            this.renderThread = tRen;
            System.out.println("[JingZero-EarlyDisplay] Skia EarlyDisplay started (OS=" + OS_KIND + ", 10ms telemetry / 250ms graph scroll)");
        } catch (Throwable t) {
            System.err.println("[JingZero-EarlyDisplay] Initialization failed, falling back gracefully: " + t);
            t.printStackTrace(System.err);
        }

        return this::periodicTick;
    }

    private void parseArgs(String[] args) {
        if (args == null) return;
        for (int i = 0; i < args.length - 1; i++) {
            if ("--fml.mcVersion".equals(args[i])) {
                mcVersion = args[i + 1];
            } else if ("--fml.forgeVersion".equals(args[i])) {
                forgeVersion = args[i + 1];
            }
        }
    }

    private static Path resolveNativeLib(String libSubdir, String fileName) {
        String osDir = OS_KIND == OS_WINDOWS ? "windows" : (OS_KIND == OS_MACOS ? "macos" : "linux");
        Path p1 = Path.of("natives", fileName);
        if (Files.isRegularFile(p1)) return p1.toAbsolutePath();
        Path p2 = Path.of("run", "natives", fileName);
        if (Files.isRegularFile(p2)) return p2.toAbsolutePath();
        Path p3 = Path.of("src", "main", "resources", "natives", libSubdir, osDir + "-" + ARCH_TAG, fileName);
        if (Files.isRegularFile(p3)) return p3.toAbsolutePath();
        return Path.of(fileName);
    }

    private static MemorySegment sym(SymbolLookup lookup, String name) {
        return lookup.find(name).orElseThrow(() -> new UnsatisfiedLinkError("Missing symbol: " + name));
    }

    private void initNativeBindings() {
        this.nativeArena = Arena.ofShared();
        Linker linker = Linker.nativeLinker();

        String glfwName = OS_KIND == OS_WINDOWS ? "glfw3.dll" : (OS_KIND == OS_MACOS ? "libglfw.dylib" : "libglfw.so");
        String skiaName = OS_KIND == OS_WINDOWS ? "skia_java_bridge.dll" : (OS_KIND == OS_MACOS ? "libskia_java_bridge.dylib" : "libskia_java_bridge.so");

        SymbolLookup glfw = SymbolLookup.libraryLookup(resolveNativeLib("glfw", glfwName), nativeArena);
        SymbolLookup skia = SymbolLookup.libraryLookup(resolveNativeLib("skia", skiaName), nativeArena);

        glfwInit = linker.downcallHandle(sym(glfw, "glfwInit"), FunctionDescriptor.of(ValueLayout.JAVA_INT));
        glfwDefaultWindowHints = linker.downcallHandle(sym(glfw, "glfwDefaultWindowHints"), FunctionDescriptor.ofVoid());
        glfwWindowHint = linker.downcallHandle(sym(glfw, "glfwWindowHint"), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        glfwCreateWindow = linker.downcallHandle(sym(glfw, "glfwCreateWindow"),
                FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
        glfwGetPrimaryMonitor = linker.downcallHandle(sym(glfw, "glfwGetPrimaryMonitor"), FunctionDescriptor.of(ValueLayout.JAVA_LONG));
        glfwGetVideoMode = linker.downcallHandle(sym(glfw, "glfwGetVideoMode"), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
        glfwGetMonitorPos = linker.downcallHandle(sym(glfw, "glfwGetMonitorPos"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        glfwSetWindowPos = linker.downcallHandle(sym(glfw, "glfwSetWindowPos"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        glfwMaximizeWindow = linker.downcallHandle(sym(glfw, "glfwMaximizeWindow"), FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));
        glfwShowWindow = linker.downcallHandle(sym(glfw, "glfwShowWindow"), FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));
        glfw.find("glfwFocusWindow").ifPresent(s -> glfwFocusWindow = linker.downcallHandle(s, FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG)));
        glfwGetWindowSize = linker.downcallHandle(sym(glfw, "glfwGetWindowSize"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        glfwGetFramebufferSize = linker.downcallHandle(sym(glfw, "glfwGetFramebufferSize"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        glfwGetWindowPos = linker.downcallHandle(sym(glfw, "glfwGetWindowPos"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        glfwSetWindowTitle = linker.downcallHandle(sym(glfw, "glfwSetWindowTitle"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
        glfwPollEvents = linker.downcallHandle(sym(glfw, "glfwPollEvents"), FunctionDescriptor.ofVoid());
        glfwDestroyWindow = linker.downcallHandle(sym(glfw, "glfwDestroyWindow"),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

        if (OS_KIND == OS_WINDOWS) {
            SymbolLookup user32 = SymbolLookup.libraryLookup("user32", nativeArena);
            SymbolLookup gdi32 = SymbolLookup.libraryLookup("gdi32", nativeArena);
            SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", nativeArena);

            glfwGetWin32Window = linker.downcallHandle(sym(glfw, "glfwGetWin32Window"),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            getDC = linker.downcallHandle(sym(user32, "GetDC"), FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            releaseDC = linker.downcallHandle(sym(user32, "ReleaseDC"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
            setDIBitsToDevice = linker.downcallHandle(sym(gdi32, "SetDIBitsToDevice"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            getSystemTimes = linker.downcallHandle(sym(kernel32, "GetSystemTimes"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            globalMemoryStatusEx = linker.downcallHandle(sym(kernel32, "GlobalMemoryStatusEx"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        } else if (OS_KIND == OS_LINUX) {
            glfw.find("glfwGetX11Display").ifPresent(s -> glfwGetX11Display = linker.downcallHandle(s, FunctionDescriptor.of(ValueLayout.JAVA_LONG)));
            glfw.find("glfwGetX11Window").ifPresent(s -> glfwGetX11Window = linker.downcallHandle(s, FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG)));
            try {
                SymbolLookup x11 = SymbolLookup.libraryLookup("libX11.so.6", nativeArena);
                xDefaultScreen = linker.downcallHandle(sym(x11, "XDefaultScreen"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));
                xDefaultVisual = linker.downcallHandle(sym(x11, "XDefaultVisual"), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));
                xDefaultDepth = linker.downcallHandle(sym(x11, "XDefaultDepth"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));
                xCreateGC = linker.downcallHandle(sym(x11, "XCreateGC"),
                        FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
                xFreeGC = linker.downcallHandle(sym(x11, "XFreeGC"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
                xCreateImage = linker.downcallHandle(sym(x11, "XCreateImage"),
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                xPutImage = linker.downcallHandle(sym(x11, "XPutImage"),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                xFlush = linker.downcallHandle(sym(x11, "XFlush"), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));
            } catch (Throwable ignored) {
            }
        } else if (OS_KIND == OS_MACOS) {
            SymbolLookup libSys = SymbolLookup.libraryLookup("libSystem.B.dylib", nativeArena);
            machHostSelf = linker.downcallHandle(sym(libSys, "mach_host_self"), FunctionDescriptor.of(ValueLayout.JAVA_INT));
            hostStatistics64 = linker.downcallHandle(sym(libSys, "host_statistics64"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            sysctlByName = linker.downcallHandle(sym(libSys, "sysctlbyname"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
        }

        // Cross-platform Skia bindings
        skImageInfoMakeN32Premul = linker.downcallHandle(sym(skia, "SkImageInfo_MakeN32Premul"),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        skSurfacesWrapPixels = linker.downcallHandle(sym(skia, "SkSurfaces_WrapPixels"),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
        skSurfaceGetCanvas = linker.downcallHandle(sym(skia, "SkSurface_getCanvas"),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        skRefCntBaseUnref = linker.downcallHandle(sym(skia, "SkRefCntBase_unref"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

        skCanvasClear = linker.downcallHandle(sym(skia, "SkCanvas_clear"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        skCanvasSave = linker.downcallHandle(sym(skia, "SkCanvas_save"),
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        skCanvasRestore = linker.downcallHandle(sym(skia, "SkCanvas_restore"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        skCanvasClipRect = linker.downcallHandle(sym(skia, "SkCanvas_clipRect_3"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_BOOLEAN));
        skCanvasDrawRect = linker.downcallHandle(sym(skia, "SkCanvas_drawRect"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        skCanvasDrawRoundRect = linker.downcallHandle(sym(skia, "SkCanvas_drawRoundRect"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS));
        skCanvasDrawLine = linker.downcallHandle(sym(skia, "SkCanvas_drawLine"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS));
        skCanvasDrawCircle = linker.downcallHandle(sym(skia, "SkCanvas_drawCircle"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS));
        skCanvasDrawTextBlob = linker.downcallHandle(sym(skia, "SkCanvas_drawTextBlob"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS));

        skPaintReset = linker.downcallHandle(sym(skia, "SkPaint_reset"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        skPaintSetAntiAlias = linker.downcallHandle(sym(skia, "SkPaint_setAntiAlias"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_BOOLEAN));
        skPaintSetARGB = linker.downcallHandle(sym(skia, "SkPaint_setARGB"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        skPaintSetStroke = linker.downcallHandle(sym(skia, "SkPaint_setStroke"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_BOOLEAN));
        skPaintSetStrokeWidth = linker.downcallHandle(sym(skia, "SkPaint_setStrokeWidth"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT));
        skPaintSetStrokeCap = linker.downcallHandle(sym(skia, "SkPaint_setStrokeCap"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        skPaintSetMaskFilter = linker.downcallHandle(sym(skia, "SkPaint_setMaskFilter"),
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        skMaskFilterMakeBlur = linker.downcallHandle(sym(skia, "SkMaskFilter_MakeBlur"),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_BOOLEAN));

        skFontSetTypeface = linker.downcallHandle(sym(skia, "SkFont_setTypeface"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        skFontSetSize = linker.downcallHandle(sym(skia, "SkFont_setSize"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT));
        skFontSetScaleX = linker.downcallHandle(sym(skia, "SkFont_setScaleX"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT));
        skFontSetSubpixel = linker.downcallHandle(sym(skia, "SkFont_setSubpixel"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_BOOLEAN));
        skFontSetBaselineSnap = linker.downcallHandle(sym(skia, "SkFont_setBaselineSnap"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_BOOLEAN));
        skFontSetEdging = linker.downcallHandle(sym(skia, "SkFont_setEdging"), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        skFontMeasureText = linker.downcallHandle(sym(skia, "SkFont_measureText"),
                FunctionDescriptor.of(ValueLayout.JAVA_FLOAT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        skTextBlobMakeFromString = linker.downcallHandle(sym(skia, "SkTextBlob_MakeFromString"),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        skia.find("SkTextBlob_unref").ifPresent(s -> skTextBlobUnref =
                linker.downcallHandle(s, FunctionDescriptor.ofVoid(ValueLayout.ADDRESS)));

        skia.find("sk_SkFontMgr_New_DirectWrite").ifPresent(s -> skFontMgrNewDirectWrite =
                linker.downcallHandle(s, FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS)));
        skia.find("SkFontMgr_matchFamily").ifPresent(s -> skFontMgrMatchFamily =
                linker.downcallHandle(s, FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS)));
        skia.find("SkFontStyleSet_createTypeface").ifPresent(s -> skFontStyleSetCreateTypeface =
                linker.downcallHandle(s, FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)));
    }

    private void initWindow() throws Throwable {
        glfwDefaultWindowHints.invokeExact();
        glfwWindowHint.invokeExact(GLFW_CLIENT_API, GLFW_NO_API);
        glfwWindowHint.invokeExact(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint.invokeExact(GLFW_RESIZABLE, GLFW_TRUE);

        String title = "Minecraft* " + mcVersion + " · JingZero";
        MemorySegment titleSeg = nativeArena.allocateFrom(title, StandardCharsets.UTF_8);
        long win = (long) glfwCreateWindow.invokeExact(winWidth, winHeight, titleSeg, 0L, 0L);
        if (win == 0L) {
            throw new IllegalStateException("glfwCreateWindow failed");
        }
        this.windowHandle = win;

        if (OS_KIND == OS_WINDOWS && glfwGetWin32Window != null) {
            this.nativeWindowPtr = (long) glfwGetWin32Window.invokeExact(win);
        } else if (OS_KIND == OS_LINUX && glfwGetX11Display != null && glfwGetX11Window != null) {
            this.x11DisplayPtr = (long) glfwGetX11Display.invokeExact();
            this.nativeWindowPtr = (long) glfwGetX11Window.invokeExact(win);
            if (x11DisplayPtr != 0L && nativeWindowPtr != 0L && xCreateGC != null) {
                this.x11GcPtr = (long) xCreateGC.invokeExact(x11DisplayPtr, nativeWindowPtr, 0L, MemorySegment.NULL);
            }
        }

        long monitor = (long) glfwGetPrimaryMonitor.invokeExact();
        if (monitor != 0L) {
            MemorySegment modeAddr = (MemorySegment) glfwGetVideoMode.invokeExact(monitor);
            if (!modeAddr.equals(MemorySegment.NULL)) {
                MemorySegment mode = modeAddr.reinterpret(24L);
                int monW = mode.get(ValueLayout.JAVA_INT, 0L);
                int monH = mode.get(ValueLayout.JAVA_INT, 4L);
                MemorySegment mx = nativeArena.allocate(ValueLayout.JAVA_INT);
                MemorySegment my = nativeArena.allocate(ValueLayout.JAVA_INT);
                glfwGetMonitorPos.invokeExact(monitor, mx, my);
                glfwSetWindowPos.invokeExact(win, (monW - winWidth) / 2 + mx.get(ValueLayout.JAVA_INT, 0L),
                        (monH - winHeight) / 2 + my.get(ValueLayout.JAVA_INT, 0L));
            }
        }

        if (maximized) {
            glfwMaximizeWindow.invokeExact(win);
        }
        glfwShowWindow.invokeExact(win);
        if (glfwFocusWindow != null) {
            glfwFocusWindow.invokeExact(win);
        }

        MemorySegment px = nativeArena.allocate(ValueLayout.JAVA_INT);
        MemorySegment py = nativeArena.allocate(ValueLayout.JAVA_INT);
        glfwGetWindowSize.invokeExact(win, px, py);
        this.winWidth = Math.max(1, px.get(ValueLayout.JAVA_INT, 0L));
        this.winHeight = Math.max(1, py.get(ValueLayout.JAVA_INT, 0L));
        glfwGetWindowPos.invokeExact(win, px, py);
        this.winX = px.get(ValueLayout.JAVA_INT, 0L);
        this.winY = py.get(ValueLayout.JAVA_INT, 0L);
        glfwGetFramebufferSize.invokeExact(win, px, py);
        this.fbWidth = Math.max(64, px.get(ValueLayout.JAVA_INT, 0L));
        this.fbHeight = Math.max(64, py.get(ValueLayout.JAVA_INT, 0L));
        glfwPollEvents.invokeExact();
    }

    private void initSkiaObjects() throws Throwable {
        this.bitmapInfo = nativeArena.allocate(40L, 4L);
        bitmapInfo.set(ValueLayout.JAVA_INT, 0L, 40);
        bitmapInfo.set(ValueLayout.JAVA_SHORT, 12L, (short) 1);
        bitmapInfo.set(ValueLayout.JAVA_SHORT, 14L, (short) 32);
        bitmapInfo.set(ValueLayout.JAVA_INT, 16L, 0); // BI_RGB

        this.scratchRect = nativeArena.allocate(16L, 4L);
        this.scratchPaint = nativeArena.allocate(128L, 8L);
        this.scratchStrokePaint = nativeArena.allocate(128L, 8L);
        this.scratchTextPaint = nativeArena.allocate(128L, 8L);
        this.blurLayerPaint = nativeArena.allocate(128L, 8L);
        skPaintReset.invokeExact(scratchPaint);
        skPaintSetAntiAlias.invokeExact(scratchPaint, true);
        skPaintReset.invokeExact(scratchStrokePaint);
        skPaintSetAntiAlias.invokeExact(scratchStrokePaint, true);
        skPaintSetStroke.invokeExact(scratchStrokePaint, true);
        skPaintSetStrokeCap.invokeExact(scratchStrokePaint, 1); // Round cap
        skPaintReset.invokeExact(scratchTextPaint);
        skPaintSetAntiAlias.invokeExact(scratchTextPaint, true);
        skPaintReset.invokeExact(blurLayerPaint);
        skPaintSetARGB.invokeExact(blurLayerPaint, 255, 255, 255, 255);

        if (OS_KIND == OS_WINDOWS && skFontMgrNewDirectWrite != null && skFontMgrMatchFamily != null && skFontStyleSetCreateTypeface != null) {
            try {
                MemorySegment mgr = (MemorySegment) skFontMgrNewDirectWrite.invokeExact(MemorySegment.NULL, MemorySegment.NULL);
                if (mgr != null && !mgr.equals(MemorySegment.NULL)) {
                    MemorySegment fam = nativeArena.allocateFrom("Segoe UI", StandardCharsets.UTF_8);
                    MemorySegment set = (MemorySegment) skFontMgrMatchFamily.invokeExact(mgr, fam);
                    if (set != null && !set.equals(MemorySegment.NULL)) {
                        this.typeface = (MemorySegment) skFontStyleSetCreateTypeface.invokeExact(set, 0);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        this.fontTitle = nativeArena.allocate(64L, 8L);
        this.fontBody = nativeArena.allocate(64L, 8L);
        this.fontSmall = nativeArena.allocate(64L, 8L);
        this.fontMicro = nativeArena.allocate(64L, 8L);
        updateFontScale(1.0f);
    }

    private void updateFontScale(float scale) throws Throwable {
        if (Math.abs(scale - appliedFontScale) < 0.02f) return;
        this.appliedFontScale = scale;
        initFont(fontTitle, 17.0f * scale);
        initFont(fontBody, 12.5f * scale);
        initFont(fontSmall, 10.5f * scale);
        initFont(fontMicro, 8.6f * scale);
        updateEdgeBlurFilter(2.4f * scale);
    }

    private void updateEdgeBlurFilter(float sigma) throws Throwable {
        if (Math.abs(sigma - cachedBlurSigma) < 0.05f || blurLayerPaint == null) return;
        if (cachedBlurFilter != null && !cachedBlurFilter.equals(MemorySegment.NULL)) {
            skPaintSetMaskFilter.invokeExact(blurLayerPaint, MemorySegment.NULL);
            skRefCntBaseUnref.invokeExact(cachedBlurFilter);
            cachedBlurFilter = MemorySegment.NULL;
        }
        // style 0 = kNormal_SkBlurStyle
        MemorySegment filter = (MemorySegment) skMaskFilterMakeBlur.invokeExact(0, sigma, true);
        if (filter != null && !filter.equals(MemorySegment.NULL)) {
            skPaintSetMaskFilter.invokeExact(blurLayerPaint, filter);
            cachedBlurFilter = filter;
            cachedBlurSigma = sigma;
        }
    }

    private void initFont(MemorySegment font, float size) throws Throwable {
        if (typeface != null && !typeface.equals(MemorySegment.NULL)) {
            skFontSetTypeface.invokeExact(font, typeface);
        }
        skFontSetSize.invokeExact(font, size);
        skFontSetScaleX.invokeExact(font, 1.0f);
        skFontSetSubpixel.invokeExact(font, true);
        skFontSetBaselineSnap.invokeExact(font, true);
        skFontSetEdging.invokeExact(font, 2); // kSubpixelAntiAlias
    }

    private void allocateOrResizeSurface(int w, int h) throws Throwable {
        if (w < 64 || h < 64) return;
        if (skSurface != null && !skSurface.equals(MemorySegment.NULL)) {
            skRefCntBaseUnref.invokeExact(skSurface);
            skSurface = MemorySegment.NULL;
            skCanvas = MemorySegment.NULL;
        }
        if (surfaceArena != null) {
            surfaceArena.close();
            surfaceArena = null;
        }
        this.surfaceArena = Arena.ofShared();
        long rowBytes = (long) w * 4L;
        this.pixelBuf = surfaceArena.allocate(rowBytes * (long) h, 64L);
        MemorySegment imgInfo = (MemorySegment) skImageInfoMakeN32Premul.invokeExact(w, h);
        this.skSurface = (MemorySegment) skSurfacesWrapPixels.invokeExact(imgInfo, pixelBuf, rowBytes, MemorySegment.NULL);
        this.skCanvas = (MemorySegment) skSurfaceGetCanvas.invokeExact(skSurface);

        bitmapInfo.set(ValueLayout.JAVA_INT, 4L, w);
        bitmapInfo.set(ValueLayout.JAVA_INT, 8L, -h); // top-down DIB
        this.fbWidth = w;
        this.fbHeight = h;
    }

    private void syncFramebufferSize(MemorySegment px, MemorySegment py) throws Throwable {
        if (windowHandle == 0L) return;
        glfwGetFramebufferSize.invokeExact(windowHandle, px, py);
        int curFbW = px.get(ValueLayout.JAVA_INT, 0L);
        int curFbH = py.get(ValueLayout.JAVA_INT, 0L);
        if (curFbW >= 64 && curFbH >= 64 && (curFbW != fbWidth || curFbH != fbHeight)) {
            glfwGetWindowSize.invokeExact(windowHandle, px, py);
            int curWinW = px.get(ValueLayout.JAVA_INT, 0L);
            int curWinH = py.get(ValueLayout.JAVA_INT, 0L);
            if (curWinW >= 64 && curWinH >= 64) {
                this.winWidth = curWinW;
                this.winHeight = curWinH;
            }
            allocateOrResizeSurface(curFbW, curFbH);
        }
    }

    private void telemetryLoop10ms() {
        MemoryMXBean memBean = ManagementFactory.getMemoryMXBean();
        try (Arena local = Arena.ofConfined()) {
            MemorySegment pIdle = local.allocate(ValueLayout.JAVA_LONG);
            MemorySegment pKernel = local.allocate(ValueLayout.JAVA_LONG);
            MemorySegment pUser = local.allocate(ValueLayout.JAVA_LONG);
            MemorySegment memStatus = local.allocate(64L, 8L);
            memStatus.set(ValueLayout.JAVA_INT, 0L, 64);
            MemorySegment machInfoBuf = local.allocate(128L, 8L);
            MemorySegment machCountPtr = local.allocate(ValueLayout.JAVA_INT);
            MemorySegment sysctlSizePtr = local.allocate(ValueLayout.JAVA_LONG);
            MemorySegment sysctlVal = local.allocate(ValueLayout.JAVA_LONG);
            MemorySegment keyMemsize = OS_KIND == OS_MACOS ? local.allocateFrom("hw.memsize", StandardCharsets.UTF_8) : MemorySegment.NULL;
            MemorySegment keyPagesize = OS_KIND == OS_MACOS ? local.allocateFrom("hw.pagesize", StandardCharsets.UTF_8) : MemorySegment.NULL;

            float bucketSumTotal = 0f;
            float bucketSumKernel = 0f;
            int bucketSamples = 0;
            long lastBucketNs = System.nanoTime();

            while (running.get()) {
                try {
                    if (OS_KIND == OS_WINDOWS) {
                        sampleWindowsTelemetry(pIdle, pKernel, pUser, memStatus);
                    } else if (OS_KIND == OS_LINUX) {
                        sampleLinuxTelemetry();
                    } else {
                        sampleMacOsTelemetry(machInfoBuf, machCountPtr, sysctlSizePtr, sysctlVal, keyMemsize, keyPagesize);
                    }

                    // Decoupled fast-smooth numeric readout from 10 ms OS ticks (absorbs Windows 15.6 ms timer quantum)
                    cpuTotalPct = cpuTotalPct == 0f ? latestInstantTotal : (cpuTotalPct * 0.80f + latestInstantTotal * 0.20f);
                    cpuKernelPct = Math.min(cpuTotalPct, cpuKernelPct == 0f ? latestInstantKernel : (cpuKernelPct * 0.80f + latestInstantKernel * 0.20f));

                    bucketSumTotal += latestInstantTotal;
                    bucketSumKernel += latestInstantKernel;
                    bucketSamples++;

                    long nowNs = System.nanoTime();
                    if (nowNs - lastBucketNs >= GRAPH_BUCKET_NS && bucketSamples > 0) {
                        float avgTot = Math.max(0f, Math.min(100f, bucketSumTotal / bucketSamples));
                        float avgKern = Math.max(0f, Math.min(avgTot, bucketSumKernel / bucketSamples));
                        synchronized (cpuTotalHist) {
                            cpuTotalHist[histCursor] = avgTot;
                            cpuKernelHist[histCursor] = avgKern;
                            histCursor = (histCursor + 1) % HISTORY_CAP;
                            if (histCount < HISTORY_CAP) histCount++;
                        }
                        bucketSumTotal = 0f;
                        bucketSumKernel = 0f;
                        bucketSamples = 0;
                        lastBucketNs = nowNs;
                    }

                    MemoryUsage heap = memBean.getHeapMemoryUsage();
                    heapUsedMb = heap.getUsed() >>> 20;
                    heapCommittedMb = Math.max(heapUsedMb, heap.getCommitted() >>> 20);
                    heapMaxMb = Math.max(1L, heap.getMax() >>> 20);
                    heapPct = (float) heap.getUsed() * 100f / (float) Math.max(1L, heap.getMax());

                    if (nowNs - lastLogPollNs >= 50_000_000L) {
                        lastLogPollNs = nowNs;
                        pollForgeLogs();
                    }
                } catch (Throwable ignored) {
                }
                LockSupport.parkNanos(SAMPLE_INTERVAL_NS);
            }
        }
    }

    private void sampleWindowsTelemetry(MemorySegment pIdle, MemorySegment pKernel, MemorySegment pUser, MemorySegment memStatus) throws Throwable {
        if ((int) getSystemTimes.invokeExact(pIdle, pKernel, pUser) != 0) {
            long idle = pIdle.get(ValueLayout.JAVA_LONG, 0L);
            long kernel = pKernel.get(ValueLayout.JAVA_LONG, 0L);
            long user = pUser.get(ValueLayout.JAVA_LONG, 0L);
            long total = kernel + user;
            long activeKernel = Math.max(0L, kernel - idle);
            updateCpuDeltas(idle, activeKernel, total);
        }
        if ((int) globalMemoryStatusEx.invokeExact(memStatus) != 0) {
            long totalPhys = memStatus.get(ValueLayout.JAVA_LONG, 8L);
            long availPhys = memStatus.get(ValueLayout.JAVA_LONG, 16L);
            long usedPhys = Math.max(0L, totalPhys - availPhys);
            float toGb = 1.0f / (1024f * 1024f * 1024f);
            ramTotalGb = totalPhys * toGb;
            ramUsedGb = usedPhys * toGb;
            ramPct = totalPhys > 0 ? (float) usedPhys * 100f / (float) totalPhys : 0f;
        }
    }

    private void sampleLinuxTelemetry() {
        try {
            List<String> statLines = Files.readAllLines(Path.of("/proc/stat"));
            for (String line : statLines) {
                if (line.startsWith("cpu ")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 8) {
                        long user = Long.parseLong(parts[1]) + Long.parseLong(parts[2]);
                        long sys = Long.parseLong(parts[3]);
                        long idle = Long.parseLong(parts[4]) + Long.parseLong(parts[5]);
                        long irq = Long.parseLong(parts[6]) + Long.parseLong(parts[7]);
                        long steal = parts.length > 8 ? Long.parseLong(parts[8]) : 0L;
                        long kernel = sys + irq;
                        long total = user + kernel + idle + steal;
                        updateCpuDeltas(idle, kernel, total);
                    }
                    break;
                }
            }
            long memTotalKb = 0L;
            long memAvailKb = 0L;
            for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                if (line.startsWith("MemTotal:")) {
                    memTotalKb = parseProcMemKb(line);
                } else if (line.startsWith("MemAvailable:")) {
                    memAvailKb = parseProcMemKb(line);
                }
                if (memTotalKb > 0L && memAvailKb > 0L) break;
            }
            if (memTotalKb > 0L) {
                long usedKb = Math.max(0L, memTotalKb - memAvailKb);
                float toGb = 1.0f / (1024f * 1024f);
                ramTotalGb = memTotalKb * toGb;
                ramUsedGb = usedKb * toGb;
                ramPct = (float) usedKb * 100f / (float) memTotalKb;
            }
        } catch (Throwable ignored) {
        }
    }

    private static long parseProcMemKb(String line) {
        int i = 0;
        int n = line.length();
        while (i < n && !Character.isDigit(line.charAt(i))) i++;
        int j = i;
        while (j < n && Character.isDigit(line.charAt(j))) j++;
        return j > i ? Long.parseLong(line.substring(i, j)) : 0L;
    }

    private void sampleMacOsTelemetry(MemorySegment machInfoBuf, MemorySegment machCountPtr,
                                      MemorySegment sysctlSizePtr, MemorySegment sysctlVal,
                                      MemorySegment keyMemsize, MemorySegment keyPagesize) throws Throwable {
        if (machHostSelf == null || hostStatistics64 == null) return;
        int host = (int) machHostSelf.invokeExact();

        machCountPtr.set(ValueLayout.JAVA_INT, 0L, 4);
        if ((int) hostStatistics64.invokeExact(host, 3, machInfoBuf, machCountPtr) == 0) {
            long user = Integer.toUnsignedLong(machInfoBuf.get(ValueLayout.JAVA_INT, 0L));
            long sys = Integer.toUnsignedLong(machInfoBuf.get(ValueLayout.JAVA_INT, 4L));
            long idle = Integer.toUnsignedLong(machInfoBuf.get(ValueLayout.JAVA_INT, 8L));
            long nice = Integer.toUnsignedLong(machInfoBuf.get(ValueLayout.JAVA_INT, 12L));
            updateCpuDeltas(idle, sys, user + sys + idle + nice);
        }

        if (sysctlByName != null) {
            sysctlSizePtr.set(ValueLayout.JAVA_LONG, 0L, 8L);
            if ((int) sysctlByName.invokeExact(keyMemsize, sysctlVal, sysctlSizePtr, MemorySegment.NULL, 0L) == 0) {
                long totalBytes = sysctlVal.get(ValueLayout.JAVA_LONG, 0L);
                sysctlSizePtr.set(ValueLayout.JAVA_LONG, 0L, 8L);
                long pageSize = 16384L;
                if ((int) sysctlByName.invokeExact(keyPagesize, sysctlVal, sysctlSizePtr, MemorySegment.NULL, 0L) == 0) {
                    pageSize = Math.max(4096L, sysctlVal.get(ValueLayout.JAVA_LONG, 0L));
                }
                machCountPtr.set(ValueLayout.JAVA_INT, 0L, 38);
                if ((int) hostStatistics64.invokeExact(host, 4, machInfoBuf, machCountPtr) == 0) {
                    long active = Integer.toUnsignedLong(machInfoBuf.get(ValueLayout.JAVA_INT, 4L));
                    long wired = Integer.toUnsignedLong(machInfoBuf.get(ValueLayout.JAVA_INT, 12L));
                    long usedBytes = Math.min(totalBytes, (active + wired) * pageSize);
                    float toGb = 1.0f / (1024f * 1024f * 1024f);
                    ramTotalGb = totalBytes * toGb;
                    ramUsedGb = usedBytes * toGb;
                    ramPct = totalBytes > 0 ? (float) usedBytes * 100f / (float) totalBytes : 0f;
                }
            }
        }
    }

    private void updateCpuDeltas(long idle, long kernel, long total) {
        if (hasPrevCpuTicks) {
            long idleDiff = idle - prevIdleTicks;
            long kernelDiff = kernel - prevKernelTicks;
            long totalDiff = total - prevTotalTicks;
            if (totalDiff > 0L) {
                float pctTotal = (float) (totalDiff - idleDiff) * 100f / (float) totalDiff;
                float pctKern = (float) kernelDiff * 100f / (float) totalDiff;
                latestInstantTotal = Math.max(0f, Math.min(100f, pctTotal));
                latestInstantKernel = Math.max(0f, Math.min(latestInstantTotal, pctKern));
            }
        }
        prevIdleTicks = idle;
        prevKernelTicks = kernel;
        prevTotalTicks = total;
        hasPrevCpuTicks = true;
    }

    private void pollForgeLogs() {
        try {
            List<StartupNotificationManager.AgeMessage> msgs = StartupNotificationManager.getMessages();
            if (!msgs.isEmpty()) {
                String latest = msgs.get(msgs.size() - 1).message().getText();
                if (latest != null && !latest.isEmpty() && !latest.equals(lastStartupMsgSeen)) {
                    lastStartupMsgSeen = latest;
                    appendLogEntry("FML", latest);
                }
            }
        } catch (Throwable ignored) {
        }

        Path logPath = Path.of("logs", "debug.log");
        if (!Files.isRegularFile(logPath)) {
            logPath = Path.of("logs", "latest.log");
        }
        if (!Files.isRegularFile(logPath)) return;

        try (var ch = Files.newByteChannel(logPath)) {
            long fileSize = ch.size();
            if (fileSize < lastLogByteOffset) {
                lastLogByteOffset = 0L;
                partialLogLine = "";
            }
            if (fileSize == lastLogByteOffset) return;
            long toRead = Math.min(fileSize - lastLogByteOffset, 64L * 1024L);
            if (fileSize - lastLogByteOffset > 64L * 1024L) {
                lastLogByteOffset = fileSize - toRead;
            }
            ch.position(lastLogByteOffset);
            var bb = java.nio.ByteBuffer.allocate((int) toRead);
            int read = ch.read(bb);
            if (read <= 0) return;
            lastLogByteOffset += read;
            String chunk = partialLogLine + new String(bb.array(), 0, read, StandardCharsets.UTF_8);
            int lineStart = 0;
            int len = chunk.length();
            for (int i = 0; i < len; i++) {
                if (chunk.charAt(i) == '\n') {
                    String line = chunk.substring(lineStart, i).trim();
                    lineStart = i + 1;
                    ingestRawForgeLogLine(line);
                }
            }
            partialLogLine = lineStart < len ? chunk.substring(lineStart) : "";
        } catch (Throwable ignored) {
        }
    }

    private void ingestRawForgeLogLine(String raw) {
        if (raw == null || raw.isEmpty() || raw.charAt(0) != '[') return;
        // Typical Forge format: [07Ara2026 12:01:18.035] [main/DEBUG] [cpw.mods.modlauncher.Class/CAT]: message
        int colonSep = raw.indexOf("]: ");
        if (colonSep < 0) return;
        String msg = raw.substring(colonSep + 3).trim();
        if (msg.isEmpty() || msg.startsWith("Adding transformer ")) return; // skip ultra-spammy per-target transform lines

        String tag = "FORGE";
        int lastLBracket = raw.lastIndexOf('[', colonSep);
        if (lastLBracket >= 0) {
            String loggerFull = raw.substring(lastLBracket + 1, colonSep);
            int slash = loggerFull.lastIndexOf('/');
            if (slash > 0 && slash + 1 < loggerFull.length()) {
                tag = loggerFull.substring(slash + 1);
            } else {
                int dot = loggerFull.lastIndexOf('.');
                tag = dot >= 0 && dot + 1 < loggerFull.length() ? loggerFull.substring(dot + 1) : loggerFull;
            }
            if (tag.length() > 10) tag = tag.substring(0, 10);
        }
        appendLogEntry(tag.toUpperCase(Locale.ROOT), msg);
    }

    private void appendLogEntry(String tag, String msg) {
        synchronized (logTags) {
            int idx = (logHead + logCount) % MAX_LOG_ENTRIES;
            if (logCount == MAX_LOG_ENTRIES) {
                idx = logHead;
                logHead = (logHead + 1) % MAX_LOG_ENTRIES;
            } else {
                logCount++;
            }
            logTags[idx] = tag;
            logMsgs[idx] = msg;
        }
    }

    private void renderLoop() {
        long frameIdx = 0L;
        try (Arena frameTmp = Arena.ofConfined()) {
            MemorySegment px = frameTmp.allocate(ValueLayout.JAVA_INT);
            MemorySegment py = frameTmp.allocate(ValueLayout.JAVA_INT);

            if (OS_KIND == OS_WINDOWS && windowHandle == 0L) {
                initWindow();
                initSkiaObjects();
                allocateOrResizeSurface(fbWidth, fbHeight);
                System.out.println("[JingZero-EarlyDisplay] Dedicated Win32 Skia HWND open: 0x" + Long.toHexString(windowHandle)
                        + " (" + fbWidth + "x" + fbHeight + ")");
            }
            final long framePeriodNs = 16_666_667L; // Exact 60 FPS target (10ms telemetry runs independently)
            long nextFrameDeadline = System.nanoTime() + framePeriodNs;
            while (running.get()) {
                try {
                    if (OS_KIND == OS_WINDOWS && glfwPollEvents != null) {
                        glfwPollEvents.invokeExact();
                    }
                    syncFramebufferSize(px, py);
                    renderFrame(frameIdx++);
                    presentToWindow();
                } catch (Throwable t) {
                    if (renderErrorLogged.compareAndSet(false, true)) {
                        System.err.println("[JingZero-EarlyDisplay] Render error: " + t);
                        t.printStackTrace(System.err);
                    }
                }
                long nowNs = System.nanoTime();
                long remainingNs = nextFrameDeadline - nowNs;
                if (remainingNs > 0L) {
                    LockSupport.parkNanos(remainingNs);
                    nextFrameDeadline += framePeriodNs;
                } else {
                    nextFrameDeadline = nowNs + framePeriodNs;
                }
            }
        } catch (Throwable t) {
            System.err.println("[JingZero-EarlyDisplay] Early render thread aborted: " + t);
            t.printStackTrace(System.err);
        } finally {
            if (OS_KIND == OS_WINDOWS && windowHandle != 0L) {
                try (Arena tmp = Arena.ofConfined()) {
                    MemorySegment px = tmp.allocate(ValueLayout.JAVA_INT);
                    MemorySegment py = tmp.allocate(ValueLayout.JAVA_INT);
                    glfwGetWindowSize.invokeExact(windowHandle, px, py);
                    int w = px.get(ValueLayout.JAVA_INT, 0L);
                    int h = py.get(ValueLayout.JAVA_INT, 0L);
                    if (w > 100 && h > 100) {
                        this.winWidth = w;
                        this.winHeight = h;
                    }
                    glfwGetWindowPos.invokeExact(windowHandle, px, py);
                    this.winX = px.get(ValueLayout.JAVA_INT, 0L);
                    this.winY = py.get(ValueLayout.JAVA_INT, 0L);
                    glfwDestroyWindow.invokeExact(windowHandle);
                    this.windowHandle = 0L;
                    this.nativeWindowPtr = 0L;
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void renderFrame(long frame) throws Throwable {
        if (skCanvas == null || skCanvas.equals(MemorySegment.NULL)) return;
        int w = fbWidth;
        int h = fbHeight;
        float s = Math.max(1.0f, Math.min(w / 854.0f, h / 480.0f));
        updateFontScale(s);

        // 1. High-contrast Obsidian-Oak gradient background covering full current framebuffer
        skCanvasClear.invokeExact(skCanvas, OAK_OBSIDIAN);
        drawVerticalGradientRect(0f, 0f, w, h, OAK_OBSIDIAN, OAK_BASE, 24);

        // Subtle low-luminance architectural grid (keeps cards and copper accents high-contrast)
        setPaintColor(scratchStrokePaint, OAK_GRID, Math.max(0.85f, 0.8f * s));
        float gridStep = 36f * s;
        for (float gx = gridStep; gx < w; gx += gridStep) {
            skCanvasDrawLine.invokeExact(skCanvas, gx, 0f, gx, (float) h, scratchStrokePaint);
        }
        for (float gy = gridStep; gy < h; gy += gridStep) {
            skCanvasDrawLine.invokeExact(skCanvas, 0f, gy, (float) w, gy, scratchStrokePaint);
        }

        // Outer frame border (#584428) + inner hairline + Copper L-brackets + Copper rivets
        drawRoundRect(8f * s, 8f * s, w - 8f * s, h - 8f * s, 8f * s, OAK_BORDER, true, 1.4f * s);
        drawRoundRect(12f * s, 12f * s, w - 12f * s, h - 12f * s, 6f * s, 0x669A5038, true, 0.9f * s);
        float cLen = 26f * s;
        setPaintColor(scratchStrokePaint, COPPER_PEAK, 2.2f * s);
        // Top-left & Bottom-right copper brackets
        skCanvasDrawLine.invokeExact(skCanvas, 8f * s, 8f * s, 8f * s + cLen, 8f * s, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, 8f * s, 8f * s, 8f * s, 8f * s + cLen, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, w - 8f * s - cLen, h - 8f * s, w - 8f * s, h - 8f * s, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, w - 8f * s, h - 8f * s - cLen, w - 8f * s, h - 8f * s, scratchStrokePaint);
        // Top-right & Bottom-left warm copper brackets
        setPaintColor(scratchStrokePaint, COPPER_MAIN, 1.8f * s);
        skCanvasDrawLine.invokeExact(skCanvas, w - 8f * s - cLen, 8f * s, w - 8f * s, 8f * s, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, w - 8f * s, 8f * s, w - 8f * s, 8f * s + cLen, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, 8f * s, h - 8f * s, 8f * s + cLen, h - 8f * s, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, 8f * s, h - 8f * s - cLen, 8f * s, h - 8f * s, scratchStrokePaint);

        // 2. Top Hardware Telemetry Header (10 ms real sampling, smooth 250 ms macro scroll)
        float cardTop = 20f * s;
        float cardH = 114f * s;
        float cpuLeft = 22f * s;
        float cpuW = (w - 56f * s) * 0.56f;
        float memLeft = cpuLeft + cpuW + 12f * s;
        float memW = (w - 22f * s) - memLeft;

        // CPU Macro Graph Card with copper left accent strip & corner rivets
        drawRoundRect(cpuLeft, cardTop, cpuLeft + cpuW, cardTop + cardH, 6f * s, OAK_PANEL, false, 0f);
        drawRoundRect(cpuLeft, cardTop, cpuLeft + cpuW, cardTop + cardH, 6f * s, COPPER_DARK, true, 1.15f * s);
        setPaintColor(scratchPaint, COPPER_PEAK, 0f);
        setRect(cpuLeft + 8f * s, cardTop + 6f * s, cpuLeft + 10.5f * s, cardTop + 18f * s);
        skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        drawText(String.format("CPU %.1f%%  ·  KERNEL %.1f%%  (10ms)", cpuTotalPct, cpuKernelPct),
                fontSmall, cpuLeft + 16f * s, cardTop + 16f * s, TEXT_CREAM);
        drawCopperRivets(cpuLeft, cardTop, cpuW, cardH, s);

        drawCpuTelemetryGraph(cpuLeft + 8f * s, cardTop + 24f * s, cpuW - 16f * s, cardH - 32f * s, s);

        // Memory & JVM Heap Card (3-band Task-Manager copper composition bars!)
        drawRoundRect(memLeft, cardTop, memLeft + memW, cardTop + cardH, 6f * s, OAK_PANEL, false, 0f);
        drawRoundRect(memLeft, cardTop, memLeft + memW, cardTop + cardH, 6f * s, COPPER_DARK, true, 1.15f * s);
        drawCopperRivets(memLeft, cardTop, memW, cardH, s);

        float ramFracTotal = Math.max(0f, Math.min(1f, ramPct / 100f));
        float jvmCommitGb = heapCommittedMb / 1024.0f;
        float ramJvmFrac = ramTotalGb > 0f ? Math.min(ramFracTotal, jvmCommitGb / ramTotalGb) : 0f;
        float ramOsFrac = Math.max(0f, ramFracTotal - ramJvmFrac);
        drawText(String.format("SYSTEM RAM  %.1f / %.1f GB (%.0f%%)", ramUsedGb, ramTotalGb, ramPct),
                fontSmall, memLeft + 12f * s, cardTop + 20f * s, TEXT_CREAM);
        drawCopperTriBandBar(memLeft + 12f * s, cardTop + 27f * s, memW - 24f * s, 16f * s,
                ramOsFrac, ramJvmFrac, s);

        float heapUsedFrac = Math.max(0f, Math.min(1f, (float) heapUsedMb / (float) heapMaxMb));
        float heapCommFrac = Math.max(0f, Math.min(1f - heapUsedFrac, (float) (heapCommittedMb - heapUsedMb) / (float) heapMaxMb));
        drawText(String.format("JVM HEAP  %d / %d / %d MB (%.0f%%)", heapUsedMb, heapCommittedMb, heapMaxMb, heapPct),
                fontSmall, memLeft + 12f * s, cardTop + 65f * s, COPPER_SHINE);
        drawCopperTriBandBar(memLeft + 12f * s, cardTop + 72f * s, memW - 24f * s, 16f * s,
                heapUsedFrac, heapCommFrac, s);

        // 3. Center Forge / JingZero Copper Title & Ornamental Copper Rule
        float midTop = cardTop + cardH;
        float logTop = h - 154f * s;
        float centerY = midTop + (logTop - midTop) * 0.25f;
        String brand = "JINGZERO  ·  FORGE EARLY DISPLAY";
        float brandW = measureText(brand, fontTitle);
        drawText(brand, fontTitle, (w - brandW) * 0.5f, centerY, COPPER_SHINE);

        float ruleW = Math.min(340f * s, w * 0.44f);
        float ruleLeft = (w - ruleW) * 0.5f;
        float ruleY = centerY + 6f * s;
        setPaintColor(scratchStrokePaint, COPPER_DARK, 1.0f * s);
        skCanvasDrawLine.invokeExact(skCanvas, ruleLeft, ruleY, w * 0.5f - 8f * s, ruleY, scratchStrokePaint);
        skCanvasDrawLine.invokeExact(skCanvas, w * 0.5f + 8f * s, ruleY, ruleLeft + ruleW, ruleY, scratchStrokePaint);
        setPaintColor(scratchPaint, COPPER_PEAK, 0f);
        skCanvasDrawCircle.invokeExact(skCanvas, w * 0.5f, ruleY, 2.5f * s, scratchPaint);

        String sub = "Minecraft " + mcVersion + "  ·  Forge " + forgeVersion + "  ·  Skia + Vulkan 1.4";
        float subW = measureText(sub, fontSmall);
        drawText(sub, fontSmall, (w - subW) * 0.5f, centerY + 22f * s, COPPER_TEXT);

        // 4. Progress Bars (up to 2 active StartupNotificationManager meters)
        List<ProgressMeter> meters = StartupNotificationManager.getCurrentProgress();
        float barW = Math.min(540f * s, w * 0.62f);
        float barX = (w - barW) * 0.5f;
        float barY = centerY + 50f * s;
        int shown = Math.min(2, meters.size());
        for (int i = 0; i < shown; i++) {
            ProgressMeter pm = meters.get(i);
            float y = barY + i * 44f * s;
            drawText(pm.label().getText(), fontBody, barX, y, i == 0 ? TEXT_CREAM : COPPER_SHINE);
            if (pm.steps() == 0) {
                float p = (frame % 90L) / 90.0f;
                drawCopperBar(barX, y + 7f * s, barW, 18f * s, Math.max(0f, p - 0.14f), Math.min(1f, p + 0.14f), s);
            } else {
                drawCopperBar(barX, y + 7f * s, barW, 18f * s, 0f, Math.max(0f, Math.min(1f, pm.progress())), s);
            }
        }

        // 5. Bottom Multi-Column Forge Log Console (4-5 cols + top/bottom Gaussian blur + alpha fade)
        float logL = 22f * s;
        float logR = w - 22f * s;
        float logBot = h - 22f * s;
        drawForgeLogConsole(logL, logTop, logR, logBot, w, s);
    }

    private void drawForgeLogConsole(float logL, float logTop, float logR, float logBot, int winW, float s) throws Throwable {
        drawRoundRect(logL, logTop, logR, logBot, 6f * s, OAK_TRACK, false, 0f);
        drawRoundRect(logL, logTop, logR, logBot, 6f * s, COPPER_DARK, true, 1.15f * s);
        setPaintColor(scratchPaint, COPPER_MAIN, 0f);
        setRect(logL, logTop + 6f * s, logL + 2.5f * s, logBot - 6f * s);
        skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);

        int cols = winW >= 1200 ? 5 : 4;
        String[] snapTags;
        String[] snapMsgs;
        int n;
        synchronized (logTags) {
            n = logCount;
            snapTags = new String[n];
            snapMsgs = new String[n];
            for (int i = 0; i < n; i++) {
                int idx = (logHead + i) % MAX_LOG_ENTRIES;
                snapTags[i] = logTags[idx];
                snapMsgs[i] = logMsgs[idx];
            }
        }

        float innerL = logL + 8f * s;
        float innerR = logR - 8f * s;
        float innerTop = logTop + 6f * s;
        float innerBot = logBot - 18f * s;
        float innerW = Math.max(40f, innerR - innerL);
        float innerH = Math.max(20f, innerBot - innerTop);
        float colW = innerW / cols;
        float rowH = 14.5f * s;

        // Subtle column divider hairlines
        setPaintColor(scratchStrokePaint, 0x2E9A5038, Math.max(0.75f, 0.8f * s));
        for (int c = 1; c < cols; c++) {
            float cx = innerL + c * colW;
            skCanvasDrawLine.invokeExact(skCanvas, cx, logTop + 8f * s, cx, innerBot, scratchStrokePaint);
        }

        int totalRows = (n + cols - 1) / cols;
        float totalContentH = totalRows * rowH;
        float targetScroll = Math.max(0f, totalContentH - innerH + rowH * 0.4f);
        smoothLogScrollPx += (targetScroll - smoothLogScrollPx) * 0.16f;
        if (Math.abs(targetScroll - smoothLogScrollPx) < 0.25f) smoothLogScrollPx = targetScroll;

        float edgeH = Math.min(22f * s, innerH * 0.22f);

        // Pass A: Crisp scrolled multi-column logs in sharp center zone (no sharp overlap under blur edges)
        int saveFull = (int) skCanvasSave.invokeExact(skCanvas);
        setRect(innerL, innerTop + edgeH, innerR, innerBot - edgeH);
        skCanvasClipRect.invokeExact(skCanvas, scratchRect, true);
        drawLogRowsWindow(snapTags, snapMsgs, n, cols, innerL, innerTop, innerBot, colW, rowH, smoothLogScrollPx, false, s);
        skCanvasRestore.invokeExact(skCanvas);

        // Pass B: Gaussian-blurred (SkMaskFilter_MakeBlur) + translucent feather on TOP and BOTTOM edges
        if (edgeH > 4f) {
            drawBlurredEdgeZone(snapTags, snapMsgs, n, cols, innerL, innerTop, innerR, innerTop + edgeH,
                    innerTop, innerBot, colW, rowH, smoothLogScrollPx, true, s);
            drawBlurredEdgeZone(snapTags, snapMsgs, n, cols, innerL, innerBot - edgeH, innerR, innerBot,
                    innerTop, innerBot, colW, rowH, smoothLogScrollPx, false, s);
        }

        // Bottom console footer bar (column badge + entry count + telemetry badge)
        String leftStat = String.format("FORGE LOG STREAM · %d LINES · %d COLUMNS", n, cols);
        drawText(leftStat, fontMicro, logL + 10f * s, logBot - 6f * s, COPPER_TEXT);
        String badge = "JVMTI Pre-Forge Hook · 10ms Sampling";
        float badgeW = measureText(badge, fontMicro);
        drawText(badge, fontMicro, logR - 10f * s - badgeW, logBot - 6f * s, COPPER_PEAK);
    }

    private void drawBlurredEdgeZone(String[] tags, String[] msgs, int n, int cols,
                                     float zL, float zTop, float zR, float zBot,
                                     float viewTop, float viewBot, float colW, float rowH,
                                     float scrollY, boolean isTopEdge, float s) throws Throwable {
        if (blurLayerPaint != null && cachedBlurFilter != null && !cachedBlurFilter.equals(MemorySegment.NULL)) {
            int saveClip = (int) skCanvasSave.invokeExact(skCanvas);
            setRect(zL, zTop, zR, zBot);
            skCanvasClipRect.invokeExact(skCanvas, scratchRect, true);
            drawLogRowsWindow(tags, msgs, n, cols, zL, viewTop, viewBot, colW, rowH, scrollY, true, s);
            skCanvasRestore.invokeExact(skCanvas);
        }

        // Smooth alpha feather overlay so edges dissolve cleanly into OAK_TRACK
        int steps = 10;
        float stepH = (zBot - zTop) / steps;
        for (int i = 0; i < steps; i++) {
            float frac = (i + 0.5f) / steps;
            float alphaFrac = isTopEdge ? (1.0f - frac) : frac;
            int alpha = Math.max(0, Math.min(242, (int) (alphaFrac * alphaFrac * 242f)));
            int fadeCol = (alpha << 24) | (OAK_TRACK & 0x00FFFFFF);
            setPaintColor(scratchPaint, fadeCol, 0f);
            setRect(zL, zTop + i * stepH, zR, zTop + (i + 1) * stepH + 0.5f);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        }
    }

    private void drawLogRowsWindow(String[] tags, String[] msgs, int n, int cols,
                                   float innerL, float innerTop, float innerBot,
                                   float colW, float rowH, float scrollY, boolean blurred, float s) throws Throwable {
        if (n == 0) {
            drawText("Waiting for Forge / ModLauncher boot stream...", fontMicro, innerL + 4f * s, innerTop + 12f * s, COPPER_TEXT);
            return;
        }
        int totalRows = (n + cols - 1) / cols;
        int firstVisRow = Math.max(0, (int) Math.floor(scrollY / rowH) - 1);
        int lastVisRow = Math.min(totalRows - 1, (int) Math.ceil((scrollY + (innerBot - innerTop)) / rowH) + 1);
        float tagPad = 4f * s;
        float textPadRight = 6f * s;
        MemorySegment paint = blurred && blurLayerPaint != null ? blurLayerPaint : scratchTextPaint;

        for (int r = firstVisRow; r <= lastVisRow; r++) {
            float baselineY = innerTop + (r * rowH - scrollY) + 11.2f * s;
            for (int c = 0; c < cols; c++) {
                int idx = r * cols + c;
                if (idx >= n) break;
                float cellL = innerL + c * colW + tagPad;
                float cellR = innerL + (c + 1) * colW - textPadRight;
                if (cellR <= cellL + 10f) continue;

                int saveCell = (int) skCanvasSave.invokeExact(skCanvas);
                setRect(cellL, baselineY - 11f * s, cellR, baselineY + 4f * s);
                skCanvasClipRect.invokeExact(skCanvas, scratchRect, false);

                String tagStr = "[" + tags[idx] + "] ";
                float tagW = measureText(tagStr, fontMicro);
                drawTextWithPaint(tagStr, fontMicro, cellL, baselineY, blurred ? 0xAAE3826C : COPPER_PEAK, paint);
                drawTextWithPaint(msgs[idx], fontMicro, cellL + tagW, baselineY, blurred ? 0xAAFFF3EA : TEXT_CREAM, paint);

                skCanvasRestore.invokeExact(skCanvas);
            }
        }
    }

    private void drawTextWithPaint(String text, MemorySegment font, float x, float y, int argb, MemorySegment paint) throws Throwable {
        if (text == null || text.isEmpty()) return;
        try (Arena tmp = Arena.ofConfined()) {
            MemorySegment utf8 = tmp.allocateFrom(text, StandardCharsets.UTF_8);
            MemorySegment blob = (MemorySegment) skTextBlobMakeFromString.invokeExact(utf8, font, 0);
            if (blob != null && !blob.equals(MemorySegment.NULL)) {
                setPaintColor(paint, argb, 0f);
                skCanvasDrawTextBlob.invokeExact(skCanvas, blob, x, y, paint);
                if (skTextBlobUnref != null) {
                    skTextBlobUnref.invokeExact(blob);
                }
            }
        }
    }

    private void drawCopperRivets(float x, float y, float w, float h, float s) throws Throwable {
        float off = 5.5f * s;
        float r = 1.4f * s;
        setPaintColor(scratchPaint, COPPER_WARM, 0f);
        skCanvasDrawCircle.invokeExact(skCanvas, x + off, y + off, r, scratchPaint);
        skCanvasDrawCircle.invokeExact(skCanvas, x + w - off, y + off, r, scratchPaint);
        skCanvasDrawCircle.invokeExact(skCanvas, x + off, y + h - off, r, scratchPaint);
        skCanvasDrawCircle.invokeExact(skCanvas, x + w - off, y + h - off, r, scratchPaint);
    }

    /**
     * Task-Manager style 3-band composition bar in 3 distinct Copper luminance levels:
     * [ Band 1: Active/Used (COPPER_DARK/MAIN) | Band 2: Committed/Reserved (COPPER_PEAK) | Band 3: Free (OAK_OBSIDIAN) ]
     */
    private void drawCopperTriBandBar(float x, float y, float w, float h, float band1Frac, float band2Frac, float s) throws Throwable {
        float pad = 1.5f * s;
        float innerX = x + pad;
        float innerW = Math.max(4f, w - 2f * pad);
        float innerY = y + pad;
        float innerB = y + h - pad;

        // Band 3 base (Free/Available recessed track)
        drawRoundRect(x, y, x + w, y + h, 3f * s, OAK_OBSIDIAN, false, 0f);

        float b1 = Math.max(0f, Math.min(1f, band1Frac));
        float b2 = Math.max(0f, Math.min(1f - b1, band2Frac));
        float w1 = b1 * innerW;
        float w2 = b2 * innerW;
        float divW = 2.0f * s;

        // Band 1: Active / Used (Deep Copper + Warm Highlight Top Edge)
        if (w1 > 1.5f) {
            setPaintColor(scratchPaint, COPPER_DARK, 0f);
            setRect(innerX, innerY, innerX + w1, innerB);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
            setPaintColor(scratchPaint, COPPER_MID, 0f);
            setRect(innerX, innerY, innerX + w1, innerY + (innerB - innerY) * 0.42f);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        }

        // Band 2: Committed Reserve / JVM Standby Sliver (Bright Illuminated Copper)
        if (w2 > 1.0f) {
            float x2 = innerX + w1;
            setPaintColor(scratchPaint, COPPER_MAIN, 0f);
            setRect(x2, innerY, x2 + w2, innerB);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
            setPaintColor(scratchPaint, COPPER_PEAK, 0f);
            setRect(x2, innerY, x2 + w2, innerY + (innerB - innerY) * 0.48f);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        }

        // Crisp vertical divider borders (exactly like Windows Task Manager 3-segment Memory Composition bar)
        if (w1 > 2f && (w1 + w2) < innerW - 1f) {
            setPaintColor(scratchPaint, COPPER_SHINE, 0f);
            setRect(innerX + w1 - divW * 0.5f, y, innerX + w1 + divW * 0.5f, y + h);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        }
        if (w2 > 1f && (w1 + w2) < innerW - 1f) {
            setPaintColor(scratchPaint, COPPER_SHINE, 0f);
            setRect(innerX + w1 + w2 - divW * 0.5f, y, innerX + w1 + w2 + divW * 0.5f, y + h);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        }

        // Outer bright copper frame border
        drawRoundRect(x, y, x + w, y + h, 3f * s, COPPER_PEAK, true, 1.3f * s);
    }

    private void drawCpuTelemetryGraph(float x, float y, float w, float h, float s) throws Throwable {
        if (w <= 8f || h <= 8f) return;
        drawRoundRect(x, y, x + w, y + h, 4f * s, OAK_TRACK, false, 0f);

        // Task-Manager interior reference grid (6x4)
        setPaintColor(scratchStrokePaint, OAK_GRID, Math.max(0.8f, 0.75f * s));
        for (int c = 1; c < 6; c++) {
            float gx = x + (w * c) / 6f;
            skCanvasDrawLine.invokeExact(skCanvas, gx, y + 2f, gx, y + h - 2f, scratchStrokePaint);
        }
        for (int r = 1; r < 4; r++) {
            float gy = y + (h * r) / 4f;
            skCanvasDrawLine.invokeExact(skCanvas, x + 2f, gy, x + w - 2f, gy, scratchStrokePaint);
        }

        float[] tot = new float[HISTORY_CAP];
        float[] kern = new float[HISTORY_CAP];
        int count;
        synchronized (cpuTotalHist) {
            count = histCount;
            int start = (histCursor - count + HISTORY_CAP) % HISTORY_CAP;
            for (int i = 0; i < count; i++) {
                int idx = (start + i) % HISTORY_CAP;
                tot[i] = cpuTotalHist[idx];
                kern[i] = cpuKernelHist[idx];
            }
        }
        if (count < 2) {
            drawRoundRect(x, y, x + w, y + h, 4f * s, OAK_BORDER, true, 0.9f * s);
            return;
        }

        float pad = 2f * s;
        float plotX = x + pad;
        float plotW = w - 2f * pad;
        float botY = y + h - pad;
        float plotH = h - 2f * pad;

        // Pass 1: Smooth semi-transparent Task-Manager copper fill below Total CPU & Kernel + crisp top Total CPU stroke
        float stepX = plotW / (float) (HISTORY_CAP - 1);
        int offset = HISTORY_CAP - count;
        float prevX = plotX + offset * stepX;
        float prevY = botY - (tot[0] / 100f) * plotH;

        for (int i = 1; i < count; i++) {
            float curX = plotX + (offset + i) * stepX;
            float curY = botY - (tot[i] / 100f) * plotH;
            int subCols = Math.max(1, (int) Math.ceil(curX - prevX));
            for (int px = 0; px < subCols; px++) {
                float t0 = (float) px / subCols;
                float t1 = (float) (px + 1) / subCols;
                float fx0 = prevX + (curX - prevX) * t0;
                float fx1 = prevX + (curX - prevX) * t1;
                float fyMid = prevY + (curY - prevY) * ((t0 + t1) * 0.5f);
                if (fyMid < botY - 0.5f) {
                    setPaintColor(scratchPaint, 0x48C87456, 0f);
                    setRect(fx0, fyMid, fx1 + 0.35f, botY);
                    skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
                }
            }
            setPaintColor(scratchStrokePaint, COPPER_PEAK, Math.max(1.2f, 1.35f * s));
            skCanvasDrawLine.invokeExact(skCanvas, prevX, prevY, curX, curY, scratchStrokePaint);
            prevX = curX;
            prevY = curY;
        }

        // Pass 2: Subtle translucent fill + crisp Euclidean arc-length dotted Kernel Times line (Windows Task Manager style)
        float prevKX = plotX + offset * stepX;
        float prevKY = botY - (kern[0] / 100f) * plotH;
        float dotSpacing = 4.0f * s;
        float distSinceDot = dotSpacing;
        float dotOuterR = Math.max(1.35f, 1.55f * s);
        float dotInnerR = Math.max(0.85f, 1.05f * s);

        for (int i = 1; i < count; i++) {
            float curKX = plotX + (offset + i) * stepX;
            float curKY = botY - (kern[i] / 100f) * plotH;
            int subCols = Math.max(1, (int) Math.ceil(curKX - prevKX));
            for (int px = 0; px < subCols; px++) {
                float t0 = (float) px / subCols;
                float t1 = (float) (px + 1) / subCols;
                float fx0 = prevKX + (curKX - prevKX) * t0;
                float fx1 = prevKX + (curKX - prevKX) * t1;
                float fkyMid = prevKY + (curKY - prevKY) * ((t0 + t1) * 0.5f);
                if (fkyMid < botY - 0.5f) {
                    setPaintColor(scratchPaint, 0x36A75A40, 0f);
                    setRect(fx0, fkyMid, fx1 + 0.35f, botY);
                    skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
                }
            }

            float dx = curKX - prevKX;
            float dy = curKY - prevKY;
            float segLen = (float) Math.hypot(dx, dy);
            if (segLen > 0.01f) {
                float covered = 0f;
                while (covered < segLen - 0.001f) {
                    float rem = segLen - covered;
                    float need = dotSpacing - distSinceDot;
                    if (need <= rem) {
                        covered += Math.max(0f, need);
                        float d = covered / segLen;
                        float cx = prevKX + dx * d;
                        float cy = prevKY + dy * d;
                        setPaintColor(scratchPaint, OAK_DEEP, 0f);
                        skCanvasDrawCircle.invokeExact(skCanvas, cx, cy, dotOuterR, scratchPaint);
                        setPaintColor(scratchPaint, TEXT_CREAM, 0f);
                        skCanvasDrawCircle.invokeExact(skCanvas, cx, cy, dotInnerR, scratchPaint);
                        distSinceDot = 0f;
                        if (need <= 0f) {
                            covered += 0.01f;
                        }
                    } else {
                        distSinceDot += rem;
                        covered = segLen;
                    }
                }
            }
            prevKX = curKX;
            prevKY = curKY;
        }

        drawRoundRect(x, y, x + w, y + h, 4f * s, OAK_BORDER, true, 0.9f * s);
    }

    private void drawCopperBar(float x, float y, float w, float h, float startFrac, float endFrac, float s) throws Throwable {
        drawRoundRect(x, y, x + w, y + h, 4f * s, OAK_TRACK, false, 0f);
        drawRoundRect(x, y, x + w, y + h, 4f * s, OAK_BORDER, true, 1.0f * s);
        float fillL = x + 2f * s + startFrac * Math.max(0f, w - 4f * s);
        float fillR = x + 2f * s + endFrac * Math.max(0f, w - 4f * s);
        if (fillR > fillL + 1f) {
            drawRoundRect(fillL, y + 2f * s, fillR, y + h - 2f * s, 3f * s, COPPER_MAIN, false, 0f);
            drawRoundRect(fillL, y + 2f * s, fillR, y + (h * 0.48f), 2f * s, COPPER_PEAK, false, 0f);
        }
    }

    private void drawVerticalGradientRect(float l, float t, float r, float b, int topCol, int botCol, int bands) throws Throwable {
        float bandH = (b - t) / bands;
        for (int i = 0; i < bands; i++) {
            float frac = i / (float) Math.max(1, bands - 1);
            int col = lerpColor(topCol, botCol, frac);
            setPaintColor(scratchPaint, col, 0f);
            setRect(l, t + i * bandH, r, t + (i + 1) * bandH + 0.5f);
            skCanvasDrawRect.invokeExact(skCanvas, scratchRect, scratchPaint);
        }
    }

    private void drawRoundRect(float l, float t, float r, float b, float rad, int argb, boolean stroke, float strokeW) throws Throwable {
        MemorySegment p = stroke ? scratchStrokePaint : scratchPaint;
        setPaintColor(p, argb, strokeW);
        setRect(l, t, r, b);
        skCanvasDrawRoundRect.invokeExact(skCanvas, scratchRect, rad, rad, p);
    }

    private void drawText(String text, MemorySegment font, float x, float y, int argb) throws Throwable {
        if (text == null || text.isEmpty()) return;
        try (Arena tmp = Arena.ofConfined()) {
            MemorySegment utf8 = tmp.allocateFrom(text, StandardCharsets.UTF_8);
            MemorySegment blob = (MemorySegment) skTextBlobMakeFromString.invokeExact(utf8, font, 0);
            if (blob != null && !blob.equals(MemorySegment.NULL)) {
                setPaintColor(scratchTextPaint, argb, 0f);
                skCanvasDrawTextBlob.invokeExact(skCanvas, blob, x, y, scratchTextPaint);
                if (skTextBlobUnref != null) {
                    skTextBlobUnref.invokeExact(blob);
                }
            }
        }
    }

    private float measureText(String text, MemorySegment font) throws Throwable {
        if (text == null || text.isEmpty()) return 0f;
        try (Arena tmp = Arena.ofConfined()) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            MemorySegment buf = tmp.allocate(bytes.length + 1L);
            buf.asSlice(0, bytes.length).copyFrom(MemorySegment.ofArray(bytes));
            return (float) skFontMeasureText.invokeExact(font, buf, (long) bytes.length, 0, MemorySegment.NULL);
        }
    }

    private void setRect(float l, float t, float r, float b) {
        scratchRect.set(ValueLayout.JAVA_FLOAT, 0L, l);
        scratchRect.set(ValueLayout.JAVA_FLOAT, 4L, t);
        scratchRect.set(ValueLayout.JAVA_FLOAT, 8L, r);
        scratchRect.set(ValueLayout.JAVA_FLOAT, 12L, b);
    }

    private void setPaintColor(MemorySegment paint, int argb, float strokeW) throws Throwable {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        skPaintSetARGB.invokeExact(paint, a, r, g, b);
        if (strokeW > 0f) {
            skPaintSetStrokeWidth.invokeExact(paint, strokeW);
        }
    }

    private static int lerpColor(int c0, int c1, float t) {
        int a = (int) (((c0 >>> 24) & 0xFF) + (((c1 >>> 24) & 0xFF) - ((c0 >>> 24) & 0xFF)) * t);
        int r = (int) (((c0 >>> 16) & 0xFF) + (((c1 >>> 16) & 0xFF) - ((c0 >>> 16) & 0xFF)) * t);
        int g = (int) (((c0 >>> 8) & 0xFF) + (((c1 >>> 8) & 0xFF) - ((c0 >>> 8) & 0xFF)) * t);
        int b = (int) ((c0 & 0xFF) + ((c1 & 0xFF) - (c0 & 0xFF)) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private void presentToWindow() throws Throwable {
        if (pixelBuf.equals(MemorySegment.NULL)) return;
        if (OS_KIND == OS_WINDOWS && nativeWindowPtr != 0L && getDC != null) {
            long hdc = (long) getDC.invokeExact(nativeWindowPtr);
            if (hdc != 0L) {
                try {
                    int drawn = (int) setDIBitsToDevice.invokeExact(hdc, 0, 0, fbWidth, fbHeight, 0, 0, 0, fbHeight, pixelBuf, bitmapInfo, 0);
                } finally {
                    int released = (int) releaseDC.invokeExact(nativeWindowPtr, hdc);
                }
            }
        } else if (OS_KIND == OS_LINUX && x11DisplayPtr != 0L && nativeWindowPtr != 0L && x11GcPtr != 0L && xCreateImage != null) {
            int screen = (int) xDefaultScreen.invokeExact(x11DisplayPtr);
            MemorySegment visual = (MemorySegment) xDefaultVisual.invokeExact(x11DisplayPtr, screen);
            int depth = (int) xDefaultDepth.invokeExact(x11DisplayPtr, screen);
            MemorySegment ximg = (MemorySegment) xCreateImage.invokeExact(
                    x11DisplayPtr, visual, depth, 2, 0, pixelBuf, fbWidth, fbHeight, 32, fbWidth * 4);
            if (ximg != null && !ximg.equals(MemorySegment.NULL)) {
                int put = (int) xPutImage.invokeExact(x11DisplayPtr, nativeWindowPtr, x11GcPtr, ximg, 0, 0, 0, 0, fbWidth, fbHeight);
                int flushed = (int) xFlush.invokeExact(x11DisplayPtr);
            }
        }
    }

    @Override
    public void updateFramebufferSize(final IntConsumer width, final IntConsumer height) {
        width.accept(this.fbWidth);
        height.accept(this.fbHeight);
    }

    @Override
    public long setupMinecraftWindow(final IntSupplier width, final IntSupplier height,
                                     final Supplier<String> title, final LongSupplier monitorSupplier) {
        ImmediateWindowHandler.updateProgress("Handing off JingZero Skia EarlyDisplay -> Vulkan 1.4");
        long prevWin = windowHandle;
        shutdownEarlyDisplay();
        if (OS_KIND == OS_WINDOWS) {
            try {
                if (glfwInit != null) {
                    int ignoredInit = (int) glfwInit.invokeExact();
                }
                glfwDefaultWindowHints.invokeExact();
                glfwWindowHint.invokeExact(GLFW_CLIENT_API, GLFW_NO_API);
                glfwWindowHint.invokeExact(GLFW_VISIBLE, GLFW_TRUE);
                glfwWindowHint.invokeExact(GLFW_RESIZABLE, GLFW_TRUE);
                int w = Math.max(winWidth, width != null ? width.getAsInt() : 854);
                int h = Math.max(winHeight, height != null ? height.getAsInt() : 480);
                try (Arena tmp = Arena.ofConfined()) {
                    MemorySegment tSeg = tmp.allocateFrom(title != null ? title.get() : "Minecraft* " + mcVersion, StandardCharsets.UTF_8);
                    long mcWin = (long) glfwCreateWindow.invokeExact(w, h, tSeg, 0L, 0L);
                    if (mcWin != 0L) {
                        glfwSetWindowPos.invokeExact(mcWin, winX, winY);
                        MemorySegment px = tmp.allocate(ValueLayout.JAVA_INT);
                        MemorySegment py = tmp.allocate(ValueLayout.JAVA_INT);
                        glfwGetFramebufferSize.invokeExact(mcWin, px, py);
                        this.fbWidth = Math.max(1, px.get(ValueLayout.JAVA_INT, 0L));
                        this.fbHeight = Math.max(1, py.get(ValueLayout.JAVA_INT, 0L));
                        this.windowHandle = mcWin;
                    }
                }
                glfwPollEvents = null;
                if (surfaceArena != null) {
                    surfaceArena.close();
                    surfaceArena = null;
                }
                if (nativeArena != null) {
                    nativeArena.close();
                    nativeArena = null;
                }
                System.out.println("[JingZero-EarlyDisplay] Handed off Vulkan window 0x" + Long.toHexString(windowHandle)
                        + " (" + fbWidth + "x" + fbHeight + ")");
                return windowHandle;
            } catch (Throwable t) {
                t.printStackTrace(System.err);
            }
        }
        try {
            if (prevWin != 0L && glfwSetWindowTitle != null) {
                try (Arena tmp = Arena.ofConfined()) {
                    MemorySegment tSeg = tmp.allocateFrom(title.get(), StandardCharsets.UTF_8);
                    glfwSetWindowTitle.invokeExact(prevWin, tSeg);
                }
            }
            glfwPollEvents = null;
            if (surfaceArena != null) {
                surfaceArena.close();
                surfaceArena = null;
            }
            if (nativeArena != null) {
                nativeArena.close();
                nativeArena = null;
            }
        } catch (Throwable ignored) {
        }
        return prevWin;
    }

    private void shutdownEarlyDisplay() {
        if (!handedOff.compareAndSet(false, true)) return;
        running.set(false);
        try {
            if (renderThread != null) renderThread.join(1000L);
            if (telemetryThread != null) telemetryThread.join(500L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        try {
            if (OS_KIND == OS_LINUX && x11DisplayPtr != 0L && x11GcPtr != 0L && xFreeGC != null) {
                int freed = (int) xFreeGC.invokeExact(x11DisplayPtr, x11GcPtr);
                x11GcPtr = 0L;
            }
        } catch (Throwable ignored) {
        }
        try {
            if (blurLayerPaint != null && skPaintSetMaskFilter != null) {
                skPaintSetMaskFilter.invokeExact(blurLayerPaint, MemorySegment.NULL);
            }
            if (cachedBlurFilter != null && !cachedBlurFilter.equals(MemorySegment.NULL)) {
                skRefCntBaseUnref.invokeExact(cachedBlurFilter);
                cachedBlurFilter = MemorySegment.NULL;
            }
            if (skSurface != null && !skSurface.equals(MemorySegment.NULL)) {
                skRefCntBaseUnref.invokeExact(skSurface);
                skSurface = MemorySegment.NULL;
            }
        } catch (Throwable ignored) {
        }
        if (OS_KIND != OS_WINDOWS) {
            try {
                if (surfaceArena != null) {
                    surfaceArena.close();
                    surfaceArena = null;
                }
                if (nativeArena != null) {
                    nativeArena.close();
                    nativeArena = null;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public boolean positionWindow(final Optional<Object> monitor, final IntConsumer widthSetter,
                                  final IntConsumer heightSetter, final IntConsumer xSetter, final IntConsumer ySetter) {
        widthSetter.accept(this.winWidth);
        heightSetter.accept(this.winHeight);
        xSetter.accept(this.winX);
        ySetter.accept(this.winY);
        return true;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> Supplier<T> loadingOverlay(final Supplier<?> mc, final Supplier<?> ri,
                                          final Consumer<Optional<Throwable>> ex, final boolean fade) {
        shutdownEarlyDisplay();
        return () -> {
            try {
                Class<?> mcCls = FMLLoader.getGameLayer().findModule("minecraft")
                        .map(m -> Class.forName(m, "net.minecraft.client.Minecraft")).orElseThrow();
                Class<?> riCls = FMLLoader.getGameLayer().findModule("minecraft")
                        .map(m -> Class.forName(m, "net.minecraft.server.packs.resources.ReloadInstance")).orElseThrow();
                Class<?> ovCls = FMLLoader.getGameLayer().findModule("minecraft")
                        .map(m -> Class.forName(m, "net.minecraft.client.gui.screens.LoadingOverlay")).orElseThrow();
                var ctor = ovCls.getConstructor(mcCls, riCls, Consumer.class, boolean.class);
                return (T) ctor.newInstance(mc.get(), ri.get(), ex, fade);
            } catch (Throwable t) {
                throw new IllegalStateException("Failed creating LoadingOverlay after EarlyDisplay handoff", t);
            }
        };
    }

    @Override
    public void updateModuleReads(final ModuleLayer layer) {
        layer.findModule("minecraft").ifPresent(m -> getClass().getModule().addReads(m));
        layer.findModule("forge").ifPresent(m -> getClass().getModule().addReads(m));
    }

    @Override
    public void periodicTick() {
        try {
            if (glfwPollEvents != null) {
                glfwPollEvents.invokeExact();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public String getGLVersion() {
        return "Vulkan 1.4 (JingZero Skia)";
    }
}
