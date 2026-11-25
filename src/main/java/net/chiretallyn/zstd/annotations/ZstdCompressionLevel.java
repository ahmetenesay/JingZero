package net.chiretallyn.zstd.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Native {@code zstd} FFM contract annotation {@code @ZstdCompressionLevel}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER})
public @interface ZstdCompressionLevel {
    int min() default 1; int max() default 22; int[] milestones() default {1, 3, 9, 13, 16, 19, 20, 22};
}