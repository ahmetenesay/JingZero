package net.chiretallyn.jing_zero.platform.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a concrete fallback implementation backing a {@link NativeCapability} on unsupported OS/Arch/GPU targets.
 * <p>
 * Tier hierarchy:
 * <ul>
 *   <li><b>0</b>: Optimal platform-native accelerator (e.g. oneMKL AVX-512, DLSS, Embree 4, SDL3)</li>
 *   <li><b>1</b>: Cross-platform/cross-vendor native alternative (e.g. XeSS, OIDN CPU, GLFW)</li>
 *   <li><b>2</b>: Pure JDK 25 Vector API (NEON/SVE/AVX SIMD) or Vulkan SPIR-V compute shader</li>
 *   <li><b>3</b>: Universal safe scalar Java or no-op implementation</li>
 * </ul>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface FallbackProvider {
    String capability();

    int tier() default 2;

    String backendName();

    String reason() default "";
}
