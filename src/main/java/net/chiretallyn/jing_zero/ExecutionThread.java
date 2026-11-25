package net.chiretallyn.jing_zero;

/**
 * Thread-affinity contract for JingZero native Panama FFM, rendering, audio, and worker subsystems.
 */
public enum ExecutionThread {
    MAIN,
    RENDER,
    AUDIO,
    WORKER,
    ANY
}