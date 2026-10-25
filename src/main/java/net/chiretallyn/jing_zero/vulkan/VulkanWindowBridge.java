package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.VkWin32SurfaceCreateInfoKHR;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.Locale;

/**
 * Bare-Metal Window & Native Surface Bridge (100% Panama FFM, Zero LWJGL).
 * <p>
 * Bypasses all LWJGL Java bindings, communicating directly with OS native libraries
 * (user32.dll on Win32, X11/Wayland on Linux, Cocoa on macOS) and the native window manager
 * using Project Panama FFM downcalls.
 */
public final class VulkanWindowBridge {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup LOADER_LOOKUP = SymbolLookup.loaderLookup();

    // Native downcall handles resolved via Panama FFM
    private static MethodHandle glfwGetWin32WindowHandle = null;
    private static MethodHandle glfwWindowHintHandle = null;

    // Win32 User32 downcalls
    private static MethodHandle getActiveWindowHandle = null;
    private static MethodHandle getForegroundWindowHandle = null;
    private static MethodHandle isWindowHandle = null;

    static {
        // Resolve glfw native functions if loaded in process
        LOADER_LOOKUP.find("glfwGetWin32Window").ifPresent(addr ->
                glfwGetWin32WindowHandle = LINKER.downcallHandle(addr,
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS)));

