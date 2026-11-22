package net.chiretallyn.shaderc;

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
