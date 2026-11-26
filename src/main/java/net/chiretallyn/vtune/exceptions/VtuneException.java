package net.chiretallyn.vtune.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.vtune.VTune;
import net.chiretallyn.vtune.VtuneLoader;

import java.lang.foreign.MemorySegment;

/**
 * Base Intel VTune Profiler (ITT / JIT Profiling) exception bound to {@link VTune} &amp; {@link VtuneLoader}.
 */
public class VtuneException extends JingZeroException {
    public VtuneException(String message) {
        super("vtune", 0, "VTUNE_ERROR", message, null);
    }

    public VtuneException(String message, Throwable cause) {
        super("vtune", 0, "VTUNE_ERROR", message, cause);
    }

    public VtuneException(int code, String message) {
        super("vtune", code, describeError(code), message, null);
    }

    public VtuneException(int code, String errName, String message, Throwable cause) {
        super("vtune", code, errName, message, cause);
    }

    public static void checkCollectionState(int state, String operation) {
        if (state == VTune.__itt_collection_init_successful() || state == VTune.__itt_collection_collector_exists()) {
            return;
        }
        if (state == VTune.__itt_collection_init_fail()
                || state == VTune.__itt_collection_collector_absent()
                || state == VTune.__itt_collection_uninitialized()) {
            throw new VtuneCollectorException(state, operation + " collector state=" + describeError(state));
        }
        throw new VtuneException(state, operation + " failed");
    }

    public static void checkDomain(MemorySegment domain, String domainName) {
        if (domain == null || domain.equals(MemorySegment.NULL)) {
            throw new VtuneDomainException("Null VTune ITT domain handle for '" + domainName + "'");
        }
    }

    public static void checkTaskHandle(MemorySegment handle, String taskName) {
        if (handle == null || handle.equals(MemorySegment.NULL)) {
            throw new VtuneTaskException("Null VTune ITT string/task handle for '" + taskName + "'");
        }
    }

    public static boolean isNativeAvailable() {
        return VtuneLoader.isLoaded();
    }

    public static boolean isEnabled() {
        return VtuneLoader.isEnabled();
    }

    public static String describeError(int code) {
        if (code == VTune.__itt_collection_uninitialized()) return "__itt_collection_uninitialized";
        if (code == VTune.__itt_collection_init_fail()) return "__itt_collection_init_fail";
        if (code == VTune.__itt_collection_collector_absent()) return "__itt_collection_collector_absent";
        if (code == VTune.__itt_collection_collector_exists()) return "__itt_collection_collector_exists";
        if (code == VTune.__itt_collection_init_successful()) return "__itt_collection_init_successful";
        return "VTUNE_ERROR(" + code + ")";
    }
}
