package net.chiretallyn.tbb.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

/** Base Intel oneTBB / tbbmalloc exception directly bound to {@link TBBNative} &amp; {@link TbbLoader}. */
public class TbbException extends JingZeroException {
    public TbbException(String message) { super("tbb", 0, "TBB_ERROR", message, null); }
    public TbbException(String message, Throwable cause) { super("tbb", 0, "TBB_ERROR", message, cause); }
    public TbbException(int code, String message) { super("tbb", code, describeError(code), message, null); }
    public TbbException(int code, String errName, String message, Throwable cause) { super("tbb", code, errName, message, cause); }

    public static void checkMemalign(int rc, long alignment, long size) {
        if (rc != 0) throw new MallocPoolException(rc, "tbb scalable_posix_memalign failed (align=" + alignment + ", size=" + size + ")");
    }

    public static void checkArenaThreads(int threads) {
        if (threads <= 0) throw new TaskArenaException(TBBNative.TBB_GC_MAX_ALLOWED_PARALLELISM(), "Invalid TBB task_arena parallelism: " + threads);
    }

    public static boolean isNativeAvailable() { return TbbLoader.isLoaded(); }
    public static String describeError(int code) { return code == 0 ? "TBB_OK" : "TBB_ERROR(" + code + ")"; }
}