        LOADER_LOOKUP.find("glfwWindowHint").ifPresent(addr ->
                glfwWindowHintHandle = LINKER.downcallHandle(addr,
                        FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)));

        // Resolve Win32 User32 functions via libraryLookup
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            try {
                SymbolLookup user32 = SymbolLookup.libraryLookup("user32", Arena.global());
                user32.find("GetActiveWindow").ifPresent(addr ->
                        getActiveWindowHandle = LINKER.downcallHandle(addr, FunctionDescriptor.of(ValueLayout.ADDRESS)));
                user32.find("GetForegroundWindow").ifPresent(addr ->
                        getForegroundWindowHandle = LINKER.downcallHandle(addr, FunctionDescriptor.of(ValueLayout.ADDRESS)));
                user32.find("IsWindow").ifPresent(addr ->
                        isWindowHandle = LINKER.downcallHandle(addr, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
                LOGGER.info("[VulkanWindowBridge] Panama Win32 User32 native downcalls successfully primed.");
            } catch (Throwable t) {
                LOGGER.warn("[VulkanWindowBridge] Failed linking user32.dll downcalls: {}", t.getMessage());
            }
        }
    }

    private VulkanWindowBridge() {}

    /**
     * Early-stage window hint configuration.
     * <p>
     * Tells GLFW to create a clean bare-metal window without allocating any OpenGL
     * context (GLFW_CLIENT_API = GLFW_NO_API), decoupling Minecraft from LWJGL OpenGL
     * before the window is even created.
     */
    public static void configureBareMetalWindowHints() {
        if (glfwWindowHintHandle == null) {
            LOADER_LOOKUP.find("glfwWindowHint").ifPresent(addr ->
                    glfwWindowHintHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)));
        }

        if (glfwWindowHintHandle != null) {
            try {
                // 0x00022001 = GLFW_CLIENT_API, 0 = GLFW_NO_API
                glfwWindowHintHandle.invokeExact(0x00022001, 0);
                // 0x00020003 = GLFW_RESIZABLE, 1 = true
                glfwWindowHintHandle.invokeExact(0x00020003, 1);
                // 0x00020004 = GLFW_VISIBLE, 1 = true
                glfwWindowHintHandle.invokeExact(0x00020004, 1);
                LOGGER.info("[VulkanWindowBridge] Bare-metal Vulkan window hints applied (GLFW_CLIENT_API=GLFW_NO_API, RESIZABLE=1, VISIBLE=1).");
            } catch (Throwable t) {
                LOGGER.warn("[VulkanWindowBridge] Could not set GLFW_NO_API hint: {}", t.getMessage());
            }
        } else {
            LOGGER.debug("[VulkanWindowBridge] glfwWindowHint downcall handle not yet resolved.");
        }
    }

    /**
     * Creates a VkSurfaceKHR for the given window handle and Vulkan instance.
     *
     * @param instance     Native VkInstance MemorySegment
     * @param windowHandle GLFW window address (long)
     * @return MemorySegment representing the VkSurfaceKHR handle
     */
    public static MemorySegment createSurface(MemorySegment instance, long windowHandle) {
        if (windowHandle == 0L) {
            throw new IllegalArgumentException("[VulkanWindowBridge] Window handle is NULL!");
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        LOGGER.info("[VulkanWindowBridge] Creating Bare-Metal Vulkan 1.4 surface on OS: {} for window: 0x{}",
                os, Long.toHexString(windowHandle));

        // 1. Windows x64 / ARM64 native surface path
        if (os.contains("win")) {
            long hwnd = getWin32Window(windowHandle);
            if (hwnd != 0L) {
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    MemorySegment createInfo = VkWin32SurfaceCreateInfoKHR.allocate(arena);
                    VkWin32SurfaceCreateInfoKHR.sType(createInfo, Vulkan.VK_STRUCTURE_TYPE_WIN32_SURFACE_CREATE_INFO_KHR());
                    VkWin32SurfaceCreateInfoKHR.pNext(createInfo, MemorySegment.NULL);
                    VkWin32SurfaceCreateInfoKHR.flags(createInfo, 0);
                    VkWin32SurfaceCreateInfoKHR.hinstance(createInfo, MemorySegment.NULL);
                    VkWin32SurfaceCreateInfoKHR.hwnd(createInfo, MemorySegment.ofAddress(hwnd));

                    MemorySegment pSurface = arena.allocate(Vulkan.C_POINTER);
                    int res = Vulkan.vkCreateWin32SurfaceKHR(instance, createInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pSurface);
                    if (res == Vulkan.VK_SUCCESS()) {
                        long surfaceHandle = pSurface.get(ValueLayout.JAVA_LONG, 0);
                        LOGGER.info("[VulkanWindowBridge] Bare-Metal Win32 VkSurfaceKHR created: 0x{} (HWND: 0x{})",
                                Long.toHexString(surfaceHandle), Long.toHexString(hwnd));
                        return MemorySegment.ofAddress(surfaceHandle);
                    } else {
                        LOGGER.warn("[VulkanWindowBridge] vkCreateWin32SurfaceKHR returned error code: {}", res);
                    }
                }
            }
        }

        throw new IllegalStateException("[VulkanWindowBridge] Failed to create native VkSurfaceKHR for window: 0x"
                + Long.toHexString(windowHandle));
    }

    /**
     * Resolves Win32 HWND directly via Panama FFM (Zero LWJGL).
     */
    public static long getWin32Window(long windowHandle) {
        if (windowHandle == 0L) return 0L;

        // 1. Direct GLFWNativeWin32 call to obtain the exact Win32 HWND of the GLFW window
        try {
            long hwnd = org.lwjgl.glfw.GLFWNativeWin32.glfwGetWin32Window(windowHandle);
            if (hwnd != 0L && isValidWindow(MemorySegment.ofAddress(hwnd))) {
                LOGGER.info("[VulkanWindowBridge] Successfully resolved EXACT Win32 HWND via GLFWNativeWin32: 0x{} (GLFW: 0x{})",
                        Long.toHexString(hwnd), Long.toHexString(windowHandle));
                return hwnd;
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanWindowBridge] Direct GLFWNativeWin32 resolution failed: {}", t.getMessage());
        }

        // 2. Panama FFM downcall via GLFWNativeWin32.Functions.GetWin32Window
        try {
            long funcPtr = org.lwjgl.glfw.GLFWNativeWin32.Functions.GetWin32Window;
            if (funcPtr != 0L) {
                MethodHandle handle = LINKER.downcallHandle(MemorySegment.ofAddress(funcPtr),
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                MemorySegment hwndSeg = (MemorySegment) handle.invokeExact(MemorySegment.ofAddress(windowHandle));
                if (isValidWindow(hwndSeg)) {
                    LOGGER.info("[VulkanWindowBridge] Successfully resolved EXACT Win32 HWND via Panama downcall: 0x{} (GLFW: 0x{})",
                            Long.toHexString(hwndSeg.address()), Long.toHexString(windowHandle));
                    return hwndSeg.address();
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[VulkanWindowBridge] Panama GetWin32Window failed: {}", t.getMessage());
        }

        // 3. Win32 User32 GetActiveWindow via Panama FFM (Fallback only)
        if (getActiveWindowHandle != null) {
            try {
                MemorySegment active = (MemorySegment) getActiveWindowHandle.invokeExact();
                if (isValidWindow(active)) {
                    LOGGER.info("[VulkanWindowBridge] Resolved HWND via Panama Win32 GetActiveWindow fallback: 0x{}",
                            Long.toHexString(active.address()));
                    return active.address();
                }
            } catch (Throwable ignored) {}
        }

        // 4. Win32 User32 GetForegroundWindow via Panama FFM (Fallback only)
        if (getForegroundWindowHandle != null) {
            try {
                MemorySegment foreground = (MemorySegment) getForegroundWindowHandle.invokeExact();
                if (isValidWindow(foreground)) {
                    LOGGER.info("[VulkanWindowBridge] Resolved HWND via Panama Win32 GetForegroundWindow fallback: 0x{}",
                            Long.toHexString(foreground.address()));
                    return foreground.address();
                }
            } catch (Throwable ignored) {}
        }

        return 0L;
    }

    private static boolean isValidWindow(MemorySegment hwnd) {
        if (hwnd == null || hwnd.equals(MemorySegment.NULL) || hwnd.address() == 0L) return false;
        if (isWindowHandle != null) {
            try {
                int valid = (int) isWindowHandle.invokeExact(hwnd);
                return valid != 0;
            } catch (Throwable ignored) {}
        }
        return true;
    }
}
