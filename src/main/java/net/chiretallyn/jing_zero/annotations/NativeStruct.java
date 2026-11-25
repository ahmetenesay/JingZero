package net.chiretallyn.jing_zero.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** JingZero FFM &amp; Engine contract annotation {@code @NativeStruct}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD, ElementType.PARAMETER})
public @interface NativeStruct {
    String cName() default ""; long byteSize() default -1L; long alignment() default 8L;
}