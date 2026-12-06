package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bytecode-level LWJGL elimination &amp; zero-call proof guard.
 *
 * <p>Rewrites all {@code org.lwjgl.glfw.GLFW} and {@code org.lwjgl.glfw.Callbacks}
 * calls inside {@code com.mojang.*} and {@code net.minecraft.*} directly to
 * {@link PanamaGlfwBridge} (Panama FFM {@code net.chiretallyn.glfw.GLFW}), and
 * instruments any un-intercepted {@code org.lwjgl.opengl.*}, {@code org.lwjgl.openal.*},
 * {@code org.lwjgl.glfw.GLFW}, or {@code org.lwjgl.stb.STB*} call sites so runtime
 * execution can prove zero LWJGL native calls.
 */
public final class LwjglZeroGuard {

    private static final Logger LOGGER = Logger.getLogger("JingZero-LwjglGuard");
    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);

    private static final ClassDesc PANAMA_GLFW_BRIDGE_DESC =
            ClassDesc.of("net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge");
    private static final ClassDesc GUARD_DESC =
            ClassDesc.of("net.chiretallyn.jing_zero.memory.LwjglZeroGuard");
    private static final MethodTypeDesc RECORD_MTD =
            MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_String);

    private static final LongAdder REDIRECTED_GLFW_SITES = new LongAdder();
    private static final LongAdder UNEXPECTED_LWJGL_CALLS = new LongAdder();
    private static final LongAdder UNEXPECTED_GL_CALLS = new LongAdder();
    private static final LongAdder UNEXPECTED_AL_CALLS = new LongAdder();
    private static final LongAdder UNEXPECTED_GLFW_CALLS = new LongAdder();
    private static final LongAdder UNEXPECTED_STB_CALLS = new LongAdder();
    private static final Set<String> UNEXPECTED_CALL_SITES = ConcurrentHashMap.newKeySet();

    private LwjglZeroGuard() {
    }

    public static void install(Instrumentation inst) {
        if (inst == null || !INSTALLED.compareAndSet(false, true)) {
            return;
        }
        ClassFileTransformer transformer = new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String className,
                                    Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
                                    byte[] classfileBuffer) {
                if (className == null || classfileBuffer == null) {
                    return null;
                }
                if (!shouldTransform(className)) {
                    return null;
                }
                try {
                    return transformClass(className, classfileBuffer);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[LwjglZeroGuard] Failed transforming " + className, t);
                    return null;
                }
            }
        };

        inst.addTransformer(transformer, true);

        if (inst.isRetransformClassesSupported()) {
            for (Class<?> cls : inst.getAllLoadedClasses()) {
                String internal = cls.getName().replace('.', '/');
                if (shouldTransform(internal) && inst.isModifiableClass(cls)) {
                    try {
                        inst.retransformClasses(cls);
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[LwjglZeroGuard] Retransform skipped for " + cls.getName(), t);
                    }
                }
            }
        }
        LOGGER.info("[LwjglZeroGuard] Installed Panama GLFW redirector & 0-LWJGL runtime call guard.");
    }

    private static boolean shouldTransform(String internalName) {
        if (internalName.equals("net/chiretallyn/jing_zero/vulkan/PanamaGlfwBridge")
                || internalName.equals("net/chiretallyn/jing_zero/memory/LwjglZeroGuard")
                || internalName.equals("net/chiretallyn/jing_zero/memory/JvmNativeTbbHook")) {
            return false;
        }
        return internalName.startsWith("com/mojang/")
                || internalName.startsWith("net/minecraft/")
                || internalName.startsWith("net/chiretallyn/jing_zero/");
    }

    private static boolean isTrackedLwjglNativeOwner(String owner) {
        return owner.startsWith("org/lwjgl/opengl/")
                || owner.startsWith("org/lwjgl/openal/")
                || owner.equals("org/lwjgl/glfw/GLFW")
                || owner.equals("org/lwjgl/glfw/Callbacks")
                || owner.startsWith("org/lwjgl/stb/STB");
    }

    private static byte[] transformClass(String className, byte[] bytecode) {
        ClassFile cf = ClassFile.of();
        ClassModel model = cf.parse(bytecode);
        boolean[] modified = {false};

        CodeTransform codeTransform = (cb, ce) -> {
            if (ce instanceof InvokeInstruction inv) {
                String owner = inv.owner().asInternalName();
                String name = inv.name().stringValue();
                String desc = inv.typeSymbol().descriptorString();

                if (inv.opcode() == Opcode.INVOKESTATIC && owner.equals("org/lwjgl/glfw/GLFW")
                        && PanamaGlfwBridge.supports(name, desc)) {
                    cb.invokestatic(PANAMA_GLFW_BRIDGE_DESC, name, inv.typeSymbol());
                    REDIRECTED_GLFW_SITES.increment();
                    modified[0] = true;
                    return;
                }
                if (inv.opcode() == Opcode.INVOKESTATIC && owner.equals("org/lwjgl/glfw/Callbacks")
                        && name.equals("glfwFreeCallbacks") && desc.equals("(J)V")) {
                    cb.invokestatic(PANAMA_GLFW_BRIDGE_DESC, "glfwFreeCallbacks", inv.typeSymbol());
                    REDIRECTED_GLFW_SITES.increment();
                    modified[0] = true;
                    return;
                }
                if (isTrackedLwjglNativeOwner(owner)) {
                    cb.ldc(className + " -> " + owner + "." + name + desc);
                    cb.invokestatic(GUARD_DESC, "recordUnexpectedLwjglCall", RECORD_MTD);
                    modified[0] = true;
                }
            }
            cb.with(ce);
        };

        byte[] out = cf.transformClass(model, ClassTransform.transformingMethodBodies(codeTransform));
        return modified[0] ? out : null;
    }

    public static void recordUnexpectedLwjglCall(String callSite) {
        UNEXPECTED_LWJGL_CALLS.increment();
        if (callSite.contains("org/lwjgl/opengl/")) {
            UNEXPECTED_GL_CALLS.increment();
        } else if (callSite.contains("org/lwjgl/openal/")) {
            UNEXPECTED_AL_CALLS.increment();
        } else if (callSite.contains("org/lwjgl/glfw/")) {
            UNEXPECTED_GLFW_CALLS.increment();
        } else if (callSite.contains("org/lwjgl/stb/")) {
            UNEXPECTED_STB_CALLS.increment();
        }
        if (UNEXPECTED_CALL_SITES.add(callSite)) {
            LOGGER.warning("[LwjglZeroGuard] Un-intercepted LWJGL call detected: " + callSite);
        }
    }

    public static long getRedirectedGlfwSiteCount() {
        return REDIRECTED_GLFW_SITES.sum();
    }

    public static long getUnexpectedLwjglCallCount() {
        return UNEXPECTED_LWJGL_CALLS.sum();
    }

    public static long getUnexpectedCoreLwjglCallCount() {
        return UNEXPECTED_GL_CALLS.sum() + UNEXPECTED_AL_CALLS.sum() + UNEXPECTED_GLFW_CALLS.sum();
    }

    public static Set<String> getUnexpectedCallSites() {
        return Set.copyOf(UNEXPECTED_CALL_SITES);
    }

    public static String summary() {
        return "LwjglZeroGuard[redirectedGlfwSites=" + REDIRECTED_GLFW_SITES.sum()
                + ", panamaGlfwCalls=" + PanamaGlfwBridge.getCallCount()
                + ", lwjglGL=" + UNEXPECTED_GL_CALLS.sum()
                + ", lwjglAL=" + UNEXPECTED_AL_CALLS.sum()
                + ", lwjglGLFW=" + UNEXPECTED_GLFW_CALLS.sum()
                + ", lwjglSTB=" + UNEXPECTED_STB_CALLS.sum() + "]";
    }
}
