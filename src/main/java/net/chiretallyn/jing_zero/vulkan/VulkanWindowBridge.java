package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.VkWin32SurfaceCreateInfoKHR;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Bare-Metal Window & Native Surface Bridge across Windows, Linux, and macOS (100% Panama FFM, Zero LWJGL).
 * <p>
 * Resolves native OS and GLFW C-ABI symbols directly from loaded process libraries
 * ({@code kernel32.dll}/{@code user32.dll}/{@code glfw.dll} on Windows, {@code libdl}/{@code libglfw}
 * X11/Wayland on Linux, Cocoa/Metal {@code libglfw} on macOS) via Project Panama FFM downcalls.
 */
public final class VulkanWindowBridge {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup LOADER_LOOKUP = SymbolLookup.loaderLookup();

    // Native downcall handles resolved via pure Panama FFM (zero org.lwjgl Java bindings)
    private static MethodHandle glfwGetWin32WindowHandle = null;
    private static MethodHandle glfwWindowHintHandle = null;
    private static MethodHandle glfwInitVulkanLoaderHandle = null;
    private static MethodHandle glfwCreateWindowSurfaceHandle = null;
    private static MethodHandle glfwGetRequiredInstanceExtensionsHandle = null;
    private static volatile boolean glfwLoaderBound = false;

    // Win32 Kernel32 / User32 downcalls
    private static MethodHandle getModuleHandleA = null;
    private static MethodHandle getProcAddressWin32 = null;
    private static MethodHandle getActiveWindowHandle = null;
    private static MethodHandle getForegroundWindowHandle = null;
    private static MethodHandle isWindowHandle = null;

    // POSIX dlsym downcall (Linux / macOS)
    private static MethodHandle dlsymHandle = null;
    private static MethodHandle dlopenHandle = null;
    private static final boolean IS_WINDOWS;
    private static final boolean IS_MACOS;

