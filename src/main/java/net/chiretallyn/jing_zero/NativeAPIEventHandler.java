package net.chiretallyn.jing_zero;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Central event, error, and logging handler for JingZero's 8 native computing modules.
 * <p>
 * Completely replaces legacy OpenGL {@code [GL Error]} console spam with branded,
 * color-coded native telemetry across:
 * <ul>
 *   <li><b>Vulkan:</b> Official Red (#E52521)</li>
 *   <li><b>Intel oneTBB:</b> Intel Deep Cyan-Blue (#0071C5)</li>
 *   <li><b>Intel oneMKL:</b> Intel Royal Blue (#005A9C)</li>
 *   <li><b>Intel Embree 4:</b> Intel Electric Cyan (#00A3E0)</li>
 *   <li><b>Intel Open VKL:</b> Intel Vibrant Cyan (#00C7FD)</li>
 *   <li><b>Intel XeSS:</b> Intel High-Tech Cyan (#00D2FF)</li>
 *   <li><b>NVIDIA DLSS:</b> NVIDIA Neon Green (#76B900)</li>
 *   <li><b>Skia 2D:</b> Google Skia Coral/Amber (#FF5722)</li>
 * </ul>
 * <p>
 * 100% Panama FFM, Zero LWJGL, Zero java.awt, Zero com.ibm.icu.
 */
public final class NativeAPIEventHandler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-NativeAPI");

    public enum NativeAPI {
        VULKAN("Vulkan 1.4", 0xE52521, "Vulkan Bare-Metal Graphics Core"),
        VKL("Open VKL", 0x00C7FD, "Intel Volumetric Kernel Library"),
        SKIA("Skia 2D", 0xFF5722, "Google Skia GPU Vector Engine"),
        TBB("oneTBB", 0x0071C5, "Intel Threading Building Blocks & tbbmalloc"),
        EMBREE("Embree 4", 0x00A3E0, "Intel High-Performance Ray Tracing BVH"),
        MKL("oneMKL", 0x005A9C, "Intel Math Kernel Library (AVX-512 BLAS)"),
        DLSS("NVIDIA DLSS", 0x76B900, "NVIDIA Streamline / DLSS 3.x Super-Resolution"),
        XESS("Intel XeSS", 0x00D2FF, "Intel Xe Super Sampling & Frame Generation"),
        MINIAUDIO("Miniaudio", 0x00E676, "Bare-Metal Multichannel Audio & DSP Graph (Zero OpenAL)"),
        AMSI("Windows AMSI", 0x00B0FF, "Windows Antimalware Scan Interface & Multi-Vector Security Shield");

        private final String displayName;
        private final int brandRgb;
        private final String description;

        NativeAPI(String displayName, int brandRgb, String description) {
            this.displayName = displayName;
            this.brandRgb = brandRgb;
            this.description = description;
        }

        public String getDisplayName() { return displayName; }
        public int getBrandRgb() { return brandRgb; }
        public String getDescription() { return description; }
    }

    /**
     * Marks an API as running on a verified cross-platform fallback tier (e.g. JDK 25 Vector API for MKL on ARM64).
     */
    public static void recordFallback(NativeAPI api, int tier, String backendName, String detail) {
        ModuleState state = STATES.get(api);
        state.status = APIStatus.FALLBACK_ACTIVE;
        state.activeTier = tier;
        state.activeBackend = (backendName != null) ? backendName : "Fallback";
        state.detail = (detail != null) ? detail : ("Running on " + state.activeBackend);
        state.lastEventTimestamp = System.currentTimeMillis();

        log(api, LogLevel.WARN, "Fallback active [T" + tier + ": " + state.activeBackend + "]: " + state.detail);
    }

    /**
     * Records a {@link net.chiretallyn.jing_zero.platform.FallbackLadder.Resolution} directly into telemetry state.
     */
    public static void recordResolution(NativeAPI api, net.chiretallyn.jing_zero.platform.FallbackLadder.Resolution res) {
        if (res == null) return;
        ModuleState state = STATES.get(api);
        state.activeTier = res.activeTier();
        state.activeBackend = res.backendName();
        if (res.isFallback()) {
            recordFallback(api, res.activeTier(), res.backendName(), res.detail());
        } else {
            recordInit(api, true, res.badge() + " " + res.detail());
        }
    }

    private static final Map<NativeAPI, ModuleState> STATES = new EnumMap<>(NativeAPI.class);
    private static final ConcurrentLinkedQueue<Component> PENDING_CHAT_MESSAGES = new ConcurrentLinkedQueue<>();

    static {
        for (NativeAPI api : NativeAPI.values()) {
            STATES.put(api, new ModuleState());
        }
    }

    private NativeAPIEventHandler() {}

    /**
     * Records the initialization state of a native API module.
     */
    public static void recordInit(NativeAPI api, boolean success, String detail) {
        ModuleState state = STATES.get(api);
        state.status = success ? APIStatus.ACTIVE : APIStatus.FAILED;
        state.detail = detail != null ? detail : (success ? "Online" : "Unknown error");
        state.lastEventTimestamp = System.currentTimeMillis();

        if (success) {
            log(api, LogLevel.INFO, "Initialized successfully: " + state.detail);
        } else {
            log(api, LogLevel.ERROR, "Initialization failed: " + state.detail);
        }
    }

    public enum APIStatus {
        UNINITIALIZED,
        INITIALIZING,
        ACTIVE,
        FALLBACK_ACTIVE,
        FAILED,
        UNAVAILABLE
    }

    public static final class ModuleState {
        private volatile APIStatus status = APIStatus.UNINITIALIZED;
        private volatile String detail = "Awaiting initialization";
        private volatile int activeTier = 0;
        private volatile String activeBackend = "";
        private volatile long lastEventTimestamp = 0L;

        public APIStatus getStatus() { return status; }
        public String getDetail() { return detail; }

        public int getActiveTier() {
            return activeTier;
        }

        public String getActiveBackend() {
            return activeBackend;
        }

        public String getTierBadge() {
            return activeBackend.isEmpty() ? "" : "[T" + activeTier + ": " + activeBackend + "]";
        }
        public long getLastEventTimestamp() { return lastEventTimestamp; }
    }

    /**
     * Marks an API as unavailable on the current platform/hardware (e.g. non-NVIDIA GPU for DLSS).
     */
    public static void recordUnavailable(NativeAPI api, String reason) {
        ModuleState state = STATES.get(api);
        state.status = APIStatus.UNAVAILABLE;
        state.detail = reason;
        state.lastEventTimestamp = System.currentTimeMillis();

        log(api, LogLevel.WARN, "Hardware/platform unavailable: " + reason);
    }

    public enum LogLevel {
        INFO, WARN, ERROR, FATAL
    }

    public static void info(NativeAPI api, String message) {
        log(api, LogLevel.INFO, message);
    }

    public static void warn(NativeAPI api, String message) {
        log(api, LogLevel.WARN, message);
    }

    public static void error(NativeAPI api, String message) {
        log(api, LogLevel.ERROR, message);
    }

    public static void error(NativeAPI api, String message, Throwable t) {
        String fullMsg = message + (t != null ? " (" + t.getClass().getSimpleName() + ": " + t.getMessage() + ")" : "");
        log(api, LogLevel.ERROR, fullMsg);
        if (t != null) {
            LOGGER.error("[" + api.getDisplayName() + "] Stack trace:", t);
        }
    }

    /**
     * Dispatches a branded log message to both the game console and Minecraft in-game chat.
     */
    public static void log(NativeAPI api, LogLevel level, String message) {
        // 1. Console Output
        String consolePrefix = "[" + api.getDisplayName() + "] ";
        switch (level) {
            case INFO -> LOGGER.info("{}{}", consolePrefix, message);
            case WARN -> LOGGER.warn("{}{}", consolePrefix, message);
            case ERROR -> LOGGER.error("{}{}", consolePrefix, message);
            case FATAL -> LOGGER.fatal("{}{}", consolePrefix, message);
        }

        // 2. Build In-Game Chat Component with Official Brand Color
        MutableComponent tag = Component.literal("[" + api.getDisplayName() + "] ")
                .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(api.getBrandRgb())).withBold(true));

        int textRgb;
        switch (level) {
            case INFO -> textRgb = 0xE0E0E0;   // Light silver
            case WARN -> textRgb = 0xFFD54F;   // Amber
            case ERROR -> textRgb = 0xFF5252;  // Soft red
            case FATAL -> textRgb = 0xFF1744;  // Deep vibrant red
            default -> textRgb = 0xFFFFFF;
        }

        MutableComponent body = Component.literal(message)
                .setStyle(Style.EMPTY.withColor(TextColor.fromRgb(textRgb)));

        MutableComponent chatMessage = tag.append(body);
        dispatchToChat(chatMessage);
    }

    /**
     * Intercepts legacy GLFW error callbacks (from Window.defaultErrorCallback).
     * Decodes the native error string via Panama FFM (Zero LWJGL).
     */
    public static void handleGlfwError(int errorCode, long descriptionPtr) {
        String description = "Unknown GLFW error";
        if (descriptionPtr != 0L) {
            try {
                description = MemorySegment.ofAddress(descriptionPtr).reinterpret(512).getString(0, StandardCharsets.UTF_8);
            } catch (Throwable t) {
                description = "Failed reading error at 0x" + Long.toHexString(descriptionPtr);
            }
        }

        // Under bare-metal Vulkan (GLFW_NO_API), legacy OpenGL context checks trigger benign GLFW_NO_CURRENT_CONTEXT (0x10002)
        if (errorCode == 0x10002 && net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().isInitialized()) {
            LOGGER.debug("[Vulkan 1.4] Suppressed benign GLFW_NO_CURRENT_CONTEXT (0x10002): {}", description);
            return;
        }

        log(NativeAPI.VULKAN, LogLevel.ERROR, "GLFW Subsystem Error [0x" + Integer.toHexString(errorCode) + "]: " + description);
    }

    /**
     * Intercepts legacy OpenGL debug messages (from GlDebug.printDebugLog).
     * Silences useless OpenGL vendor noise while routing true graphics anomalies through Vulkan.
     */
    public static void handleGlDebugError(int id, int category, int severity, String message) {
        // Map OpenGL severity to JingZero LogLevel
        LogLevel level = LogLevel.WARN;
        if (severity == 37190 /* GL_DEBUG_SEVERITY_HIGH */) {
            level = LogLevel.ERROR;
        } else if (severity == 37192 /* GL_DEBUG_SEVERITY_NOTIFICATION */) {
            level = LogLevel.INFO;
        }

        log(NativeAPI.VULKAN, level, "Graphics Pipeline Debug [0x" + Integer.toHexString(id) + "]: " + message);
    }

    /**
     * Dispatches a colored message component to the Minecraft client chat hud if ready,
     * or queues it for the next active tick.
     */
    public static void dispatchToChat(Component component) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gui != null && mc.gui.getChat() != null) {
                // Drain any pending queue first
                while (!PENDING_CHAT_MESSAGES.isEmpty()) {
                    Component pending = PENDING_CHAT_MESSAGES.poll();
                    if (pending != null) {
                        mc.execute(() -> mc.gui.getChat().addMessage(pending));
                    }
                }
                mc.execute(() -> mc.gui.getChat().addMessage(component));
            } else {
                PENDING_CHAT_MESSAGES.offer(component);
            }
        } catch (Throwable ignored) {
            PENDING_CHAT_MESSAGES.offer(component);
        }
    }

    /**
     * Called during client tick to flush any messages queued before the GUI was alive.
     */
    public static void flushPendingChat() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gui != null && mc.gui.getChat() != null) {
                while (!PENDING_CHAT_MESSAGES.isEmpty()) {
                    Component pending = PENDING_CHAT_MESSAGES.poll();
                    if (pending != null) {
                        mc.execute(() -> mc.gui.getChat().addMessage(pending));
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    public static ModuleState getState(NativeAPI api) {
        return STATES.get(api);
    }

    public static Map<NativeAPI, ModuleState> getAllStates() {
        return STATES;
    }
}
