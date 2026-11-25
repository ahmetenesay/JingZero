package net.chiretallyn.jing_zero.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** JingZero FFM &amp; Engine contract annotation {@code @McmetaHueRange}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER})
public @interface McmetaHueRange {
    float minHue() default 0.0f; float maxHue() default 360.0f;
}