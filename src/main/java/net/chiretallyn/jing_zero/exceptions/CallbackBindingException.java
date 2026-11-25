package net.chiretallyn.jing_zero.exceptions;

/** Thrown when creating or invoking a Panama FFM upcall stub fails. */
public class CallbackBindingException extends JingZeroException {
    public CallbackBindingException(String message) { super("ffm", 0, "CALLBACK_BINDING", message, null); }
    public CallbackBindingException(String message, Throwable cause) { super("ffm", 0, "CALLBACK_BINDING", message, cause); }
    public CallbackBindingException(int nativeCode, String message) { super("ffm", nativeCode, "CALLBACK_BINDING", message, null); }
    public CallbackBindingException(int nativeCode, String message, Throwable cause) { super("ffm", nativeCode, "CALLBACK_BINDING", message, cause); }
}