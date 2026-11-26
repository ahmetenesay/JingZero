package net.chiretallyn.advisor.exceptions;

import net.chiretallyn.advisor.Advisor;
import net.chiretallyn.advisor.AdvisorLoader;
import net.chiretallyn.jing_zero.exceptions.JingZeroException;

import java.lang.foreign.MemorySegment;

/**
 * Base Intel Advisor (Suitability / Dependencies / Annotate &amp; ITT) exception bound to {@link Advisor} &amp; {@link AdvisorLoader}.
 */
public class AdvisorException extends JingZeroException {
    public AdvisorException(String message) {
        super("advisor", 0, "ADVISOR_ERROR", message, null);
    }

    public AdvisorException(String message, Throwable cause) {
        super("advisor", 0, "ADVISOR_ERROR", message, cause);
    }

    public AdvisorException(int code, String message) {
        super("advisor", code, describeError(code), message, null);
    }

    public AdvisorException(int code, String errName, String message, Throwable cause) {
        super("advisor", code, errName, message, cause);
    }

    public static void checkCollectionState(int state, String operation) {
        if (state == Advisor.__itt_collection_init_successful() || state == Advisor.__itt_collection_collector_exists()) {
            return;
        }
        if (state == Advisor.__itt_collection_init_fail()
                || state == Advisor.__itt_collection_collector_absent()
                || state == Advisor.__itt_collection_uninitialized()) {
            throw new AdvisorCollectorException(state, operation + " collector state=" + describeError(state));
        }
        throw new AdvisorException(state, operation + " failed");
    }

    public static void checkSite(MemorySegment site, String siteName) {
        if (site == null || site.equals(MemorySegment.NULL)) {
            throw new AdvisorSiteException("Null Advisor annotation site handle for '" + siteName + "'");
        }
    }

    public static void checkAnnotationRoutines(MemorySegment routines, String operation) {
        if (routines == null || routines.equals(MemorySegment.NULL)) {
            throw new AdvisorAnnotationException("Null Advisor __annotate_routines table during " + operation);
        }
    }

    public static boolean isNativeAvailable() {
        return AdvisorLoader.isLoaded();
    }

    public static boolean isEnabled() {
        return AdvisorLoader.isEnabled();
    }

    public static String describeError(int code) {
        if (code == Advisor.__itt_collection_uninitialized()) return "__itt_collection_uninitialized";
        if (code == Advisor.__itt_collection_init_fail()) return "__itt_collection_init_fail";
        if (code == Advisor.__itt_collection_collector_absent()) return "__itt_collection_collector_absent";
        if (code == Advisor.__itt_collection_collector_exists()) return "__itt_collection_collector_exists";
        if (code == Advisor.__itt_collection_init_successful()) return "__itt_collection_init_successful";
        return "ADVISOR_ERROR(" + code + ")";
    }
}
