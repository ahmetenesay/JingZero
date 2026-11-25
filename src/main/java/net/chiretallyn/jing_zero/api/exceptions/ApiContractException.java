package net.chiretallyn.jing_zero.api.exceptions;

import net.chiretallyn.jing_zero.exceptions.JingZeroException;

/** Modding API / Core boundary exception {@code ApiContractException}. */
public class ApiContractException extends JingZeroException {
    public ApiContractException(String message) { super("jing_zero_api", 0, "ApiContractException", message, null); }
    public ApiContractException(String message, Throwable cause) { super("jing_zero_api", 0, "ApiContractException", message, cause); }
    public ApiContractException(int code, String message) { super("jing_zero_api", code, "ApiContractException", message, null); }
}