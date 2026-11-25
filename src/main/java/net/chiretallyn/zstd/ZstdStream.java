package net.chiretallyn.zstd;
import net.chiretallyn.zstd.*;
import net.chiretallyn.zstd.exceptions.*;
import net.chiretallyn.zstd.types.*;
import net.chiretallyn.zstd.exceptions.*;
import net.chiretallyn.zstd.annotations.*;


import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
/**
 * net.chiretallyn.zstd Panama FFM binding annotation @ZstdStream.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER, ElementType.PACKAGE})
public @interface ZstdStream {
    String value() default "";
}