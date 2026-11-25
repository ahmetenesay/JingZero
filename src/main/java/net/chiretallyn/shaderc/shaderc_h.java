package net.chiretallyn.shaderc;
import net.chiretallyn.shaderc.*;
import net.chiretallyn.shaderc.callbacks.*;
import net.chiretallyn.shaderc.types.*;
import net.chiretallyn.shaderc.exceptions.*;
import net.chiretallyn.shaderc.annotations.*;


/**
 * Compatibility alias for standard jextract header class naming convention.
 * Extends {@link Shaderc} so that all constants, functions, and layouts can be accessed
 * via {@code shaderc_h} or {@link Shaderc}.
 */
public class shaderc_h extends Shaderc {
    shaderc_h() {
        // Compatibility alias
    }
}
