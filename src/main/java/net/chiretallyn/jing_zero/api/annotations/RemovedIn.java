package net.chiretallyn.jing_zero.api.annotations;

import net.chiretallyn.jing_zero.annotations.ExecutionThread;
import net.chiretallyn.jing_zero.annotations.TargetSide;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Boundary contract annotation {@code @RemovedIn}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER})
public @interface RemovedIn {
    String value(); String replacement() default "";
}