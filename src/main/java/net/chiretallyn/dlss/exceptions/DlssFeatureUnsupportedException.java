package net.chiretallyn.dlss.exceptions;

/** Specialized {@code dlss} exception {@code DlssFeatureUnsupportedException}. */
public class DlssFeatureUnsupportedException extends DlssException {
    public DlssFeatureUnsupportedException(String message) { super(0, "DlssFeatureUnsupportedException", message, null); }
    public DlssFeatureUnsupportedException(String message, Throwable cause) { super(0, "DlssFeatureUnsupportedException", message, cause); }
    public DlssFeatureUnsupportedException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DlssFeatureUnsupportedException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}