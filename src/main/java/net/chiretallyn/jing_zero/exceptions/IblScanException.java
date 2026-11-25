package net.chiretallyn.jing_zero.exceptions;

/** Thrown when skybox panoramic IBL scanning or CDF construction fails. */
public class IblScanException extends JingZeroException {
    public IblScanException(String message) { super("pipeline", 0, "IBL_SCAN", message, null); }
    public IblScanException(String message, Throwable cause) { super("pipeline", 0, "IBL_SCAN", message, cause); }
    public IblScanException(int nativeCode, String message) { super("pipeline", nativeCode, "IBL_SCAN", message, null); }
    public IblScanException(int nativeCode, String message, Throwable cause) { super("pipeline", nativeCode, "IBL_SCAN", message, cause); }
}