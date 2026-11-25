package net.chiretallyn.jing_zero.exceptions;

/**
 * Root runtime exception for all JingZero engine, Panama FFM, and native subsystem failures.
 * Carries subsystem name, native status code (if applicable), and resolved error symbol name.
 */
public class JingZeroException extends RuntimeException {
    private final String subsystem;
    private final int nativeErrorCode;
    private final String nativeErrorName;

    public JingZeroException(String message) {
        this("jing_zero", 0, null, message, null);
    }

    public JingZeroException(String message, Throwable cause) {
        this("jing_zero", 0, null, message, cause);
    }

    public JingZeroException(String subsystem, int nativeErrorCode, String nativeErrorName, String message, Throwable cause) {
        super(formatMessage(subsystem, nativeErrorCode, nativeErrorName, message), cause);
        this.subsystem = subsystem != null ? subsystem : "jing_zero";
        this.nativeErrorCode = nativeErrorCode;
        this.nativeErrorName = nativeErrorName;
    }

    private static String formatMessage(String subsystem, int code, String errName, String msg) {
        if (errName != null && !errName.isEmpty()) {
            return "[" + subsystem + ":" + errName + "(" + code + ")] " + msg;
        }
        if (code != 0) {
            return "[" + subsystem + ":code=" + code + "] " + msg;
        }
        return "[" + subsystem + "] " + msg;
    }

    public String getSubsystem() { return subsystem; }
    public int getNativeErrorCode() { return nativeErrorCode; }
    public String getNativeErrorName() { return nativeErrorName; }
}