package net.chiretallyn.jing_zero.memory;

import java.io.ByteArrayOutputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;
import java.lang.invoke.VarHandle;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Deep JVM Native Memory &amp; Minecraft Off-Heap Interceptor
 * (OpenJDK 25 Class-File API + Official {@link Instrumentation} Engine).
 * <p>
 * Redefines and transforms both core {@code java.base} memory classes and any runtime native allocators:
 * <ul>
 *   <li>{@code jdk.internal.misc.Unsafe}: {@code allocateMemory}, {@code reallocateMemory}, {@code freeMemory}</li>
 *   <li>{@code jdk.internal.foreign.SegmentFactories}: {@code allocateMemoryWrapper} &rarr; {@code scalable_calloc}
 *       and eliminates the scalar 8-byte loop in {@code initNativeMemory(long, long)}</li>
 *   <li>{@code java.nio.DirectByteBuffer}: {@code <init>(int)} &rarr; single-pass {@code scalable_calloc}
 *       without redundant {@code Unsafe.setMemory} page-zeroing</li>
 *   <li>{@code org.lwjgl.system.MemoryUtil}, {@code org.lwjgl.system.jemalloc.JEmallocAllocator},
 *       and {@code org.lwjgl.stb.LibSTB} (transformed at bytecode level with zero {@code org.lwjgl} imports)</li>
 * </ul>
 * <p>
 * All pointers allocated by {@code tbbmalloc} (including standard, aligned, and cache-aligned blocks)
 * are tracked in a 64-way striped open-addressing pointer registry using 2-bit low-bit kind tags.
 * Pre-existing pointers allocated before {@link #install()} are safely forwarded to their original allocator.
 */
public final class JvmNativeTbbHook {

    private static final Logger LOGGER = Logger.getLogger(JvmNativeTbbHook.class.getName());

    private static final String UNSAFE_INTERNAL_NAME = "jdk/internal/misc/Unsafe";
    private static final String SEGMENT_FACTORIES_INTERNAL_NAME = "jdk/internal/foreign/SegmentFactories";
    private static final String DIRECT_BYTE_BUFFER_INTERNAL_NAME = "java/nio/DirectByteBuffer";
    private static final String LWJGL_MEMORY_UTIL_INTERNAL_NAME = "org/lwjgl/system/MemoryUtil";
    private static final String LWJGL_JEMALLOC_ALLOCATOR_INTERNAL_NAME = "org/lwjgl/system/jemalloc/JEmallocAllocator";
    private static final String LWJGL_JEMALLOC_INTERNAL_NAME = "org/lwjgl/system/jemalloc/JEmalloc";
    private static final String LWJGL_JEMALLOC_PACKAGE_PREFIX = "org/lwjgl/system/jemalloc/";
    private static final String LWJGL_STDLIB_ALLOCATOR_INTERNAL_NAME = "org/lwjgl/system/StdlibAllocator";
    private static final String LWJGL_LIBC_STDLIB_INTERNAL_NAME = "org/lwjgl/system/libc/LibCStdlib";
    private static final String LWJGL_RPMALLOC_ALLOCATOR_INTERNAL_NAME = "org/lwjgl/system/rpmalloc/RPmallocAllocator";
    private static final String LWJGL_RPMALLOC_INTERNAL_NAME = "org/lwjgl/system/rpmalloc/RPmalloc";
    private static final String LWJGL_RPMALLOC_PACKAGE_PREFIX = "org/lwjgl/system/rpmalloc/";
    private static final String LWJGL_LIB_STB_INTERNAL_NAME = "org/lwjgl/stb/LibSTB";

    /**
     * Public bridge class injected into {@code java.nio} (unconditionally exported by {@code java.base}
     * to every module in the JVM).
     */
    private static final String BRIDGE_INTERNAL_NAME = "java/nio/TbbNioBridge";
    private static final ClassDesc CD_BRIDGE = ClassDesc.ofInternalName(BRIDGE_INTERNAL_NAME);

    // Low 2-bit pointer tags (safe because all tbbmalloc pointers are >= 16-byte aligned)
    public static final int KIND_STANDARD = 0;
    public static final int KIND_ALIGNED = 1;
    public static final int KIND_CACHE_ALIGNED = 2;
    private static final long KIND_MASK = 3L;
    private static final long ADDR_MASK = ~KIND_MASK;

    private static volatile boolean installed = false;
    private static volatile Instrumentation instrumentation;

    private static MethodHandle mhOrigAllocate0;
    private static MethodHandle mhOrigReallocate0;
    private static MethodHandle mhOrigFree0;

    // Lazy fallback handles for pre-init pointers (resolved reflectively only if needed)
    private static volatile MethodHandle mhOrigJemallocFree;
    private static volatile MethodHandle mhOrigJemallocRealloc;
    private static volatile MethodHandle mhOrigLibcFree;
    private static volatile MethodHandle mhOrigLibcRealloc;

    // Native C upcall function pointers for C libraries (e.g. STB) that track pointers in our registry
    private static final long FN_TRACKED_MALLOC;
    private static final long FN_TRACKED_CALLOC;
    private static final long FN_TRACKED_REALLOC;
    private static final long FN_TRACKED_FREE;
    private static final long FN_TRACKED_ALIGNED_ALLOC;
    private static final long FN_TRACKED_ALIGNED_FREE;

    private static final LongAdder INTERCEPTED_ALLOCS = new LongAdder();
    private static final LongAdder INTERCEPTED_FREES = new LongAdder();
    private static final LongAdder LEGACY_FALLBACK_FREES = new LongAdder();

    // =========================================================================
    // 64-Way Striped Open-Addressing Tagged Pointer Registry
    // =========================================================================

    private static final int STRIPE_COUNT = 64;
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final PointerStripe[] STRIPES = new PointerStripe[STRIPE_COUNT];

    static {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            STRIPES[i] = new PointerStripe(1024);
        }

        long fnMalloc = TbbAllocator.getMallocAddress();
        long fnCalloc = TbbAllocator.getCallocAddress();
        long fnRealloc = TbbAllocator.getReallocAddress();
        long fnFree = TbbAllocator.getFreeAddress();
        long fnAlignedAlloc = TbbAllocator.getAlignedAllocAddress();
        long fnAlignedFree = TbbAllocator.getAlignedFreeAddress();

        try {
            Linker linker = Linker.nativeLinker();
            Arena globalArena = Arena.global();
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            fnMalloc = linker.upcallStub(
                    lookup.findStatic(JvmNativeTbbHook.class, "onLwjglMalloc",
                            MethodType.methodType(long.class, long.class)),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                    globalArena).address();

            fnCalloc = linker.upcallStub(
                    lookup.findStatic(JvmNativeTbbHook.class, "onLwjglCalloc",
                            MethodType.methodType(long.class, long.class, long.class)),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                    globalArena).address();

            fnRealloc = linker.upcallStub(
                    lookup.findStatic(JvmNativeTbbHook.class, "onLwjglRealloc",
                            MethodType.methodType(long.class, long.class, long.class)),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                    globalArena).address();

            fnFree = linker.upcallStub(
                    lookup.findStatic(JvmNativeTbbHook.class, "onCNativeFree",
                            MethodType.methodType(void.class, long.class)),
                    FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG),
                    globalArena).address();

            fnAlignedAlloc = linker.upcallStub(
                    lookup.findStatic(JvmNativeTbbHook.class, "onLwjglAlignedAlloc",
                            MethodType.methodType(long.class, long.class, long.class)),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                    globalArena).address();

            fnAlignedFree = linker.upcallStub(
                    lookup.findStatic(JvmNativeTbbHook.class, "onCNativeAlignedFree",
                            MethodType.methodType(void.class, long.class)),
                    FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG),
                    globalArena).address();
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[JvmNativeTbbHook] Upcall stub creation fallback to raw function pointers", t);
        }

        FN_TRACKED_MALLOC = fnMalloc;
        FN_TRACKED_CALLOC = fnCalloc;
        FN_TRACKED_REALLOC = fnRealloc;
        FN_TRACKED_FREE = fnFree;
        FN_TRACKED_ALIGNED_ALLOC = fnAlignedAlloc;
        FN_TRACKED_ALIGNED_FREE = fnAlignedFree;
    }

    public static void invokeOrigFallbackFree(long ptr) {
        if (ptr == 0L) return;
        try {
            MethodHandle mh = mhOrigLibcFree;
            if (mh == null) {
                // Call OS C-runtime free() directly via Panama defaultLookup() — NEVER call back into
                // bytecode-rewritten LWJGL LibCStdlib.nfree / JEmalloc.nje_free (which would infinitely recurse!)
                Linker linker = Linker.nativeLinker();
                MemorySegment freeAddr = linker.defaultLookup().find("free").orElse(MemorySegment.NULL);
                if (!freeAddr.equals(MemorySegment.NULL)) {
                    mh = linker.downcallHandle(freeAddr, FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));
                    mhOrigLibcFree = mh;
                }
            }
            if (mh != null) {
                mh.invokeExact(ptr);
            }
        } catch (Throwable ignored) {
        }
    }

    private static int mixHash(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return (int) (z ^ (z >>> 31));
    }

    private static PointerStripe stripeFor(long ptr) {
        long base = ptr & ADDR_MASK;
        int h = (int) ((base >>> 4) ^ (base >>> 20));
        return STRIPES[h & STRIPE_MASK];
    }

    public static void registerTbbPointer(long ptr, int kind) {
        if (ptr != 0L) {
            stripeFor(ptr).add(ptr, kind);
        }
    }

    public static int unregisterTbbPointer(long ptr) {
        return ptr != 0L ? stripeFor(ptr).removeAndGetKind(ptr) : -1;
    }

    public static boolean isTbbPointer(long ptr) {
        return ptr != 0L && stripeFor(ptr).contains(ptr);
    }

    // =========================================================================
    // Public Tracked Allocation API (Shared by JingMemoryEngine, JVM & Callbacks)
    // =========================================================================

    public static long allocateTracked(long bytes) {
        long ptr = TbbAllocator.mallocRaw(Math.max(bytes, 1L));
        if (ptr != 0L) {
            registerTbbPointer(ptr, KIND_STANDARD);
            INTERCEPTED_ALLOCS.increment();
        }
        return ptr;
    }

    public static long callocTracked(long num, long size) {
        long ptr = TbbAllocator.callocRaw(Math.max(num, 1L), Math.max(size, 1L));
        if (ptr != 0L) {
            registerTbbPointer(ptr, KIND_STANDARD);
            INTERCEPTED_ALLOCS.increment();
        }
        return ptr;
    }

    public static long alignedAllocTracked(long bytes, long alignment) {
        long align = Math.max(alignment, Long.BYTES);
        long ptr = TbbAllocator.alignedMallocRaw(Math.max(bytes, 1L), align);
        if (ptr != 0L) {
            registerTbbPointer(ptr, KIND_ALIGNED);
            INTERCEPTED_ALLOCS.increment();
        }
        return ptr;
    }

    public static long cacheAlignedAllocTracked(long bytes) {
        long ptr = TbbAllocator.cacheAlignedMallocRaw(Math.max(bytes, 1L));
        if (ptr != 0L) {
            registerTbbPointer(ptr, KIND_CACHE_ALIGNED);
            INTERCEPTED_ALLOCS.increment();
        }
        return ptr;
    }

    /**
     * Frees any tracked {@code tbbmalloc} pointer using its exact matching deallocator
     * ({@code scalable_free}, {@code scalable_aligned_free}, or {@code tbb_cache_aligned_deallocate}).
     *
     * @return {@code true} if the pointer was null or recognized and freed by {@code tbbmalloc},
     *         {@code false} if the pointer was allocated prior to hook installation by another allocator.
     */
    public static boolean freeTracked(long address) {
        if (address == 0L) {
            return true;
        }
        int kind = unregisterTbbPointer(address);
        if (kind < 0) {
            return false;
        }
        switch (kind) {
            case KIND_ALIGNED -> TbbAllocator.alignedFreeRaw(address);
            case KIND_CACHE_ALIGNED -> TbbAllocator.cacheAlignedFreeRaw(address);
            default -> TbbAllocator.freeRaw(address);
        }
        INTERCEPTED_FREES.increment();
        return true;
    }

    /**
     * Resizes a tracked {@code tbbmalloc} pointer, or returns {@code 0L} if {@code address} is an untracked foreign pointer.
     */
    public static long reallocTracked(long address, long bytes) {
        if (address == 0L) {
            return allocateTracked(bytes);
        }
        if (bytes == 0L) {
            freeTracked(address);
            return 0L;
        }
        int kind = unregisterTbbPointer(address);
        if (kind < 0) {
            return 0L;
        }
        long newPtr;
        if (kind == KIND_ALIGNED) {
            newPtr = TbbAllocator.alignedReallocRaw(address, bytes, 64L);
        } else if (kind == KIND_CACHE_ALIGNED) {
            newPtr = TbbAllocator.cacheAlignedMallocRaw(bytes);
            if (newPtr != 0L) {
                long oldSize = TbbAllocator.msizeRaw(address);
                long copyBytes = oldSize > 0L ? Math.min(oldSize, bytes) : bytes;
                MemorySegment.copy(
                        MemorySegment.ofAddress(address).reinterpret(copyBytes), 0L,
                        MemorySegment.ofAddress(newPtr).reinterpret(copyBytes), 0L,
                        copyBytes);
                TbbAllocator.cacheAlignedFreeRaw(address);
            }
        } else {
            newPtr = TbbAllocator.reallocRaw(address, bytes);
        }

        if (newPtr != 0L) {
            registerTbbPointer(newPtr, kind);
            INTERCEPTED_ALLOCS.increment();
        } else {
            // Re-register original pointer if realloc failed
            registerTbbPointer(address, kind);
        }
        return newPtr;
    }

    // =========================================================================
    // Hook Callbacks Invoked by java.nio.TbbNioBridge
    // =========================================================================

    public static long onAllocate(Object unsafe, long bytes) throws Throwable {
        if (bytes == 0L) {
            return 0L;
        }
        long ptr = allocateTracked(bytes);
        if (ptr != 0L) {
            return ptr;
        }
        return (long) mhOrigAllocate0.invoke(unsafe, bytes);
    }

    public static long onCalloc(Object unsafe, long bytes) throws Throwable {
        if (bytes == 0L) {
            return 0L;
        }
        long ptr = callocTracked(1L, bytes);
        if (ptr != 0L) {
            return ptr;
        }
        long fallback = (long) mhOrigAllocate0.invoke(unsafe, bytes);
        if (fallback != 0L) {
            MemorySegment.ofAddress(fallback).reinterpret(bytes).fill((byte) 0);
        }
        return fallback;
    }

    public static long onCallocRaw(long bytes) {
        if (bytes == 0L) {
            return 0L;
        }
        return callocTracked(1L, bytes);
    }

    public static long onReallocate(Object unsafe, long address, long bytes) throws Throwable {
        if (address == 0L) {
            return onAllocate(unsafe, bytes);
        }
        if (bytes == 0L) {
            onFree(unsafe, address);
            return 0L;
        }
        long newPtr = reallocTracked(address, bytes);
        if (newPtr != 0L) {
            return newPtr;
        }
        return (long) mhOrigReallocate0.invoke(unsafe, address, bytes);
    }

    public static void onFree(Object unsafe, long address) throws Throwable {
        if (freeTracked(address)) {
            return;
        }
        LEGACY_FALLBACK_FREES.increment();
        mhOrigFree0.invoke(unsafe, address);
    }

    // --- LWJGL / C-Native Bridge Callbacks ---

    public static long onLwjglMalloc(long bytes) {
        return allocateTracked(bytes);
    }

    public static long onLwjglCalloc(long num, long size) {
        return callocTracked(num, size);
    }

    public static long onLwjglRealloc(long ptr, long size) {
        if (ptr == 0L) {
            return allocateTracked(size);
        }
        if (size == 0L) {
            onCNativeFree(ptr);
            return 0L;
        }
        long resized = reallocTracked(ptr, size);
        if (resized != 0L) {
            return resized;
        }
        return invokeOrigFallbackRealloc(ptr, size);
    }

    public static boolean onLwjglFree(long ptr) {
        if (freeTracked(ptr)) {
            return true;
        }
        LEGACY_FALLBACK_FREES.increment();
        invokeOrigFallbackFree(ptr);
        return true;
    }

    public static long onLwjglAlignedAlloc(long alignment, long size) {
        return alignedAllocTracked(size, alignment);
    }

    public static boolean onLwjglAlignedFree(long ptr) {
        if (freeTracked(ptr)) {
            return true;
        }
        LEGACY_FALLBACK_FREES.increment();
        invokeOrigFallbackFree(ptr);
        return true;
    }

    public static void onCNativeFree(long ptr) {
        if (!freeTracked(ptr)) {
            LEGACY_FALLBACK_FREES.increment();
            invokeOrigFallbackFree(ptr);
        }
    }

    public static void onCNativeAlignedFree(long ptr) {
        if (!freeTracked(ptr)) {
            LEGACY_FALLBACK_FREES.increment();
            invokeOrigFallbackFree(ptr);
        }
    }

    public static long invokeOrigFallbackRealloc(long ptr, long size) {
        if (ptr == 0L) {
            return allocateTracked(size);
        }
        try {
            MethodHandle mh = mhOrigLibcRealloc;
            if (mh == null) {
                // Call OS C-runtime realloc() directly via Panama defaultLookup() — zero LWJGL recursion
                Linker linker = Linker.nativeLinker();
                MemorySegment reallocAddr = linker.defaultLookup().find("realloc").orElse(MemorySegment.NULL);
                if (!reallocAddr.equals(MemorySegment.NULL)) {
                    mh = linker.downcallHandle(reallocAddr,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));
                    mhOrigLibcRealloc = mh;
                }
            }
            if (mh != null) {
                long res = (long) mh.invokeExact(ptr, size);
                if (res != 0L) {
                    return res;
                }
            }
        } catch (Throwable ignored) {
        }
        // Fallback: If original CRT realloc returned 0 or failed, allocate fresh tracked buffer
        return allocateTracked(size);
    }

    private static void installAllocatorTransformer(Instrumentation inst) {
        ClassFileTransformer transformer = new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String className,
                                    Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
                                    byte[] classfileBuffer) {
                if (className == null) return null;
                try {
                    if (className.equals(LWJGL_MEMORY_UTIL_INTERNAL_NAME)) {
                        return transformLwjglMemoryUtilBytecode(classfileBuffer);
                    }
                    if (className.equals(LWJGL_JEMALLOC_ALLOCATOR_INTERNAL_NAME)
                            || className.equals(LWJGL_STDLIB_ALLOCATOR_INTERNAL_NAME)
                            || className.equals(LWJGL_RPMALLOC_ALLOCATOR_INTERNAL_NAME)) {
                        return transformLwjglJEmallocAllocatorBytecode(classfileBuffer, classBeingRedefined != null);
                    }
                    if (className.equals(LWJGL_JEMALLOC_INTERNAL_NAME)) {
                        return transformLwjglJEmallocBytecode(classfileBuffer, classBeingRedefined != null);
                    }
                    if (className.equals(LWJGL_LIBC_STDLIB_INTERNAL_NAME)) {
                        return transformLwjglLibCStdlibBytecode(classfileBuffer, classBeingRedefined != null);
                    }
                    if (className.equals(LWJGL_RPMALLOC_INTERNAL_NAME)) {
                        return transformLwjglRPmallocBytecode(classfileBuffer, classBeingRedefined != null);
                    }
                    if (className.startsWith(LWJGL_JEMALLOC_PACKAGE_PREFIX)
                            || className.startsWith(LWJGL_RPMALLOC_PACKAGE_PREFIX)) {
                        return transformLwjglGenericJEmallocClassBytecode(classfileBuffer);
                    }
                    if (className.equals(LWJGL_LIB_STB_INTERNAL_NAME)) {
                        return transformLwjglLibStbBytecode(classfileBuffer);
                    }
                    return null;
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[JvmNativeTbbHook] Failed transforming " + className, t);
                    return null;
                }
            }
        };

        inst.addTransformer(transformer, true);

        if (inst.isRetransformClassesSupported()) {
            List<Class<?>> toRetransform = new ArrayList<>();
            Class<?> loadedLibStb = null;
            for (Class<?> cls : inst.getAllLoadedClasses()) {
                String name = cls.getName();
                if (name.startsWith("org.lwjgl.system.jemalloc.")
                        || name.startsWith("org.lwjgl.system.rpmalloc.")
                        || name.equals("org.lwjgl.system.MemoryUtil")
                        || name.equals("org.lwjgl.system.StdlibAllocator")
                        || name.equals("org.lwjgl.system.libc.LibCStdlib")) {
                    if (inst.isModifiableClass(cls)) {
                        toRetransform.add(cls);
                    }
                } else if (name.equals("org.lwjgl.stb.LibSTB")) {
                    loadedLibStb = cls;
                }
            }
            if (!toRetransform.isEmpty()) {
                // Retransform one class at a time so one native-only pre-loaded class never aborts the entire batch
                for (Class<?> cls : toRetransform) {
                    try {
                        inst.retransformClasses(cls);
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[JvmNativeTbbHook] Retransform skipped for " + cls.getName(), t);
                    }
                }
            }
            if (loadedLibStb != null) {
                rebindLoadedLibStb(loadedLibStb, inst);
            }
        }
    }

    public static void invokeOrigJemallocFree(long ptr) {
        invokeOrigFallbackFree(ptr);
    }

    public static long invokeOrigJemallocRealloc(long ptr, long size) {
        return invokeOrigFallbackRealloc(ptr, size);
    }

    public static long getInterceptedAllocCount() {
        return INTERCEPTED_ALLOCS.sum();
    }

    public static long getInterceptedFreeCount() {
        return INTERCEPTED_FREES.sum();
    }

    public static long getLegacyFallbackFreeCount() {
        return LEGACY_FALLBACK_FREES.sum();
    }

    public static boolean isInstalled() {
        return installed;
    }

    public static void agentmain(String agentArgs, Instrumentation inst) {
        instrumentation = inst;
    }

    public static void premain(String agentArgs, Instrumentation inst) {
        instrumentation = inst;
    }

    // =========================================================================
    // Installation via Java 25 Class-File API + Official Instrumentation
    // =========================================================================

    public static synchronized boolean install() {
        if (installed) {
            return true;
        }
        try {
            if (!TbbAllocator.isAvailable()) {
                return false;
            }

            // 1. Obtain JVM Instrumentation via self-attach (-Djdk.attach.allowAttachSelf=true)
            Instrumentation inst = acquireInstrumentation();
            if (inst == null || !inst.isRedefineClassesSupported()) {
                LOGGER.warning("[JvmNativeTbbHook] JVM Instrumentation unavailable or redefineClasses unsupported.");
                return false;
            }

            // 2. Ensure java.base internal packages are open to our module via Instrumentation.redefineModule
            Module javaBase = Object.class.getModule();
            Module ourModule = JvmNativeTbbHook.class.getModule();
            inst.redefineModule(
                    javaBase,
                    Set.of(),
                    Map.of(),
                    Map.of(
                            "java.nio", Set.of(ourModule),
                            "jdk.internal.misc", Set.of(ourModule),
                            "jdk.internal.foreign", Set.of(ourModule)
                    ),
                    Set.of(),
                    Map.of()
            );

            // 3. Obtain privileged lookups inside java.base
            Class<?> jdkUnsafeClass = Class.forName("jdk.internal.misc.Unsafe");
            MethodHandles.Lookup unsafeLookup = MethodHandles.privateLookupIn(jdkUnsafeClass, MethodHandles.lookup());

            mhOrigAllocate0 = unsafeLookup.findVirtual(jdkUnsafeClass, "allocateMemory0",
                    MethodType.methodType(long.class, long.class));
            mhOrigReallocate0 = unsafeLookup.findVirtual(jdkUnsafeClass, "reallocateMemory0",
                    MethodType.methodType(long.class, long.class, long.class));
            mhOrigFree0 = unsafeLookup.findVirtual(jdkUnsafeClass, "freeMemory0",
                    MethodType.methodType(void.class, long.class));

            // 4. Define public bridge class java.nio.TbbNioBridge inside java.base (exported to ALL modules)
            MethodHandles.Lookup nioLookup = MethodHandles.privateLookupIn(ByteBuffer.class, MethodHandles.lookup());
            Class<?> bridgeClass;
            try {
                bridgeClass = Class.forName("java.nio.TbbNioBridge", false, null);
            } catch (ClassNotFoundException e) {
                byte[] bridgeBytes = buildBridgeClassBytes();
                bridgeClass = nioLookup.defineClass(bridgeBytes);
            }

            // 5. Wire MethodHandle hooks into java.nio.TbbNioBridge
            wireBridgeHandles(bridgeClass);

            // 6. Redefine core java.base off-heap classes (Unsafe, SegmentFactories, DirectByteBuffer)
            List<ClassDefinition> definitions = new ArrayList<>(3);

            byte[] origUnsafe = Files.readAllBytes(Path.of(URI.create("jrt:/java.base/" + UNSAFE_INTERNAL_NAME + ".class")));
            definitions.add(new ClassDefinition(jdkUnsafeClass, transformUnsafeBytecode(origUnsafe)));

            try {
                Class<?> segFactoriesClass = Class.forName("jdk.internal.foreign.SegmentFactories");
                byte[] origSegFactories = Files.readAllBytes(Path.of(URI.create("jrt:/java.base/" + SEGMENT_FACTORIES_INTERNAL_NAME + ".class")));
                definitions.add(new ClassDefinition(segFactoriesClass, transformSegmentFactoriesBytecode(origSegFactories)));
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[JvmNativeTbbHook] SegmentFactories hook skipped", t);
            }

            try {
                Class<?> dbbClass = Class.forName("java.nio.DirectByteBuffer");
                byte[] origDbb = Files.readAllBytes(Path.of(URI.create("jrt:/java.base/" + DIRECT_BYTE_BUFFER_INTERNAL_NAME + ".class")));
                definitions.add(new ClassDefinition(dbbClass, transformDirectByteBufferBytecode(origDbb)));
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[JvmNativeTbbHook] DirectByteBuffer hook skipped", t);
            }

            inst.redefineClasses(definitions.toArray(ClassDefinition[]::new));

            // 7. Install ClassFileTransformer for any runtime native allocator classes (MemoryUtil, JEmallocAllocator, LibSTB)
            installAllocatorTransformer(inst);

            // 8. Install Panama GLFW redirector & 0-LWJGL runtime call guard before Minecraft/Blaze3D loads
            LwjglZeroGuard.install(inst);

            installed = true;
            LOGGER.info("[JvmNativeTbbHook] 100% JVM Native Heap & Off-Heap hooked -> Intel oneTBB tbbmalloc "
                    + "(Unsafe + SegmentFactories + DirectByteBuffer + Native Allocator Transformer active).");
            return true;
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[JvmNativeTbbHook] Could not install deep JVM Unsafe hook", t);
        }
        return false;
    }

    private static void wireBridgeHandles(Class<?> bridgeClass) throws Throwable {
        MethodHandles.Lookup ourLookup = MethodHandles.lookup();
        MethodHandles.Lookup bridgeLookup = MethodHandles.privateLookupIn(bridgeClass, ourLookup);

        MutableCallSite[] sites = new MutableCallSite[]{
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_ALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onAllocate",
                                MethodType.methodType(long.class, Object.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_CALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onCalloc",
                                MethodType.methodType(long.class, Object.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_CALLOC_RAW",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onCallocRaw",
                                MethodType.methodType(long.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_REALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onReallocate",
                                MethodType.methodType(long.class, Object.class, long.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_FREE",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onFree",
                                MethodType.methodType(void.class, Object.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_MALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onLwjglMalloc",
                                MethodType.methodType(long.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_CALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onLwjglCalloc",
                                MethodType.methodType(long.class, long.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_REALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onLwjglRealloc",
                                MethodType.methodType(long.class, long.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_FREE",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onLwjglFree",
                                MethodType.methodType(boolean.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_ALIGNED_ALLOC",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onLwjglAlignedAlloc",
                                MethodType.methodType(long.class, long.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_ALIGNED_FREE",
                        ourLookup.findStatic(JvmNativeTbbHook.class, "onLwjglAlignedFree",
                                MethodType.methodType(boolean.class, long.class))),
                setBridgeCallSite(bridgeLookup, bridgeClass, "CS_LWJGL_MSIZE",
                        ourLookup.findStatic(TbbAllocator.class, "msizeRaw",
                                MethodType.methodType(long.class, long.class)))
        };
        MutableCallSite.syncAll(sites);
    }

    private static MutableCallSite setBridgeCallSite(MethodHandles.Lookup bridgeLookup, Class<?> bridgeClass,
                                                     String fieldName, MethodHandle target) throws Throwable {
        VarHandle vh = bridgeLookup.findStaticVarHandle(bridgeClass, fieldName, MutableCallSite.class);
        MutableCallSite site = (MutableCallSite) vh.get();
        site.setTarget(target);
        return site;
    }

    /**
     * Transforms {@code org/lwjgl/system/jemalloc/JEmalloc} so that all native entrypoints
     * route to {@code tbbmalloc}, and suppresses loading {@code jemalloc.dll} in {@code <clinit>}.
     */
    private static byte[] transformLwjglJEmallocBytecode(byte[] originalBytes, boolean alreadyLoaded) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        MethodTypeDesc mtdLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToBool = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                int flags = mm.flags().flagsMask();
                if (mName.equals("<clinit>")) {
                    if (!alreadyLoaded) {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> cob.return_());
                        return;
                    }
                }
                if (alreadyLoaded && (flags & ClassFile.ACC_NATIVE) != 0) {
                    // JVMTI forbids stripping ACC_NATIVE during retransformClasses on already-loaded classes
                    classBuilder.with(classElement);
                    return;
                }
                int cleanFlags = flags & ~ClassFile.ACC_NATIVE;
                switch (mName) {
                    case "nje_malloc", "nje_mallocx" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.invokestatic(CD_BRIDGE, "lwjglMalloc", mtdLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nje_calloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lload(2);
                            cob.invokestatic(CD_BRIDGE, "lwjglCalloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nje_realloc", "nje_rallocx" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lload(2);
                            cob.invokestatic(CD_BRIDGE, "lwjglRealloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nje_free", "nje_dallocx", "nje_sdallocx" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.invokestatic(CD_BRIDGE, "lwjglFree", mtdLongToBool);
                            cob.pop();
                            cob.return_();
                        });
                        return;
                    }
                    case "nje_aligned_alloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lload(2);
                            cob.invokestatic(CD_BRIDGE, "lwjglAlignedAlloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nje_sallocx", "nje_malloc_usable_size" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.invokestatic(CD_BRIDGE, "lwjglMsize", mtdLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nje_nallocx" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lreturn();
                        });
                        return;
                    }
                    default -> {
                        if ((flags & ClassFile.ACC_NATIVE) != 0) {
                            String retType = mm.methodTypeSymbol().returnType().descriptorString();
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                switch (retType) {
                                    case "V" -> cob.return_();
                                    case "J" -> { cob.lconst_0(); cob.lreturn(); }
                                    case "I", "Z", "B", "C", "S" -> { cob.iconst_0(); cob.ireturn(); }
                                    case "F" -> { cob.fconst_0(); cob.freturn(); }
                                    case "D" -> { cob.dconst_0(); cob.dreturn(); }
                                    default -> { cob.aconst_null(); cob.areturn(); }
                                }
                            });
                            return;
                        }
                    }
                }
            }
            classBuilder.with(classElement);
        };

        return cf.transformClass(model, classTransform);
    }

    private static void rebindLoadedLibStb(Class<?> libStbClass, Instrumentation inst) {
        try {
            Module stbModule = libStbClass.getModule();
            if (stbModule.isNamed()) {
                inst.redefineModule(
                        stbModule,
                        Set.of(),
                        Map.of(),
                        Map.of("org.lwjgl.stb", Set.of(JvmNativeTbbHook.class.getModule())),
                        Set.of(),
                        Map.of()
                );
            }
            MethodHandles.Lookup stbLookup = MethodHandles.privateLookupIn(libStbClass, MethodHandles.lookup());
            MethodHandle mhSetupMalloc = stbLookup.findStatic(libStbClass, "setupMalloc",
                    MethodType.methodType(void.class, long.class, long.class, long.class, long.class, long.class, long.class));
            mhSetupMalloc.invokeExact(
                    FN_TRACKED_MALLOC,
                    FN_TRACKED_CALLOC,
                    FN_TRACKED_REALLOC,
                    FN_TRACKED_FREE,
                    FN_TRACKED_ALIGNED_ALLOC,
                    FN_TRACKED_ALIGNED_FREE
            );
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[JvmNativeTbbHook] Could not rebind pre-loaded LibSTB.setupMalloc", t);
        }
    }

    private static Instrumentation acquireInstrumentation() {
        if (instrumentation != null) {
            return instrumentation;
        }
        Path tempJar = null;
        try {
            String holderInternalName = "jing_zero/agent/JingAgentBootstrap";
            ClassDesc cdHolder = ClassDesc.ofInternalName(holderInternalName);
            ClassDesc cdInst = ClassDesc.of("java.lang.instrument.Instrumentation");
            ClassDesc cdSystem = ClassDesc.of("java.lang.System");
            ClassDesc cdProps = ClassDesc.of("java.util.Properties");

            byte[] agentClassBytes = ClassFile.of().build(cdHolder, clb -> {
                clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);
                clb.withMethodBody("agentmain",
                        MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String, cdInst),
                        ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC,
                        cob -> {
                            cob.invokestatic(cdSystem, "getProperties", MethodTypeDesc.of(cdProps));
                            cob.ldc("jing_zero.jvm.instrumentation");
                            cob.aload(1);
                            cob.invokevirtual(cdProps, "put",
                                    MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object));
                            cob.pop();
                            cob.return_();
                        });
            });

            Manifest manifest = new Manifest();
            Attributes attrs = manifest.getMainAttributes();
            attrs.put(Attributes.Name.MANIFEST_VERSION, "1.0");
            attrs.put(new Attributes.Name("Agent-Class"), holderInternalName.replace('/', '.'));
            attrs.put(new Attributes.Name("Can-Redefine-Classes"), "true");
            attrs.put(new Attributes.Name("Can-Retransform-Classes"), "true");

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (JarOutputStream jos = new JarOutputStream(baos, manifest)) {
                JarEntry entry = new JarEntry(holderInternalName + ".class");
                jos.putNextEntry(entry);
                jos.write(agentClassBytes);
                jos.closeEntry();
            }

            tempJar = Files.createTempFile("jing_zero_tbb_agent_", ".jar");
            Files.write(tempJar, baos.toByteArray());

            String pid = String.valueOf(ProcessHandle.current().pid());
            Class<?> vmClass = Class.forName("com.sun.tools.attach.VirtualMachine");
            Object vm = vmClass.getMethod("attach", String.class).invoke(null, pid);
            try {
                vmClass.getMethod("loadAgent", String.class).invoke(vm, tempJar.toAbsolutePath().toString());
            } finally {
                vmClass.getMethod("detach").invoke(vm);
            }

            Object propVal = System.getProperties().remove("jing_zero.jvm.instrumentation");
            if (propVal instanceof Instrumentation inst) {
                instrumentation = inst;
                return inst;
            }
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[JvmNativeTbbHook] Self-attach instrumentation failed", t);
        } finally {
            if (tempJar != null) {
                try {
                    Files.deleteIfExists(tempJar);
                } catch (Throwable ignored) {}
            }
        }
        return instrumentation;
    }

    // =========================================================================
    // Bytecode Generation & Transformation (JDK 25 Class-File API)
    // =========================================================================

    private static byte[] buildBridgeClassBytes() {
        ClassDesc cdMethodHandle = ClassDesc.of("java.lang.invoke.MethodHandle");
        ClassDesc cdMutableCallSite = ClassDesc.of("java.lang.invoke.MutableCallSite");
        ClassDesc cdMethodType = ClassDesc.of("java.lang.invoke.MethodType");
        ClassDesc cdClassLoader = ClassDesc.of("java.lang.ClassLoader");

        MethodTypeDesc mtdObjLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_Object, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdObjLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_Object, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdObjLongToVoid = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToBool = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long);

        // static final fields enable HotSpot C2 constant-folding and direct inlining of MutableCallSite dynamicInvokers
        int finalStaticFlags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL;
        int methodFlags = ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC;

        String[][] slotSpecs = {
                {"ALLOC", "(Ljava/lang/Object;J)J"},
                {"CALLOC", "(Ljava/lang/Object;J)J"},
                {"CALLOC_RAW", "(J)J"},
                {"REALLOC", "(Ljava/lang/Object;JJ)J"},
                {"FREE", "(Ljava/lang/Object;J)V"},
                {"LWJGL_MALLOC", "(J)J"},
                {"LWJGL_CALLOC", "(JJ)J"},
                {"LWJGL_REALLOC", "(JJ)J"},
                {"LWJGL_FREE", "(J)Z"},
                {"LWJGL_ALIGNED_ALLOC", "(JJ)J"},
                {"LWJGL_ALIGNED_FREE", "(J)Z"},
                {"LWJGL_MSIZE", "(J)J"}
        };

        return ClassFile.of().build(CD_BRIDGE, clb -> {
            clb.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL | ClassFile.ACC_SUPER);

            for (String[] spec : slotSpecs) {
                clb.withField("CS_" + spec[0], cdMutableCallSite, finalStaticFlags);
                clb.withField("MH_" + spec[0], cdMethodHandle, finalStaticFlags);
            }

            // Initialize static final MutableCallSites and their constant-foldable dynamicInvokers in <clinit>
            clb.withMethodBody("<clinit>", MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_STATIC, cob -> {
                MethodTypeDesc mtdFromDesc = MethodTypeDesc.of(cdMethodType, ConstantDescs.CD_String, cdClassLoader);
                MethodTypeDesc mtdSiteInit = MethodTypeDesc.of(ConstantDescs.CD_void, cdMethodType);
                MethodTypeDesc mtdDynInv = MethodTypeDesc.of(cdMethodHandle);
                for (String[] spec : slotSpecs) {
                    cob.new_(cdMutableCallSite);
                    cob.dup();
                    cob.ldc(spec[1]);
                    cob.aconst_null();
                    cob.invokestatic(cdMethodType, "fromMethodDescriptorString", mtdFromDesc);
                    cob.invokespecial(cdMutableCallSite, "<init>", mtdSiteInit);
                    cob.dup();
                    cob.putstatic(CD_BRIDGE, "CS_" + spec[0], cdMutableCallSite);
                    cob.invokevirtual(cdMutableCallSite, "dynamicInvoker", mtdDynInv);
                    cob.putstatic(CD_BRIDGE, "MH_" + spec[0], cdMethodHandle);
                }
                cob.return_();
            });

            clb.withMethodBody("allocate", mtdObjLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_ALLOC", cdMethodHandle);
                cob.aload(0);
                cob.lload(1);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdObjLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("calloc", mtdObjLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_CALLOC", cdMethodHandle);
                cob.aload(0);
                cob.lload(1);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdObjLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("callocRaw", mtdLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_CALLOC_RAW", cdMethodHandle);
                cob.lload(0);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("reallocate", mtdObjLongLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_REALLOC", cdMethodHandle);
                cob.aload(0);
                cob.lload(1);
                cob.lload(3);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdObjLongLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("free", mtdObjLongToVoid, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_FREE", cdMethodHandle);
                cob.aload(0);
                cob.lload(1);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdObjLongToVoid);
                cob.return_();
            });

            clb.withMethodBody("lwjglMalloc", mtdLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_MALLOC", cdMethodHandle);
                cob.lload(0);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("lwjglCalloc", mtdLongLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_CALLOC", cdMethodHandle);
                cob.lload(0);
                cob.lload(2);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("lwjglRealloc", mtdLongLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_REALLOC", cdMethodHandle);
                cob.lload(0);
                cob.lload(2);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("lwjglFree", mtdLongToBool, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_FREE", cdMethodHandle);
                cob.lload(0);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongToBool);
                cob.ireturn();
            });

            clb.withMethodBody("lwjglAlignedAlloc", mtdLongLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_ALIGNED_ALLOC", cdMethodHandle);
                cob.lload(0);
                cob.lload(2);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongLongToLong);
                cob.lreturn();
            });

            clb.withMethodBody("lwjglAlignedFree", mtdLongToBool, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_ALIGNED_FREE", cdMethodHandle);
                cob.lload(0);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongToBool);
                cob.ireturn();
            });

            clb.withMethodBody("lwjglMsize", mtdLongToLong, methodFlags, cob -> {
                cob.getstatic(CD_BRIDGE, "MH_LWJGL_MSIZE", cdMethodHandle);
                cob.lload(0);
                cob.invokevirtual(cdMethodHandle, "invokeExact", mtdLongToLong);
                cob.lreturn();
            });
        });
    }

    private static byte[] transformUnsafeBytecode(byte[] originalBytes) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        MethodTypeDesc mtdAlloc = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_Object, ConstantDescs.CD_long);
        MethodTypeDesc mtdRealloc = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_Object, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdFree = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ConstantDescs.CD_long);

        CodeTransform codeTransform = (builder, element) -> {
            if (element instanceof InvokeInstruction inv
                    && inv.opcode() == Opcode.INVOKEVIRTUAL
                    && inv.owner().asInternalName().equals(UNSAFE_INTERNAL_NAME)) {
                String name = inv.name().stringValue();
                if (name.equals("allocateMemory0")) {
                    builder.invokestatic(CD_BRIDGE, "allocate", mtdAlloc);
                    return;
                } else if (name.equals("reallocateMemory0")) {
                    builder.invokestatic(CD_BRIDGE, "reallocate", mtdRealloc);
                    return;
                } else if (name.equals("freeMemory0")) {
                    builder.invokestatic(CD_BRIDGE, "free", mtdFree);
                    return;
                }
            }
            builder.with(element);
        };

        ClassTransform classTransform = ClassTransform.transformingMethodBodies(
                mm -> {
                    String mName = mm.methodName().stringValue();
                    return mName.equals("allocateMemory") || mName.equals("reallocateMemory") || mName.equals("freeMemory");
                },
                codeTransform
        );

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code jdk.internal.foreign.SegmentFactories} so that:
     * <ul>
     *   <li>{@code allocateMemoryWrapper(long)} calls {@code TbbNioBridge.calloc(unsafe, size)} ({@code scalable_calloc})</li>
     *   <li>{@code initNativeMemory(long, long)} becomes a single {@code return} instruction, eliminating OpenJDK 25's
     *       scalar 8-byte loop on every {@code Arena} allocation!</li>
     * </ul>
     */
    private static byte[] transformSegmentFactoriesBytecode(byte[] originalBytes) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);
        MethodTypeDesc mtdCalloc = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_Object, ConstantDescs.CD_long);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                if (mName.equals("initNativeMemory") && mm.methodType().stringValue().equals("(JJ)V")) {
                    classBuilder.transformMethod(mm, MethodTransform.transformingCode((cob, coe) -> {
                        // Replace entire scalar zeroing loop with a single return (memory is already zeroed by scalable_calloc)
                    }).andThen(MethodTransform.endHandler(mb -> mb.withCode(cob -> cob.return_()))));
                    return;
                }
                if (mName.equals("allocateMemoryWrapper")) {
                    classBuilder.transformMethod(mm, MethodTransform.transformingCode((cob, coe) -> {
                        if (coe instanceof InvokeInstruction inv
                                && inv.opcode() == Opcode.INVOKEVIRTUAL
                                && inv.owner().asInternalName().equals(UNSAFE_INTERNAL_NAME)
                                && inv.name().stringValue().equals("allocateMemory")) {
                            cob.invokestatic(CD_BRIDGE, "calloc", mtdCalloc);
                            return;
                        }
                        cob.with(coe);
                    }));
                    return;
                }
            }
            classBuilder.with(classElement);
        };

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code java.nio.DirectByteBuffer.<init>(int)} so that {@code UNSAFE.allocateMemory(size)}
     * calls {@code TbbNioBridge.calloc(unsafe, size)} and skips the redundant {@code UNSAFE.setMemory(base, size, 0)}.
     */
    private static byte[] transformDirectByteBufferBytecode(byte[] originalBytes) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);
        MethodTypeDesc mtdCalloc = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_Object, ConstantDescs.CD_long);

        CodeTransform codeTransform = (cob, coe) -> {
            if (coe instanceof InvokeInstruction inv
                    && inv.opcode() == Opcode.INVOKEVIRTUAL
                    && inv.owner().asInternalName().equals(UNSAFE_INTERNAL_NAME)) {
                String name = inv.name().stringValue();
                if (name.equals("allocateMemory") && inv.type().stringValue().equals("(J)J")) {
                    cob.invokestatic(CD_BRIDGE, "calloc", mtdCalloc);
                    return;
                } else if (name.equals("setMemory") && inv.type().stringValue().equals("(JJB)V")) {
                    // Pop (Unsafe receiver, long address, long size, byte 0) -> 1 + 2 + 2 + 1 = 6 slots
                    cob.pop();
                    cob.pop2();
                    cob.pop2();
                    cob.pop();
                    return;
                }
            }
            cob.with(coe);
        };

        ClassTransform classTransform = ClassTransform.transformingMethodBodies(
                mm -> mm.methodName().stringValue().equals("<init>") && mm.methodType().stringValue().equals("(I)V"),
                codeTransform
        );

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code org/lwjgl/system/MemoryUtil} at bytecode level (zero {@code org.lwjgl} imports)
     * so all 6 core native allocation entrypoints route directly to {@code java.nio.TbbNioBridge}.
     */
    private static byte[] transformLwjglMemoryUtilBytecode(byte[] originalBytes) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        MethodTypeDesc mtdLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToBool = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                String mDesc = mm.methodType().stringValue();
                switch (mName) {
                    case "nmemAlloc" -> {
                        if (mDesc.equals("(J)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), mm.flags().flagsMask(), cob -> {
                                cob.lload(0);
                                cob.invokestatic(CD_BRIDGE, "lwjglMalloc", mtdLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "nmemCalloc" -> {
                        if (mDesc.equals("(JJ)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), mm.flags().flagsMask(), cob -> {
                                cob.lload(0);
                                cob.lload(2);
                                cob.invokestatic(CD_BRIDGE, "lwjglCalloc", mtdLongLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "nmemRealloc" -> {
                        if (mDesc.equals("(JJ)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), mm.flags().flagsMask(), cob -> {
                                cob.lload(0);
                                cob.lload(2);
                                cob.invokestatic(CD_BRIDGE, "lwjglRealloc", mtdLongLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "nmemAlignedAlloc" -> {
                        if (mDesc.equals("(JJ)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), mm.flags().flagsMask(), cob -> {
                                cob.lload(0);
                                cob.lload(2);
                                cob.invokestatic(CD_BRIDGE, "lwjglAlignedAlloc", mtdLongLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "nmemFree", "nmemAlignedFree" -> {
                        if (mDesc.equals("(J)V")) {
                            String bridgeMethod = mName.equals("nmemFree") ? "lwjglFree" : "lwjglAlignedFree";
                            classBuilder.transformMethod(mm, MethodTransform.transformingCode(new CodeTransform() {
                                private boolean injected = false;

                                @Override
                                public void accept(java.lang.classfile.CodeBuilder cob, java.lang.classfile.CodeElement coe) {
                                    if (!injected) {
                                        injected = true;
                                        Label fallback = cob.newLabel();
                                        cob.lload(0);
                                        cob.invokestatic(CD_BRIDGE, bridgeMethod, mtdLongToBool);
                                        cob.ifeq(fallback);
                                        cob.return_();
                                        cob.labelBinding(fallback);
                                    }
                                    cob.with(coe);
                                }
                            }));
                            return;
                        }
                    }
                }
            }
            classBuilder.with(classElement);
        };

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code org/lwjgl/system/jemalloc/JEmallocAllocator} so that all 12 {@code MemoryAllocator}
     * methods route to {@code tbbmalloc}, and if the class has not been initialized yet, suppresses loading
     * {@code jemalloc.dll} in {@code <clinit>}.
     */
    private static byte[] transformLwjglJEmallocAllocatorBytecode(byte[] originalBytes, boolean alreadyLoaded) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        MethodTypeDesc mtdLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToBool = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                int flags = mm.flags().flagsMask();
                switch (mName) {
                    case "<clinit>" -> {
                        if (!alreadyLoaded) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> cob.return_());
                            return;
                        }
                    }
                    case "getMalloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.loadConstant(FN_TRACKED_MALLOC);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "getCalloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.loadConstant(FN_TRACKED_CALLOC);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "getRealloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.loadConstant(FN_TRACKED_REALLOC);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "getFree" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.loadConstant(FN_TRACKED_FREE);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "getAlignedAlloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.loadConstant(FN_TRACKED_ALIGNED_ALLOC);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "getAlignedFree" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.loadConstant(FN_TRACKED_ALIGNED_FREE);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "malloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.lload(1);
                            cob.invokestatic(CD_BRIDGE, "lwjglMalloc", mtdLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "calloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.lload(1);
                            cob.lload(3);
                            cob.invokestatic(CD_BRIDGE, "lwjglCalloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "realloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.lload(1);
                            cob.lload(3);
                            cob.invokestatic(CD_BRIDGE, "lwjglRealloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "aligned_alloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                            cob.lload(1);
                            cob.lload(3);
                            cob.invokestatic(CD_BRIDGE, "lwjglAlignedAlloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "free", "aligned_free" -> {
                        String bridgeMethod = mName.equals("free") ? "lwjglFree" : "lwjglAlignedFree";
                        if (!alreadyLoaded) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> {
                                cob.lload(1);
                                cob.invokestatic(CD_BRIDGE, bridgeMethod, mtdLongToBool);
                                cob.pop();
                                cob.return_();
                            });
                        } else {
                            classBuilder.transformMethod(mm, MethodTransform.transformingCode(new CodeTransform() {
                                private boolean injected = false;

                                @Override
                                public void accept(java.lang.classfile.CodeBuilder cob, java.lang.classfile.CodeElement coe) {
                                    if (!injected) {
                                        injected = true;
                                        Label fallback = cob.newLabel();
                                        cob.lload(1);
                                        cob.invokestatic(CD_BRIDGE, bridgeMethod, mtdLongToBool);
                                        cob.ifeq(fallback);
                                        cob.return_();
                                        cob.labelBinding(fallback);
                                    }
                                    cob.with(coe);
                                }
                            }));
                        }
                        return;
                    }
                }
            }
            classBuilder.with(classElement);
        };

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code org/lwjgl/system/libc/LibCStdlib} so direct libc malloc/calloc/realloc/free/aligned_alloc
     * calls bypass OS libc heap and route directly to Intel oneTBB {@code tbbmalloc}.
     */
    private static byte[] transformLwjglLibCStdlibBytecode(byte[] originalBytes, boolean alreadyLoaded) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        MethodTypeDesc mtdLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToBool = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                String mDesc = mm.methodType().stringValue();
                int rawFlags = mm.flags().flagsMask();
                if (alreadyLoaded && (rawFlags & ClassFile.ACC_NATIVE) != 0) {
                    // JVMTI forbids stripping ACC_NATIVE during retransformClasses on already-loaded classes
                    classBuilder.with(classElement);
                    return;
                }
                int cleanFlags = rawFlags & ~ClassFile.ACC_NATIVE;
                switch (mName) {
                    case "nmalloc" -> {
                        if (mDesc.equals("(J)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                cob.lload(0);
                                cob.invokestatic(CD_BRIDGE, "lwjglMalloc", mtdLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "ncalloc" -> {
                        if (mDesc.equals("(JJ)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                cob.lload(0);
                                cob.lload(2);
                                cob.invokestatic(CD_BRIDGE, "lwjglCalloc", mtdLongLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "nrealloc" -> {
                        if (mDesc.equals("(JJ)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                cob.lload(0);
                                cob.lload(2);
                                cob.invokestatic(CD_BRIDGE, "lwjglRealloc", mtdLongLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "naligned_alloc" -> {
                        if (mDesc.equals("(JJ)J")) {
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                cob.lload(0);
                                cob.lload(2);
                                cob.invokestatic(CD_BRIDGE, "lwjglAlignedAlloc", mtdLongLongToLong);
                                cob.lreturn();
                            });
                            return;
                        }
                    }
                    case "nfree", "naligned_free" -> {
                        if (mDesc.equals("(J)V")) {
                            String bridgeMethod = mName.equals("nfree") ? "lwjglFree" : "lwjglAlignedFree";
                            if (!alreadyLoaded && (mm.flags().flagsMask() & ClassFile.ACC_NATIVE) == 0) {
                                classBuilder.transformMethod(mm, MethodTransform.transformingCode(new CodeTransform() {
                                    private boolean injected = false;

                                    @Override
                                    public void accept(java.lang.classfile.CodeBuilder cob, java.lang.classfile.CodeElement coe) {
                                        if (!injected) {
                                            injected = true;
                                            Label fallback = cob.newLabel();
                                            cob.lload(0);
                                            cob.invokestatic(CD_BRIDGE, bridgeMethod, mtdLongToBool);
                                            cob.ifeq(fallback);
                                            cob.return_();
                                            cob.labelBinding(fallback);
                                        }
                                        cob.with(coe);
                                    }
                                }));
                                return;
                            } else if ((mm.flags().flagsMask() & ClassFile.ACC_NATIVE) != 0) {
                                classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                    cob.lload(0);
                                    cob.invokestatic(CD_BRIDGE, bridgeMethod, mtdLongToBool);
                                    cob.pop();
                                    cob.return_();
                                });
                                return;
                            }
                        }
                    }
                }
            }
            classBuilder.with(classElement);
        };
        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms any class in {@code org/lwjgl/system/jemalloc/*} so that {@code <clinit>} does not
     * attempt native library loading, and any native callback/allocator method is cleanly neutralized.
     */
    private static byte[] transformLwjglGenericJEmallocClassBytecode(byte[] originalBytes) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                int flags = mm.flags().flagsMask();
                if (mName.equals("<clinit>")) {
                    classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> cob.return_());
                    return;
                }
                if ((flags & ClassFile.ACC_NATIVE) != 0) {
                    int cleanFlags = flags & ~ClassFile.ACC_NATIVE;
                    String retType = mm.methodTypeSymbol().returnType().descriptorString();
                    classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                        switch (retType) {
                            case "V" -> cob.return_();
                            case "J" -> { cob.lconst_0(); cob.lreturn(); }
                            case "I", "Z", "B", "C", "S" -> { cob.iconst_0(); cob.ireturn(); }
                            case "F" -> { cob.fconst_0(); cob.freturn(); }
                            case "D" -> { cob.dconst_0(); cob.dreturn(); }
                            default -> { cob.aconst_null(); cob.areturn(); }
                        }
                    });
                    return;
                }
            }
            classBuilder.with(classElement);
        };

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code org/lwjgl/stb/LibSTB.<clinit>} so that {@code setupMalloc} receives our 6 tracked
     * {@code tbbmalloc} function pointers instead of {@code jemalloc}.
     */
    private static byte[] transformLwjglLibStbBytecode(byte[] originalBytes) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        CodeTransform codeTransform = (cob, coe) -> {
            if (coe instanceof InvokeInstruction inv
                    && inv.opcode() == Opcode.INVOKEINTERFACE
                    && inv.owner().asInternalName().equals("org/lwjgl/system/MemoryUtil$MemoryAllocator")) {
                switch (inv.name().stringValue()) {
                    case "getMalloc" -> {
                        cob.pop();
                        cob.loadConstant(FN_TRACKED_MALLOC);
                        return;
                    }
                    case "getCalloc" -> {
                        cob.pop();
                        cob.loadConstant(FN_TRACKED_CALLOC);
                        return;
                    }
                    case "getRealloc" -> {
                        cob.pop();
                        cob.loadConstant(FN_TRACKED_REALLOC);
                        return;
                    }
                    case "getFree" -> {
                        cob.pop();
                        cob.loadConstant(FN_TRACKED_FREE);
                        return;
                    }
                    case "getAlignedAlloc" -> {
                        cob.pop();
                        cob.loadConstant(FN_TRACKED_ALIGNED_ALLOC);
                        return;
                    }
                    case "getAlignedFree" -> {
                        cob.pop();
                        cob.loadConstant(FN_TRACKED_ALIGNED_FREE);
                        return;
                    }
                }
            }
            cob.with(coe);
        };

        ClassTransform classTransform = ClassTransform.transformingMethodBodies(
                mm -> mm.methodName().stringValue().equals("<clinit>"),
                codeTransform
        );

        return cf.transformClass(model, classTransform);
    }

    /**
     * Transforms {@code org/lwjgl/system/rpmalloc/RPmalloc} so all rpmalloc calls route directly to {@code tbbmalloc}.
     */
    private static byte[] transformLwjglRPmallocBytecode(byte[] originalBytes, boolean alreadyLoaded) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(originalBytes);

        MethodTypeDesc mtdLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongLongToLong = MethodTypeDesc.of(ConstantDescs.CD_long, ConstantDescs.CD_long, ConstantDescs.CD_long);
        MethodTypeDesc mtdLongToBool = MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long);

        ClassTransform classTransform = (classBuilder, classElement) -> {
            if (classElement instanceof java.lang.classfile.MethodModel mm) {
                String mName = mm.methodName().stringValue();
                int flags = mm.flags().flagsMask();
                if (mName.equals("<clinit>") && !alreadyLoaded) {
                    classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), flags, cob -> cob.return_());
                    return;
                }
                if (alreadyLoaded && (flags & ClassFile.ACC_NATIVE) != 0) {
                    // JVMTI forbids stripping ACC_NATIVE during retransformClasses on already-loaded classes
                    classBuilder.with(classElement);
                    return;
                }
                int cleanFlags = flags & ~ClassFile.ACC_NATIVE;
                switch (mName) {
                    case "nrpmalloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.invokestatic(CD_BRIDGE, "lwjglMalloc", mtdLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nrpcalloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lload(2);
                            cob.invokestatic(CD_BRIDGE, "lwjglCalloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nrprealloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lload(2);
                            cob.invokestatic(CD_BRIDGE, "lwjglRealloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nrpaligned_alloc" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.lload(2);
                            cob.invokestatic(CD_BRIDGE, "lwjglAlignedAlloc", mtdLongLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    case "nrpfree" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.invokestatic(CD_BRIDGE, "lwjglFree", mtdLongToBool);
                            cob.pop();
                            cob.return_();
                        });
                        return;
                    }
                    case "nrpmalloc_usable_size" -> {
                        classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                            cob.lload(0);
                            cob.invokestatic(CD_BRIDGE, "lwjglMsize", mtdLongToLong);
                            cob.lreturn();
                        });
                        return;
                    }
                    default -> {
                        if ((flags & ClassFile.ACC_NATIVE) != 0) {
                            String retType = mm.methodTypeSymbol().returnType().descriptorString();
                            classBuilder.withMethodBody(mName, mm.methodTypeSymbol(), cleanFlags, cob -> {
                                switch (retType) {
                                    case "V" -> cob.return_();
                                    case "J" -> {
                                        cob.lconst_0();
                                        cob.lreturn();
                                    }
                                    case "I", "Z", "B", "C", "S" -> {
                                        cob.iconst_0();
                                        cob.ireturn();
                                    }
                                    case "F" -> {
                                        cob.fconst_0();
                                        cob.freturn();
                                    }
                                    case "D" -> {
                                        cob.dconst_0();
                                        cob.dreturn();
                                    }
                                    default -> {
                                        cob.aconst_null();
                                        cob.areturn();
                                    }
                                }
                            });
                            return;
                        }
                    }
                }
            }
            classBuilder.with(classElement);
        };
        return cf.transformClass(model, classTransform);
    }

    private static final class PointerStripe {
        private long[] keys;
        private int mask;
        private int size;
        private int tombstones;
        private int resizeThreshold;

        PointerStripe(int initialCapacity) {
            int cap = Integer.highestOneBit(initialCapacity - 1) << 1;
            if (cap < 64) cap = 64;
            this.keys = new long[cap];
            this.mask = cap - 1;
            this.tombstones = 0;
            this.resizeThreshold = (cap * 3) >>> 2;
        }

        synchronized void add(long ptr, int kind) {
            long base = ptr & ADDR_MASK;
            if (base == 0L) return;
            long tagged = base | (kind & KIND_MASK);
            // Rehash/compact when live entries + tombstones reach load threshold so table NEVER fills with -1L tombstones!
            if (size + tombstones >= resizeThreshold) {
                int nextCap = (size >= (resizeThreshold >>> 1)) ? (keys.length << 1) : keys.length;
                rehash(nextCap);
            }
            long[] tab = keys;
            int m = mask;
            int idx = mixHash(base) & m;
            int firstTombstone = -1;
            while (true) {
                long cur = tab[idx];
                if (cur == 0L) {
                    if (firstTombstone != -1) {
                        tab[firstTombstone] = tagged;
                        tombstones--;
                    } else {
                        tab[idx] = tagged;
                    }
                    size++;
                    return;
                }
                if (cur == -1L) {
                    if (firstTombstone == -1) {
                        firstTombstone = idx;
                    }
                } else if ((cur & ADDR_MASK) == base) {
                    tab[idx] = tagged;
                    return;
                }
                idx = (idx + 1) & m;
            }
        }

        synchronized int removeAndGetKind(long ptr) {
            long base = ptr & ADDR_MASK;
            if (base == 0L) return -1;
            long[] tab = keys;
            int m = mask;
            int idx = mixHash(base) & m;
            while (true) {
                long cur = tab[idx];
                if (cur == 0L) {
                    return -1;
                }
                if (cur != -1L && (cur & ADDR_MASK) == base) {
                    tab[idx] = -1L;
                    size--;
                    tombstones++;
                    if (tombstones > (tab.length >>> 1)) {
                        rehash(tab.length);
                    }
                    return (int) (cur & KIND_MASK);
                }
                idx = (idx + 1) & m;
            }
        }

        synchronized boolean contains(long ptr) {
            long base = ptr & ADDR_MASK;
            if (base == 0L) return false;
            long[] tab = keys;
            int m = mask;
            int idx = mixHash(base) & m;
            while (true) {
                long cur = tab[idx];
                if (cur == 0L) {
                    return false;
                }
                if (cur != -1L && (cur & ADDR_MASK) == base) {
                    return true;
                }
                idx = (idx + 1) & m;
            }
        }

        private void rehash(int newCap) {
            long[] oldTab = keys;
            long[] newTab = new long[newCap];
            int newMask = newCap - 1;
            int count = 0;
            for (long k : oldTab) {
                if (k != 0L && k != -1L) {
                    int idx = mixHash(k & ADDR_MASK) & newMask;
                    while (newTab[idx] != 0L) {
                        idx = (idx + 1) & newMask;
                    }
                    newTab[idx] = k;
                    count++;
                }
            }
            this.keys = newTab;
            this.mask = newMask;
            this.size = count;
            this.tombstones = 0;
            this.resizeThreshold = (newCap * 3) >>> 2;
        }
    }

    private JvmNativeTbbHook() {}
}
