package net.chiretallyn.jing_zero.exceptions;

/** Thrown when streaming KTX2/audio/shader assets from disk or JAR fails. */
public class AssetStreamException extends JingZeroException {
    public AssetStreamException(String message) { super("assets", 0, "ASSET_STREAM", message, null); }
    public AssetStreamException(String message, Throwable cause) { super("assets", 0, "ASSET_STREAM", message, cause); }
    public AssetStreamException(int nativeCode, String message) { super("assets", nativeCode, "ASSET_STREAM", message, null); }
    public AssetStreamException(int nativeCode, String message, Throwable cause) { super("assets", nativeCode, "ASSET_STREAM", message, cause); }
}