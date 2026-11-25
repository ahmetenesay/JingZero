package net.chiretallyn.jing_zero.core.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Core engine exception {@code MeshBuildException}. */
public class MeshBuildException extends JingZeroException {
    public MeshBuildException(String message) { super("jing_zero_core", 0, "MeshBuildException", message, null); }
    public MeshBuildException(String message, Throwable cause) { super("jing_zero_core", 0, "MeshBuildException", message, cause); }
    public MeshBuildException(int code, String message) { super("jing_zero_core", code, "MeshBuildException", message, null); }
    public MeshBuildException(int code, String message, Throwable cause) { super("jing_zero_core", code, "MeshBuildException", message, cause); }
}