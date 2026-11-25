package net.chiretallyn.jing_zero.exceptions;

/** Thrown when a native DLL/SO/DYLIB library fails to load or initialize. */
public class NativeLibraryLoadException extends JingZeroException {
    public NativeLibraryLoadException(String message) { super("ffm", 0, "LIBRARY_LOAD_FAILED", message, null); }
    public NativeLibraryLoadException(String message, Throwable cause) { super("ffm", 0, "LIBRARY_LOAD_FAILED", message, cause); }

    public static void requireLoaded(boolean loaded, String libraryName) {
        if (!loaded) {
            throw new NativeLibraryLoadException("Required native library is not loaded: " + libraryName);
        }
    }
}