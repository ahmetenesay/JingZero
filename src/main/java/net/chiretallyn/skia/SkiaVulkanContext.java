package net.chiretallyn.skia;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/**
 * Panama FFM bridge for Skia Ganesh Vulkan ({@code GrDirectContexts_MakeVulkan}) sharing
 * JingZero's live {@code VkInstance}, {@code VkPhysicalDevice}, {@code VkDevice}, and {@code VkQueue}.
 */
public final class SkiaVulkanContext {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SkiaVk");
    private static volatile MemorySegment grDirectContext = MemorySegment.NULL;
    private static volatile Arena contextArena;

    private SkiaVulkanContext() {
    }

    public static synchronized boolean initFromVulkan(
            MemorySegment vkInstance,
            MemorySegment vkPhysicalDevice,
            MemorySegment vkDevice,
            MemorySegment vkQueue,
            int graphicsQueueFamilyIndex) {
        if (!grDirectContext.equals(MemorySegment.NULL)) {
            return true;
        }
        if (vkInstance == null || vkInstance.equals(MemorySegment.NULL)
                || vkDevice == null || vkDevice.equals(MemorySegment.NULL)) {
            return false;
        }
        try {
            SymbolLookup lookup = SymbolLookup.loaderLookup();
            MemorySegment makeVkAddr = lookup.find("GrDirectContexts_MakeVulkan").orElse(MemorySegment.NULL);
            if (makeVkAddr.equals(MemorySegment.NULL)) {
                LOGGER.debug("[SkiaVulkanContext] GrDirectContexts_MakeVulkan not exported; staying on raster bridge.");
                return false;
            }
            MethodHandle makeVulkan = Linker.nativeLinker().downcallHandle(
                    makeVkAddr,
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS)
            );

            Arena arena = TbbArena.ofShared();
            // GrVkGetProc: PFN_vkVoidFunction (*)(const char* pName, VkInstance instance, VkDevice device)
            FunctionDescriptor getProcDesc = FunctionDescriptor.of(
                    ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS);
            MemorySegment getProcStub = Linker.nativeLinker().upcallStub(
                    MethodHandles.lookup().findStatic(SkiaVulkanContext.class, "vkGetProc",
                            java.lang.invoke.MethodType.methodType(MemorySegment.class, MemorySegment.class, MemorySegment.class, MemorySegment.class)),
                    getProcDesc, arena
            );

            // GrVkBackendContext layout (64-bit Windows):
            // 0: fInstance (ptr), 8: fPhysicalDevice (ptr), 16: fDevice (ptr), 24: fQueue (ptr),
            // 32: fGraphicsQueueIndex (u32), 36: fMinAPIVersion (u32), 40: fInstanceVersion (u32),
            // 44: fMaxAPIVersion (u32), 48: fExtensions (u32), 56: fVkExtensions (ptr),
            // 64: fFeatures (u32), 72: fDeviceFeatures (ptr), 80: fDeviceFeatures2 (ptr),
            // 88: fMemoryAllocator (ptr), 96: fGetProc (ptr), 104: fOwnsInstanceAndDevice (bool),
            // 105: fProtectedContext (u8)
            MemorySegment backendCtx = arena.allocate(128, 8);
            backendCtx.fill((byte) 0);
            backendCtx.set(ValueLayout.ADDRESS, 0L, vkInstance);
            backendCtx.set(ValueLayout.ADDRESS, 8L, vkPhysicalDevice);
            backendCtx.set(ValueLayout.ADDRESS, 16L, vkDevice);
            backendCtx.set(ValueLayout.ADDRESS, 24L, vkQueue);
            backendCtx.set(ValueLayout.JAVA_INT, 32L, graphicsQueueFamilyIndex);
            backendCtx.set(ValueLayout.JAVA_INT, 36L, Vulkan.VK_API_VERSION_1_3());
            backendCtx.set(ValueLayout.JAVA_INT, 40L, Vulkan.VK_API_VERSION_1_3());
            backendCtx.set(ValueLayout.JAVA_INT, 44L, Vulkan.VK_API_VERSION_1_3());
            backendCtx.set(ValueLayout.ADDRESS, 96L, getProcStub);

            MemorySegment ctx = (MemorySegment) makeVulkan.invokeExact(backendCtx);
            if (ctx == null || ctx.equals(MemorySegment.NULL)) {
                arena.close();
                LOGGER.warn("[SkiaVulkanContext] GrDirectContexts_MakeVulkan returned NULL.");
                return false;
            }
            grDirectContext = ctx;
            contextArena = arena;
            LOGGER.info("[SkiaVulkanContext] Skia Ganesh Vulkan GrDirectContext active (shared VkDevice=0x{}).",
                    Long.toHexString(vkDevice.address()));
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[SkiaVulkanContext] Skia Ganesh Vulkan init skipped: {}", t.getMessage());
            return false;
        }
    }

    @SuppressWarnings("unused")
    private static MemorySegment vkGetProc(MemorySegment pName, MemorySegment instance, MemorySegment device) {
        if (device != null && !device.equals(MemorySegment.NULL)) {
            MemorySegment addr = Vulkan.vkGetDeviceProcAddr(device, pName);
            if (addr != null && !addr.equals(MemorySegment.NULL)) return addr;
        }
        return Vulkan.vkGetInstanceProcAddr(instance != null ? instance : MemorySegment.NULL, pName);
    }

    public static boolean isAvailable() {
        return !grDirectContext.equals(MemorySegment.NULL);
    }

    public static MemorySegment getGrDirectContext() {
        return grDirectContext;
    }

    public static synchronized void destroy() {
        if (!grDirectContext.equals(MemorySegment.NULL)) {
            try {
                Skia.GrDirectContext_releaseResourcesAndAbandonContext(grDirectContext);
            } catch (Throwable ignored) {
            }
            grDirectContext = MemorySegment.NULL;
        }
        if (contextArena != null) {
            try {
                contextArena.close();
            } catch (Throwable ignored) {
            }
            contextArena = null;
        }
    }
}
