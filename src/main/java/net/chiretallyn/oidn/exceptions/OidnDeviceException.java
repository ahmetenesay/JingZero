package net.chiretallyn.oidn.exceptions;

/** Specialized {@code oidn} exception {@code OidnDeviceException}. */
public class OidnDeviceException extends OidnException {
    public OidnDeviceException(String message) { super(0, "OidnDeviceException", message, null); }
    public OidnDeviceException(String message, Throwable cause) { super(0, "OidnDeviceException", message, cause); }
    public OidnDeviceException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public OidnDeviceException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}