    static {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        IS_WINDOWS = os.contains("win");
        IS_MACOS = os.contains("mac") || os.contains("darwin") || os.contains("osx");

        if (IS_WINDOWS) {
            try {
                SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
                kernel32.find("GetModuleHandleA").ifPresent(addr ->
                        getModuleHandleA = LINKER.downcallHandle(addr,
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS)));
                kernel32.find("GetProcAddress").ifPresent(addr ->
                        getProcAddressWin32 = LINKER.downcallHandle(addr,
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS)));

                SymbolLookup user32 = SymbolLookup.libraryLookup("user32", Arena.global());
                user32.find("GetActiveWindow").ifPresent(addr ->
                        getActiveWindowHandle = LINKER.downcallHandle(addr, FunctionDescriptor.of(ValueLayout.ADDRESS)));
                user32.find("GetForegroundWindow").ifPresent(addr ->
                        getForegroundWindowHandle = LINKER.downcallHandle(addr, FunctionDescriptor.of(ValueLayout.ADDRESS)));
                user32.find("IsWindow").ifPresent(addr ->
                        isWindowHandle = LINKER.downcallHandle(addr, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
                LOGGER.info("[VulkanWindowBridge] Panama Win32 Kernel32/User32 native downcalls primed.");
            } catch (Throwable t) {
                LOGGER.warn("[VulkanWindowBridge] Failed linking Win32 downcalls: {}", t.getMessage());
            }
        } else {
            SymbolLookup def = LINKER.defaultLookup();
            def.find("dlsym").ifPresent(addr ->
                    dlsymHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS)));
            def.find("dlopen").ifPresent(addr ->
                    dlopenHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT)));
        }

        glfwGetWin32WindowHandle = bindGlfw("glfwGetWin32Window",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        glfwWindowHintHandle = bindGlfw("glfwWindowHint",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        glfwCreateWindowSurfaceHandle = bindGlfw("glfwCreateWindowSurface",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        glfwGetRequiredInstanceExtensionsHandle = bindGlfw("glfwGetRequiredInstanceExtensions",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    }

    private static MemorySegment findGlfwSymbol(String name) {
        var opt = LOADER_LOOKUP.find(name);
        if (opt.isPresent()) {
            return opt.get();
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment symName = arena.allocateFrom(name);
            if (IS_WINDOWS && getModuleHandleA != null && getProcAddressWin32 != null) {
                for (String modName : new String[]{"glfw.dll", "glfw3.dll"}) {
                    MemorySegment hMod = (MemorySegment) getModuleHandleA.invokeExact(arena.allocateFrom(modName));
                    if (hMod != null && !hMod.equals(MemorySegment.NULL)) {
                        MemorySegment fn = (MemorySegment) getProcAddressWin32.invokeExact(hMod, symName);
                        if (fn != null && !fn.equals(MemorySegment.NULL)) {
                            return fn;
                        }
                    }
                }
            } else if (!IS_WINDOWS && dlsymHandle != null) {
                // RTLD_DEFAULT: (void*)0 on glibc/Linux, (void*)-2 on macOS
                MemorySegment rtldDefault = IS_MACOS ? MemorySegment.ofAddress(-2L) : MemorySegment.NULL;
                MemorySegment fn = (MemorySegment) dlsymHandle.invokeExact(rtldDefault, symName);
                if (fn != null && !fn.equals(MemorySegment.NULL)) {
                    return fn;
                }
                if (dlopenHandle != null) {
                    int flags = IS_MACOS ? (0x1 | 0x10) /* RTLD_LAZY | RTLD_NOLOAD */ : (0x00001 | 0x00004);
                    String[] libs = IS_MACOS ? new String[]{"libglfw.dylib", "libglfw.3.dylib"} : new String[]{"libglfw.so", "libglfw.so.3"};
                    for (String lib : libs) {
                        MemorySegment handle = (MemorySegment) dlopenHandle.invokeExact(arena.allocateFrom(lib), flags);
                        if (handle != null && !handle.equals(MemorySegment.NULL)) {
                            fn = (MemorySegment) dlsymHandle.invokeExact(handle, symName);
                            if (fn != null && !fn.equals(MemorySegment.NULL)) {
                                return fn;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return MemorySegment.NULL;
    }

    private static MethodHandle bindGlfw(String name, FunctionDescriptor desc) {
        MemorySegment addr = findGlfwSymbol(name);
        if (addr != null && !addr.equals(MemorySegment.NULL)) {
            return LINKER.downcallHandle(addr, desc);
        }
        return null;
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

    private static void ensureGlfwVulkanLoaderBound() {
        if (glfwLoaderBound) return;
        try {
            if (glfwInitVulkanLoaderHandle == null) {
                glfwInitVulkanLoaderHandle = bindGlfw("glfwInitVulkanLoader",
                        FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
            }
            if (glfwInitVulkanLoaderHandle != null) {
                MemorySegment pfn = Vulkan.vkGetInstanceProcAddr$address();
                if (pfn != null && !pfn.equals(MemorySegment.NULL)) {
                    glfwInitVulkanLoaderHandle.invokeExact(pfn);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            glfwLoaderBound = true;
        }
    }

    /**
     * Queries native GLFW (via pure Panama FFM) for the authoritative instance extensions required
     * to create surfaces on the active display backend (Win32, Linux X11/Wayland, or macOS Metal).
     */
    public static List<String> getRequiredGlfwInstanceExtensions() {
        ensureGlfwVulkanLoaderBound();
        List<String> result = new ArrayList<>();
        if (glfwGetRequiredInstanceExtensionsHandle == null) {
            glfwGetRequiredInstanceExtensionsHandle = bindGlfw("glfwGetRequiredInstanceExtensions",
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        }
        if (glfwGetRequiredInstanceExtensionsHandle == null) {
            return result;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pCount = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment extArrayPtr = (MemorySegment) glfwGetRequiredInstanceExtensionsHandle.invokeExact(pCount);
            int count = pCount.get(ValueLayout.JAVA_INT, 0);
            if (count > 0 && extArrayPtr != null && !extArrayPtr.equals(MemorySegment.NULL)) {
                MemorySegment ptrs = extArrayPtr.reinterpret((long) count * ValueLayout.ADDRESS.byteSize());
                for (int i = 0; i < count; i++) {
                    MemorySegment strPtr = ptrs.getAtIndex(ValueLayout.ADDRESS, i);
                    if (strPtr != null && !strPtr.equals(MemorySegment.NULL)) {
                        String name = strPtr.reinterpret(256).getString(0);
                        if (name != null && !name.isEmpty()) {
                            result.add(name);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.debug("[VulkanWindowBridge] Panama glfwGetRequiredInstanceExtensions notice: {}", t.getMessage());
        }
        return result;
    }

    /**
     * Creates a VkSurfaceKHR for the given window handle and Vulkan instance across
     * Windows (x64/arm64), Linux (x64/arm64 X11/Wayland), and macOS (x64/arm64 Metal/MoltenVK).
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

        // 1. Windows x64 / ARM64 native Win32 surface path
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

        // 2. Cross-platform GLFW surface path (Linux X11/Wayland, macOS Metal/MoltenVK, and Windows fallback)
        MemorySegment glfwSurface = createSurfaceViaGlfw(instance, windowHandle);
        if (glfwSurface != null && !glfwSurface.equals(MemorySegment.NULL)) {
            return glfwSurface;
        }

        throw new IllegalStateException("[VulkanWindowBridge] Failed to create native VkSurfaceKHR for window: 0x"
                + Long.toHexString(windowHandle));
    }

    private static MemorySegment createSurfaceViaGlfw(MemorySegment instance, long windowHandle) {
        ensureGlfwVulkanLoaderBound();
        if (glfwCreateWindowSurfaceHandle == null) {
            glfwCreateWindowSurfaceHandle = bindGlfw("glfwCreateWindowSurface",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT,
                            ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        }
        if (glfwCreateWindowSurfaceHandle == null) {
            return MemorySegment.NULL;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pSurface = arena.allocate(ValueLayout.JAVA_LONG);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            int res = (int) glfwCreateWindowSurfaceHandle.invokeExact(
                    instance, MemorySegment.ofAddress(windowHandle), vkAlloc, pSurface);
            long surf = pSurface.get(ValueLayout.JAVA_LONG, 0);
            if (res == Vulkan.VK_SUCCESS() && surf != 0L) {
                LOGGER.info("[VulkanWindowBridge] Cross-platform VkSurfaceKHR created via Panama glfwCreateWindowSurface: 0x{}",
                        Long.toHexString(surf));
                return MemorySegment.ofAddress(surf);
            }
            LOGGER.warn("[VulkanWindowBridge] Panama glfwCreateWindowSurface returned error code: {}", res);
        } catch (Throwable t) {
            LOGGER.warn("[VulkanWindowBridge] Cross-platform Panama GLFW surface creation failed: {}", t.getMessage());
        }
        return MemorySegment.NULL;
    }

    /**
     * Resolves Win32 HWND directly via Panama FFM (Zero LWJGL).
     */
    public static long getWin32Window(long windowHandle) {
        if (windowHandle == 0L) return 0L;

        // 1. Direct Panama FFM downcall to native glfwGetWin32Window(window)
        if (glfwGetWin32WindowHandle == null) {
            glfwGetWin32WindowHandle = bindGlfw("glfwGetWin32Window",
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        }
        if (glfwGetWin32WindowHandle != null) {
            try {
                MemorySegment hwndSeg = (MemorySegment) glfwGetWin32WindowHandle.invokeExact(MemorySegment.ofAddress(windowHandle));
                if (isValidWindow(hwndSeg)) {
                    LOGGER.info("[VulkanWindowBridge] Resolved Win32 HWND via Panama glfwGetWin32Window: 0x{} (GLFW: 0x{})",
                            Long.toHexString(hwndSeg.address()), Long.toHexString(windowHandle));
                    return hwndSeg.address();
                }
            } catch (Throwable t) {
                LOGGER.debug("[VulkanWindowBridge] Panama glfwGetWin32Window notice: {}", t.getMessage());
            }
        }

        // 2. Win32 User32 GetActiveWindow via Panama FFM (Fallback only)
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
