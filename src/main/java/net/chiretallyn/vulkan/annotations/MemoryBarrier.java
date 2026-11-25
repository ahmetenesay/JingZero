package net.chiretallyn.vulkan.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Native {@code vulkan} FFM contract annotation {@code @MemoryBarrier}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER})
public @interface MemoryBarrier {
    String srcStage() default "ALL_COMMANDS"; String dstStage() default "ALL_COMMANDS";
}