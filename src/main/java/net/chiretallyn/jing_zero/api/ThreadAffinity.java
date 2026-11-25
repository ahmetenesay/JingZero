package net.chiretallyn.jing_zero.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import net.chiretallyn.jing_zero.ExecutionThread;
import net.chiretallyn.jing_zero.TargetSide;

/**
 * JingZero core/API boundary annotation @ThreadAffinity.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER, ElementType.PACKAGE})
public @interface ThreadAffinity {
    ExecutionThread value() default ExecutionThread.ANY; TargetSide side() default TargetSide.BOTH;
}