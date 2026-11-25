package net.chiretallyn.jing_zero.annotations;

/** Thread affinity specifier for deterministic native/FFM execution contracts. */
public enum ExecutionThread {
    MAIN,
    RENDER,
    AUDIO,
    WORKER,
    IO,
    ANY
}