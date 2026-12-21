package net.chiretallyn.jing_zero.platform.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotates a native library loader or subsystem entrypoint with its exact shipped platform matrix.
 * Audited automatically by the Gradle {@code auditNativeMatrix} task against {@code src/main/resources/natives/}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface NativeCapability {
    String id();

    String[] platforms();

    boolean required() default false;

    int defaultTier() default 0;

    String fallbackHint() default "";
}
