package net.chiretallyn.jing_zero.exceptions;

/** Thrown when parsing a .ktx2.mcmeta JSON emissive descriptor fails. */
public class McmetaParseException extends JingZeroException {
    public McmetaParseException(String message) { super("assets", 0, "MCMETA_PARSE", message, null); }
    public McmetaParseException(String message, Throwable cause) { super("assets", 0, "MCMETA_PARSE", message, cause); }
    public McmetaParseException(int nativeCode, String message) { super("assets", nativeCode, "MCMETA_PARSE", message, null); }
    public McmetaParseException(int nativeCode, String message, Throwable cause) { super("assets", nativeCode, "MCMETA_PARSE", message, cause); }
}