package net.chiretallyn.jing_zero.forge.mixin;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * <h1>JingZeroMixinPlugin</h1>
 * Mixin config plugin for {@code jing_zero.mixins.json}.
 * <p>
 * Rewrites {@code com.mojang.blaze3d.platform.Window.<init>} directly via ASM prior to Mixin merge
 * (since Java/Mixin syntax cannot {@code @Overwrite} {@code <init>}) so GLFW/GL bootstrap calls invoke
 * {@link net.chiretallyn.jing_zero.vulkan.VulkanWindowBootstrap} directly without any {@code @Redirect}
 * or call-site interception.
 */
public final class JingZeroMixinPlugin implements IMixinConfigPlugin {

    private static final String WINDOW_CLASS = "com.mojang.blaze3d.platform.Window";
    private static final String SCREEN_MANAGER_CLASS = "com.mojang.blaze3d.platform.ScreenManager";
    private static final String TRUETYPE_PROVIDER_CLASS = "com.mojang.blaze3d.font.TrueTypeGlyphProvider";
    private static final String INPUT_CONSTANTS_TYPE_CLASS = "com.mojang.blaze3d.platform.InputConstants$Type";
    private static final String MOUSE_HANDLER_CLASS = "net.minecraft.client.MouseHandler";
    private static final String BOOTSTRAP_OWNER = "net/chiretallyn/jing_zero/vulkan/VulkanWindowBootstrap";
    private static final String PANAMA_GLFW_OWNER = "net/chiretallyn/jing_zero/vulkan/PanamaGlfwBridge";
    private static final String PANAMA_STB_OWNER = "net/chiretallyn/jing_zero/ui/PanamaStbSkiaBridge";

    private static void rewriteConstructors(String targetClassName, ClassNode targetClass) {
        if (targetClass.methods == null) {
            return;
        }
        for (MethodNode method : targetClass.methods) {
            if (!"<init>".equals(method.name) || method.instructions == null) {
                continue;
            }
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != Opcodes.INVOKESTATIC || !(insn instanceof MethodInsnNode m)) {
                    continue;
                }
                if (WINDOW_CLASS.equals(targetClassName)) {
                    if ("org/lwjgl/glfw/GLFW".equals(m.owner) && "glfwWindowHint".equals(m.name) && "(II)V".equals(m.desc)) {
                        m.owner = BOOTSTRAP_OWNER;
                        m.name = "onWindowHint";
                    } else if ("org/lwjgl/glfw/GLFW".equals(m.owner) && "glfwMakeContextCurrent".equals(m.name) && "(J)V".equals(m.desc)) {
                        m.owner = BOOTSTRAP_OWNER;
                        m.name = "suppressMakeContextCurrent";
                    } else if ("org/lwjgl/opengl/GL".equals(m.owner) && "createCapabilities".equals(m.name)
                            && "()Lorg/lwjgl/opengl/GLCapabilities;".equals(m.desc)) {
                        m.owner = BOOTSTRAP_OWNER;
                        m.name = "suppressCreateCapabilities";
                    } else if ("org/lwjgl/glfw/GLFW".equals(m.owner)
                            && net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge.supports(m.name, m.desc)) {
                        m.owner = PANAMA_GLFW_OWNER;
                    }
                } else if (SCREEN_MANAGER_CLASS.equals(targetClassName)) {
                    if ("org/lwjgl/glfw/GLFW".equals(m.owner)
                            && net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge.supports(m.name, m.desc)) {
                        m.owner = PANAMA_GLFW_OWNER;
                    }
                } else if (TRUETYPE_PROVIDER_CLASS.equals(targetClassName)) {
                    if ("org/lwjgl/stb/STBTruetype".equals(m.owner)
                            && ("stbtt_ScaleForPixelHeight".equals(m.name) || "stbtt_GetFontVMetrics".equals(m.name))) {
                        m.owner = PANAMA_STB_OWNER;
                    }
                }
            }
        }
    }

    @Override
    public void onLoad(String mixinPackage) {
        try {
            net.chiretallyn.glfw.GlfwLoader.ensureLoaded();
            java.nio.file.Path loaded = net.chiretallyn.glfw.GlfwLoader.getLoadedPath();
            if (loaded != null) {
                System.setProperty("org.lwjgl.glfw.libname", loaded.toAbsolutePath().toString());
            }
            net.chiretallyn.jing_zero.memory.JvmNativeTbbHook.install();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName != null && mixinClassName.contains(".mixin.jei.")) {
            try {
                Class.forName("mezz.jei.api.IModPlugin", false, JingZeroMixinPlugin.class.getClassLoader());
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    private static void rewriteLwjglInputCalls(String targetClassName, ClassNode targetClass) {
        if (targetClass.methods == null) {
            return;
        }
        for (MethodNode method : targetClass.methods) {
            if (method.instructions == null) {
                continue;
            }
            for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn.getOpcode() != Opcodes.INVOKESTATIC || !(insn instanceof MethodInsnNode m)) {
                    continue;
                }
                if (INPUT_CONSTANTS_TYPE_CLASS.equals(targetClassName)) {
                    if ("org/lwjgl/glfw/GLFW".equals(m.owner) && "glfwGetKeyName".equals(m.name)
                            && "(II)Ljava/lang/String;".equals(m.desc)) {
                        m.owner = PANAMA_GLFW_OWNER;
                    }
                } else if (MOUSE_HANDLER_CLASS.equals(targetClassName)) {
                    if ("org/lwjgl/glfw/GLFWDropCallback".equals(m.owner) && "getName".equals(m.name)
                            && "(JI)Ljava/lang/String;".equals(m.desc)) {
                        m.owner = PANAMA_GLFW_OWNER;
                        m.name = "glfwDropCallbackGetName";
                    } else if ("org/lwjgl/glfw/GLFW".equals(m.owner)
                            && net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge.supports(m.name, m.desc)) {
                        m.owner = PANAMA_GLFW_OWNER;
                    }
                }
            }
        }
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (targetClass == null || mixinClassName == null) {
            return;
        }
        if ((WINDOW_CLASS.equals(targetClassName) && mixinClassName.endsWith(".WindowMixin"))
                || (SCREEN_MANAGER_CLASS.equals(targetClassName) && mixinClassName.endsWith(".ScreenManagerMixin"))
                || (TRUETYPE_PROVIDER_CLASS.equals(targetClassName) && mixinClassName.endsWith(".TrueTypeGlyphProviderMixin"))) {
            rewriteConstructors(targetClassName, targetClass);
        } else if ((INPUT_CONSTANTS_TYPE_CLASS.equals(targetClassName) && mixinClassName.endsWith(".InputConstantsTypeMixin"))
                || (MOUSE_HANDLER_CLASS.equals(targetClassName) && mixinClassName.endsWith(".MouseHandlerMixin"))) {
            rewriteLwjglInputCalls(targetClassName, targetClass);
        }
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (targetClassName != null && !targetClassName.isEmpty()) {
            try {
                net.chiretallyn.jing_zero.safety.security.RuntimeExecutionGuard.sealMixinTargetClass(targetClassName);
            } catch (Throwable ignored) {
            }
        }
    }
}
