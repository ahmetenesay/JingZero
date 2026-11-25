package net.chiretallyn.jing_zero.exceptions;

/** Thrown when a frame-time-critical stage exceeds its strict latency budget. */
public class FrameBudgetExceededException extends JingZeroException {
    public FrameBudgetExceededException(String message) { super("pipeline", 0, "FRAME_BUDGET_EXCEEDED", message, null); }
    public FrameBudgetExceededException(String message, Throwable cause) { super("pipeline", 0, "FRAME_BUDGET_EXCEEDED", message, cause); }
    public FrameBudgetExceededException(int nativeCode, String message) { super("pipeline", nativeCode, "FRAME_BUDGET_EXCEEDED", message, null); }
    public FrameBudgetExceededException(int nativeCode, String message, Throwable cause) { super("pipeline", nativeCode, "FRAME_BUDGET_EXCEEDED", message, cause); }
}