package net.chiretallyn.jing_zero.core;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import net.chiretallyn.jing_zero.ExecutionThread;
import net.chiretallyn.jing_zero.TargetSide;

/**
 * JingZero core annotation @MainThreadOnly.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER, ElementType.PACKAGE})
public @interface MainThreadOnly {
    ExecutionThread thread() default ExecutionThread.MAIN;
}