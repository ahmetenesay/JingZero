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
    private static final String BOOTSTRAP_OWNER = "net/chiretallyn/jing_zero/vulkan/VulkanWindowBootstrap";

    private static void rewriteWindowConstructors(ClassNode targetClass) {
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
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        if (!WINDOW_CLASS.equals(targetClassName) || targetClass == null || mixinClassName == null || !mixinClassName.endsWith(".WindowMixin")) {
            return;
        }
        rewriteWindowConstructors(targetClass);
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
