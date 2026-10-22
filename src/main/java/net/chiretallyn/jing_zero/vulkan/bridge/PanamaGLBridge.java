package net.chiretallyn.jing_zero.vulkan.bridge;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.Locale;

/**
 * Pure Project Panama FFM Native OpenGL & Driver Interop Bridge (Zero LWJGL).
 * <p>
 * Directly resolves native driver symbols from `opengl32.dll` / `wglGetProcAddress` on Windows
 * or `libGL.so` on Linux, allowing GlStateManager and Blaze3D to communicate directly
 * with the graphics hardware without LWJGL intermediary overhead.
 */
public final class PanamaGLBridge {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-GLBridge");
    private static final Linker LINKER = Linker.nativeLinker();

    private static MethodHandle wglGetProcAddressHandle = null;
    private static SymbolLookup glLookup = null;

    static {
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            if (os.contains("win")) {
                glLookup = SymbolLookup.libraryLookup("opengl32.dll", Arena.global());
                glLookup.find("wglGetProcAddress").ifPresent(addr ->
                        wglGetProcAddressHandle = LINKER.downcallHandle(addr,
                                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS)));
                LOGGER.info("[PanamaGLBridge] Linked opengl32.dll and wglGetProcAddress via Panama FFM.");
            } else {
                glLookup = SymbolLookup.libraryLookup("libGL.so.1", Arena.global());
                LOGGER.info("[PanamaGLBridge] Linked libGL.so.1 via Panama FFM.");
            }
        } catch (Throwable t) {
            LOGGER.warn("[PanamaGLBridge] Driver OpenGL library lookup notice: {}", t.getMessage());
        }
    }

    private PanamaGLBridge() {}

    /**
     * Resolves an OpenGL function pointer either from the export table or via wglGetProcAddress.
     */
    public static MemorySegment getProcAddress(String functionName) {
        if (glLookup != null) {
            var opt = glLookup.find(functionName);
            if (opt.isPresent()) {
                return opt.get();
            }
        }

        if (wglGetProcAddressHandle != null) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment str = arena.allocateFrom(functionName);
                MemorySegment addr = (MemorySegment) wglGetProcAddressHandle.invokeExact(str);
                if (addr != null && !addr.equals(MemorySegment.NULL) && addr.address() != 0L && addr.address() != 1L && addr.address() != 2L && addr.address() != 3L && addr.address() != -1L) {
                    return addr;
                }
            } catch (Throwable ignored) {}
        }

        return MemorySegment.NULL;
    }
}
