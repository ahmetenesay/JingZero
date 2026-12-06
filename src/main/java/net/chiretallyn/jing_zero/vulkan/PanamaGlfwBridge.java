package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.glfw.GlfwLoader;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.*;
import org.lwjgl.system.MemoryUtil;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Drop-in cross-platform Panama FFM bridge for all {@code org.lwjgl.glfw.GLFW}
 * and {@code org.lwjgl.glfw.Callbacks} calls made by {@code com.mojang.*} and
 * {@code net.minecraft.*}.
 *
 * <p>Routed via {@link net.chiretallyn.jing_zero.memory.LwjglZeroGuard} so that
 * neither JingZero nor Minecraft/Blaze3D ever invokes {@code org.lwjgl.glfw.GLFW}
 * JNI or loads {@code lwjgl_glfw}.
 */
public final class PanamaGlfwBridge {

    private static final LongAdder PANAMA_CALL_COUNT = new LongAdder();
    private static final Linker LINKER = Linker.nativeLinker();
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();
    private static final Arena GLOBAL_ARENA = Arena.ofAuto();
    private static final Map<Long, Arena> WINDOW_CALLBACK_ARENAS = new ConcurrentHashMap<>();
    private static final Set<String> SUPPORTED_SIGNATURES = ConcurrentHashMap.newKeySet();

    private static final ThreadLocal<MemorySegment> SCRATCH_16 = ThreadLocal.withInitial(
            () -> Arena.ofAuto().allocate(16, 8)
    );

    static {
        for (Method m : PanamaGlfwBridge.class.getDeclaredMethods()) {
            if (java.lang.reflect.Modifier.isPublic(m.getModifiers())
                    && java.lang.reflect.Modifier.isStatic(m.getModifiers())) {
                SUPPORTED_SIGNATURES.add(m.getName() + MethodType.methodType(m.getReturnType(), m.getParameterTypes()).descriptorString());
            }
        }
    }

    private PanamaGlfwBridge() {
    }

    public static boolean supports(String name, String descriptor) {
        return SUPPORTED_SIGNATURES.contains(name + descriptor);
    }

    public static long getCallCount() {
        return PANAMA_CALL_COUNT.sum();
    }

    private static void ensureGlfw() {
        PANAMA_CALL_COUNT.increment();
        GlfwLoader.ensureLoaded();
    }

    private static MemorySegment ptr(long address) {
        return address == 0L ? MemorySegment.NULL : MemorySegment.ofAddress(address);
    }

    private static String readCString(MemorySegment seg) {
        if (seg == null || seg.address() == 0L) {
            return null;
        }
        return seg.reinterpret(4096L).getString(0L);
    }

    private static Arena arenaForWindow(long window) {
        if (window == 0L) {
            return GLOBAL_ARENA;
        }
        return WINDOW_CALLBACK_ARENAS.computeIfAbsent(window, k -> Arena.ofShared());
    }

    private static <T> MemorySegment upcall(Arena arena, Class<T> iface, T target, String methodName, MethodType mt, FunctionDescriptor fd) {
        if (target == null) {
            return MemorySegment.NULL;
        }
        try {
            MethodHandle mh = LOOKUP.findVirtual(iface, methodName, mt).bindTo(target);
            return LINKER.upcallStub(mh, fd, arena);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to bind GLFW Panama upcall: " + iface.getSimpleName() + "." + methodName, t);
        }
    }

    public static boolean glfwInit() {
        ensureGlfw();
        return GLFW.glfwInit() != 0;
    }

    // -------------------------------------------------------------------------
    // Lifecycle, Error & Version
    // -------------------------------------------------------------------------

    public static void glfwTerminate() {
        ensureGlfw();
        GLFW.glfwTerminate();
    }

    public static String glfwGetVersionString() {
        ensureGlfw();
        return readCString(GLFW.glfwGetVersionString());
    }

    public static int glfwGetError(PointerBuffer description) {
        ensureGlfw();
        if (description == null) {
            return GLFW.glfwGetError(MemorySegment.NULL);
        }
        MemorySegment scratch = SCRATCH_16.get();
        scratch.set(ValueLayout.JAVA_LONG, 0L, 0L);
        int err = GLFW.glfwGetError(scratch);
        if (description.remaining() > 0) {
            description.put(description.position(), scratch.get(ValueLayout.JAVA_LONG, 0L));
        }
        return err;
    }

