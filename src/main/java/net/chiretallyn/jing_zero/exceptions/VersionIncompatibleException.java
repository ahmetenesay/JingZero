package net.chiretallyn.jing_zero.exceptions;

/** Thrown when native ABI or header version does not match JingZero expectations. */
public class VersionIncompatibleException extends JingZeroException {
    public VersionIncompatibleException(String message) { super("ffm", 0, "VERSION_INCOMPATIBLE", message, null); }
    public VersionIncompatibleException(String message, Throwable cause) { super("ffm", 0, "VERSION_INCOMPATIBLE", message, cause); }
    public VersionIncompatibleException(int nativeCode, String message) { super("ffm", nativeCode, "VERSION_INCOMPATIBLE", message, null); }
    public VersionIncompatibleException(int nativeCode, String message, Throwable cause) { super("ffm", nativeCode, "VERSION_INCOMPATIBLE", message, cause); }
}