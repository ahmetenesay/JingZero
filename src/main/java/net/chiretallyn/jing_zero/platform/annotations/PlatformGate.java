package net.chiretallyn.jing_zero.platform.annotations;

import net.chiretallyn.jing_zero.NativeLoader;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares strict OS/Architecture/GPU hardware gating and an explicit fallback class for a type or method.
 * Serves as JingZero's compile-time-auditable Java equivalent to C/C++ {@code #ifdef} guards.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
public @interface PlatformGate {
    NativeLoader.OS[] os() default {NativeLoader.OS.WINDOWS, NativeLoader.OS.LINUX, NativeLoader.OS.MACOS};

    NativeLoader.Arch[] arch() default {NativeLoader.Arch.X64, NativeLoader.Arch.ARM64};

    String[] gpuVendors() default {};

    int minVulkanMinor() default 0;

    Class<?> fallback() default Void.class;

    String reason() default "";
}
