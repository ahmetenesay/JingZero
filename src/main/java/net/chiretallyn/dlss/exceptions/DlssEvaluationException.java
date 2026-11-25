package net.chiretallyn.dlss.exceptions;

/** Specialized {@code dlss} exception {@code DlssEvaluationException}. */
public class DlssEvaluationException extends DlssException {
    public DlssEvaluationException(String message) { super(0, "DlssEvaluationException", message, null); }
    public DlssEvaluationException(String message, Throwable cause) { super(0, "DlssEvaluationException", message, cause); }
    public DlssEvaluationException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public DlssEvaluationException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}