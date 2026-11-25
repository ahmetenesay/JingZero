package net.chiretallyn.jing_zero.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** JingZero FFM &amp; Engine contract annotation {@code @RenderThreadOnly}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER})
public @interface RenderThreadOnly {
    ExecutionThread thread() default ExecutionThread.RENDER; TargetSide side() default TargetSide.CLIENT;
}