package net.chiretallyn.zstd;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
/**
 * net.chiretallyn.zstd Panama FFM binding annotation @ZstdCompressionLevel.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER, ElementType.PACKAGE})
public @interface ZstdCompressionLevel {
    int value() default 3; int min() default 1; int max() default 22;
}