    public static GLFWErrorCallback glfwSetErrorCallback(GLFWErrorCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                GLOBAL_ARENA,
                GLFWErrorCallbackI.class,
                cbfun,
                "invoke",
                MethodType.methodType(void.class, int.class, long.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG)
        );
        GLFW.glfwSetErrorCallback(stub);
        return null;
    }

    public static void glfwDefaultWindowHints() {
        ensureGlfw();
        GLFW.glfwDefaultWindowHints();
    }

    // -------------------------------------------------------------------------
    // Window Hints, Creation, Destruction & Context (No-op GL context in Vulkan)
    // -------------------------------------------------------------------------

    public static void glfwWindowHint(int hint, int value) {
        ensureGlfw();
        if (hint == GLFW.GLFW_CLIENT_API()) {
            value = GLFW.GLFW_NO_API();
        }
        GLFW.glfwWindowHint(hint, value);
    }

    public static long glfwCreateWindow(int width, int height, CharSequence title, long monitor, long share) {
        ensureGlfw();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cTitle = title == null ? MemorySegment.NULL : arena.allocateFrom(title.toString());
            return GLFW.glfwCreateWindow(width, height, cTitle, ptr(monitor), ptr(share)).address();
        }
    }

    public static void glfwDestroyWindow(long window) {
        ensureGlfw();
        if (window != 0L) {
            GLFW.glfwDestroyWindow(ptr(window));
            Arena a = WINDOW_CALLBACK_ARENAS.remove(window);
            if (a != null) {
                try {
                    a.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void glfwMakeContextCurrent(long window) {
        PANAMA_CALL_COUNT.increment();
        // Vulkan backend: no OpenGL context binding.
    }

    public static long glfwGetCurrentContext() {
        PANAMA_CALL_COUNT.increment();
        return 0L;
    }

    public static void glfwSwapBuffers(long window) {
        PANAMA_CALL_COUNT.increment();
        // Vulkan backend: presentation is handled by VulkanSwapchain.
    }

    public static void glfwSwapInterval(int interval) {
        PANAMA_CALL_COUNT.increment();
        // Vulkan backend: VSync / present mode is managed by VulkanSwapchain.
    }

    public static void glfwPollEvents() {
        ensureGlfw();
        GLFW.glfwPollEvents();
    }

    public static void glfwWaitEvents() {
        ensureGlfw();
        GLFW.glfwWaitEvents();
    }

    public static void glfwWaitEventsTimeout(double timeout) {
        ensureGlfw();
        GLFW.glfwWaitEventsTimeout(timeout);
    }

    public static long glfwGetWindowMonitor(long window) {
        ensureGlfw();
        return window == 0L ? 0L : GLFW.glfwGetWindowMonitor(ptr(window)).address();
    }

    public static boolean glfwWindowShouldClose(long window) {
        ensureGlfw();
        return window != 0L && GLFW.glfwWindowShouldClose(ptr(window)) != 0;
    }

    public static void glfwSetWindowShouldClose(long window, boolean value) {
        ensureGlfw();
        if (window != 0L) {
            GLFW.glfwSetWindowShouldClose(ptr(window), value ? 1 : 0);
        }
    }

    public static void glfwSetWindowTitle(long window, CharSequence title) {
        ensureGlfw();
        if (window == 0L) return;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cTitle = title == null ? MemorySegment.NULL : arena.allocateFrom(title.toString());
            GLFW.glfwSetWindowTitle(ptr(window), cTitle);
        }
    }

    public static void glfwSetWindowIcon(long window, GLFWImage.Buffer images) {
        ensureGlfw();
        if (window == 0L) return;
        if (images == null || images.remaining() <= 0) {
            GLFW.glfwSetWindowIcon(ptr(window), 0, MemorySegment.NULL);
            return;
        }
        GLFW.glfwSetWindowIcon(ptr(window), images.remaining(), ptr(images.address()));
    }

    public static void glfwGetWindowPos(long window, int[] xpos, int[] ypos) {
        ensureGlfw();
        if (window == 0L) return;
        MemorySegment s = SCRATCH_16.get();
        GLFW.glfwGetWindowPos(ptr(window), s, s.asSlice(4));
        if (xpos != null && xpos.length > 0) xpos[0] = s.get(ValueLayout.JAVA_INT, 0L);
        if (ypos != null && ypos.length > 0) ypos[0] = s.get(ValueLayout.JAVA_INT, 4L);
    }

    public static void glfwSetWindowPos(long window, int xpos, int ypos) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetWindowPos(ptr(window), xpos, ypos);
    }

    public static void glfwGetWindowSize(long window, int[] width, int[] height) {
        ensureGlfw();
        if (window == 0L) return;
        MemorySegment s = SCRATCH_16.get();
        GLFW.glfwGetWindowSize(ptr(window), s, s.asSlice(4));
        if (width != null && width.length > 0) width[0] = s.get(ValueLayout.JAVA_INT, 0L);
        if (height != null && height.length > 0) height[0] = s.get(ValueLayout.JAVA_INT, 4L);
    }

    public static void glfwSetWindowSize(long window, int width, int height) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetWindowSize(ptr(window), width, height);
    }

    public static void glfwGetFramebufferSize(long window, int[] width, int[] height) {
        ensureGlfw();
        if (window == 0L) return;
        MemorySegment s = SCRATCH_16.get();
        GLFW.glfwGetFramebufferSize(ptr(window), s, s.asSlice(4));
        if (width != null && width.length > 0) width[0] = s.get(ValueLayout.JAVA_INT, 0L);
        if (height != null && height.length > 0) height[0] = s.get(ValueLayout.JAVA_INT, 4L);
    }

    public static void glfwFocusWindow(long window) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwFocusWindow(ptr(window));
    }

    public static void glfwRequestWindowAttention(long window) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwRequestWindowAttention(ptr(window));
    }

    public static void glfwSetWindowMonitor(long window, long monitor, int xpos, int ypos, int width, int height, int refreshRate) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetWindowMonitor(ptr(window), ptr(monitor), xpos, ypos, width, height, refreshRate);
    }

    public static int glfwGetWindowAttrib(long window, int attrib) {
        ensureGlfw();
        return window == 0L ? 0 : GLFW.glfwGetWindowAttrib(ptr(window), attrib);
    }

    public static void glfwSetWindowAttrib(long window, int attrib, int value) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetWindowAttrib(ptr(window), attrib, value);
    }

    public static PointerBuffer glfwGetMonitors() {
        ensureGlfw();
        MemorySegment s = SCRATCH_16.get();
        s.set(ValueLayout.JAVA_INT, 0L, 0);
        MemorySegment list = GLFW.glfwGetMonitors(s);
        int count = s.get(ValueLayout.JAVA_INT, 0L);
        if (list == null || list.address() == 0L || count <= 0) {
            return null;
        }
        return MemoryUtil.memPointerBuffer(list.address(), count);
    }

    // -------------------------------------------------------------------------
    // Monitors & Video Modes
    // -------------------------------------------------------------------------

    public static long glfwGetPrimaryMonitor() {
        ensureGlfw();
        return GLFW.glfwGetPrimaryMonitor().address();
    }

    public static void glfwGetMonitorPos(long monitor, int[] xpos, int[] ypos) {
        ensureGlfw();
        if (monitor == 0L) return;
        MemorySegment s = SCRATCH_16.get();
        GLFW.glfwGetMonitorPos(ptr(monitor), s, s.asSlice(4));
        if (xpos != null && xpos.length > 0) xpos[0] = s.get(ValueLayout.JAVA_INT, 0L);
        if (ypos != null && ypos.length > 0) ypos[0] = s.get(ValueLayout.JAVA_INT, 4L);
    }

    public static void glfwGetMonitorPhysicalSize(long monitor, int[] widthMM, int[] heightMM) {
        ensureGlfw();
        if (monitor == 0L) return;
        MemorySegment s = SCRATCH_16.get();
        GLFW.glfwGetMonitorPhysicalSize(ptr(monitor), s, s.asSlice(4));
        if (widthMM != null && widthMM.length > 0) widthMM[0] = s.get(ValueLayout.JAVA_INT, 0L);
        if (heightMM != null && heightMM.length > 0) heightMM[0] = s.get(ValueLayout.JAVA_INT, 4L);
    }

    public static String glfwGetMonitorName(long monitor) {
        ensureGlfw();
        return monitor == 0L ? null : readCString(GLFW.glfwGetMonitorName(ptr(monitor)));
    }

    public static GLFWVidMode.Buffer glfwGetVideoModes(long monitor) {
        ensureGlfw();
        if (monitor == 0L) return null;
        MemorySegment s = SCRATCH_16.get();
        s.set(ValueLayout.JAVA_INT, 0L, 0);
        MemorySegment modes = GLFW.glfwGetVideoModes(ptr(monitor), s);
        int count = s.get(ValueLayout.JAVA_INT, 0L);
        if (modes == null || modes.address() == 0L || count <= 0) {
            return null;
        }
        return GLFWVidMode.create(modes.address(), count);
    }

    public static GLFWVidMode glfwGetVideoMode(long monitor) {
        ensureGlfw();
        if (monitor == 0L) return null;
        MemorySegment mode = GLFW.glfwGetVideoMode(ptr(monitor));
        if (mode == null || mode.address() == 0L) {
            return null;
        }
        return GLFWVidMode.create(mode.address());
    }

    public static int getVideoModeRefreshRate(long monitor) {
        GLFWVidMode mode = glfwGetVideoMode(monitor);
        return mode == null ? 60 : mode.refreshRate();
    }

    public static int getVideoModeBufferLimit(GLFWVidMode.Buffer buffer) {
        return buffer == null ? 0 : buffer.limit();
    }

    public static void positionVideoModeBuffer(GLFWVidMode.Buffer buffer, int index) {
        if (buffer != null) {
            buffer.position(index);
        }
    }

    public static void closeErrorCallback(GLFWErrorCallback cb) {
        if (cb != null) {
            cb.close();
        }
    }

    public static int glfwGetInputMode(long window, int mode) {
        ensureGlfw();
        return window == 0L ? 0 : GLFW.glfwGetInputMode(ptr(window), mode);
    }

    // -------------------------------------------------------------------------
    // Input, Cursor, Clipboard & Time
    // -------------------------------------------------------------------------

    public static void glfwSetInputMode(long window, int mode, int value) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetInputMode(ptr(window), mode, value);
    }

    public static boolean glfwRawMouseMotionSupported() {
        ensureGlfw();
        return GLFW.glfwRawMouseMotionSupported() != 0;
    }

    public static String glfwGetKeyName(int key, int scancode) {
        ensureGlfw();
        return readCString(GLFW.glfwGetKeyName(key, scancode));
    }

    public static int glfwGetKeyScancode(int key) {
        ensureGlfw();
        return GLFW.glfwGetKeyScancode(key);
    }

    public static int glfwGetKey(long window, int key) {
        ensureGlfw();
        return window == 0L ? 0 : GLFW.glfwGetKey(ptr(window), key);
    }

    public static int glfwGetMouseButton(long window, int button) {
        ensureGlfw();
        return window == 0L ? 0 : GLFW.glfwGetMouseButton(ptr(window), button);
    }

    public static void glfwGetCursorPos(long window, double[] xpos, double[] ypos) {
        ensureGlfw();
        if (window == 0L) return;
        MemorySegment s = SCRATCH_16.get();
        GLFW.glfwGetCursorPos(ptr(window), s, s.asSlice(8));
        if (xpos != null && xpos.length > 0) xpos[0] = s.get(ValueLayout.JAVA_DOUBLE, 0L);
        if (ypos != null && ypos.length > 0) ypos[0] = s.get(ValueLayout.JAVA_DOUBLE, 8L);
    }

    public static void glfwSetCursorPos(long window, double xpos, double ypos) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetCursorPos(ptr(window), xpos, ypos);
    }

    public static long glfwCreateStandardCursor(int shape) {
        ensureGlfw();
        return GLFW.glfwCreateStandardCursor(shape).address();
    }

    public static void glfwDestroyCursor(long cursor) {
        ensureGlfw();
        if (cursor != 0L) GLFW.glfwDestroyCursor(ptr(cursor));
    }

    public static void glfwSetCursor(long window, long cursor) {
        ensureGlfw();
        if (window != 0L) GLFW.glfwSetCursor(ptr(window), ptr(cursor));
    }

    public static void glfwSetClipboardString(long window, CharSequence string) {
        ensureGlfw();
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cStr = string == null ? MemorySegment.NULL : arena.allocateFrom(string.toString());
            GLFW.glfwSetClipboardString(ptr(window), cStr);
        }
    }

    public static void glfwSetClipboardString(long window, java.nio.ByteBuffer string) {
        ensureGlfw();
        if (string == null) {
            GLFW.glfwSetClipboardString(ptr(window), MemorySegment.NULL);
            return;
        }
        int len = string.remaining();
        byte[] bytes = new byte[len];
        int pos = string.position();
        string.get(bytes);
        string.position(pos);
        int nulIdx = 0;
        while (nulIdx < len && bytes[nulIdx] != 0) nulIdx++;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cStr = arena.allocate(nulIdx + 1L);
            MemorySegment.copy(bytes, 0, cStr, ValueLayout.JAVA_BYTE, 0L, nulIdx);
            cStr.set(ValueLayout.JAVA_BYTE, nulIdx, (byte) 0);
            GLFW.glfwSetClipboardString(ptr(window), cStr);
        }
    }

    public static String glfwGetClipboardString(long window) {
        ensureGlfw();
        return readCString(GLFW.glfwGetClipboardString(ptr(window)));
    }

    public static double glfwGetTime() {
        ensureGlfw();
        return GLFW.glfwGetTime();
    }

    public static void glfwSetTime(double time) {
        ensureGlfw();
        GLFW.glfwSetTime(time);
    }

    public static GLFWMonitorCallback glfwSetMonitorCallback(GLFWMonitorCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                GLOBAL_ARENA, GLFWMonitorCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetMonitorCallback(stub);
        return null;
    }

    // -------------------------------------------------------------------------
    // Window / Input / Monitor Callbacks via Panama FFM Upcall Stubs
    // -------------------------------------------------------------------------

    public static GLFWWindowPosCallback glfwSetWindowPosCallback(long window, GLFWWindowPosCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWWindowPosCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetWindowPosCallback(ptr(window), stub);
        return null;
    }

    public static GLFWWindowSizeCallback glfwSetWindowSizeCallback(long window, GLFWWindowSizeCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWWindowSizeCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetWindowSizeCallback(ptr(window), stub);
        return null;
    }

    public static GLFWWindowCloseCallback glfwSetWindowCloseCallback(long window, GLFWWindowCloseCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWWindowCloseCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG)
        );
        GLFW.glfwSetWindowCloseCallback(ptr(window), stub);
        return null;
    }

    public static GLFWWindowFocusCallback glfwSetWindowFocusCallback(long window, GLFWWindowFocusCallbackI cbfun) {
        ensureGlfw();
        WindowBoolCallback adapter = cbfun == null ? null : (w, b) -> cbfun.invoke(w, b != 0);
        MemorySegment stub = upcall(
                arenaForWindow(window), WindowBoolCallback.class, adapter, "invoke",
                MethodType.methodType(void.class, long.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetWindowFocusCallback(ptr(window), stub);
        return null;
    }

    public static GLFWFramebufferSizeCallback glfwSetFramebufferSizeCallback(long window, GLFWFramebufferSizeCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWFramebufferSizeCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetFramebufferSizeCallback(ptr(window), stub);
        return null;
    }

    public static GLFWKeyCallback glfwSetKeyCallback(long window, GLFWKeyCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWKeyCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, int.class, int.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetKeyCallback(ptr(window), stub);
        return null;
    }

    public static GLFWCharCallback glfwSetCharCallback(long window, GLFWCharCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWCharCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetCharCallback(ptr(window), stub);
        return null;
    }

    public static GLFWCharModsCallback glfwSetCharModsCallback(long window, GLFWCharModsCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWCharModsCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetCharModsCallback(ptr(window), stub);
        return null;
    }

    public static GLFWMouseButtonCallback glfwSetMouseButtonCallback(long window, GLFWMouseButtonCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWMouseButtonCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, int.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetMouseButtonCallback(ptr(window), stub);
        return null;
    }

    public static GLFWCursorPosCallback glfwSetCursorPosCallback(long window, GLFWCursorPosCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWCursorPosCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, double.class, double.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE)
        );
        GLFW.glfwSetCursorPosCallback(ptr(window), stub);
        return null;
    }

    public static GLFWCursorEnterCallback glfwSetCursorEnterCallback(long window, GLFWCursorEnterCallbackI cbfun) {
        ensureGlfw();
        WindowBoolCallback adapter = cbfun == null ? null : (w, b) -> cbfun.invoke(w, b != 0);
        MemorySegment stub = upcall(
                arenaForWindow(window), WindowBoolCallback.class, adapter, "invoke",
                MethodType.methodType(void.class, long.class, int.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT)
        );
        GLFW.glfwSetCursorEnterCallback(ptr(window), stub);
        return null;
    }

    public static GLFWScrollCallback glfwSetScrollCallback(long window, GLFWScrollCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWScrollCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, double.class, double.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE)
        );
        GLFW.glfwSetScrollCallback(ptr(window), stub);
        return null;
    }

    public static GLFWDropCallback glfwSetDropCallback(long window, GLFWDropCallbackI cbfun) {
        ensureGlfw();
        MemorySegment stub = upcall(
                arenaForWindow(window), GLFWDropCallbackI.class, cbfun, "invoke",
                MethodType.methodType(void.class, long.class, int.class, long.class),
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG)
        );
        GLFW.glfwSetDropCallback(ptr(window), stub);
        return null;
    }

    public static void glfwFreeCallbacks(long window) {
        PANAMA_CALL_COUNT.increment();
        if (window != 0L) {
            Arena a = WINDOW_CALLBACK_ARENAS.remove(window);
            if (a != null) {
                try {
                    a.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @FunctionalInterface
    private interface WindowBoolCallback {
        void invoke(long window, int flag);
    }
}
