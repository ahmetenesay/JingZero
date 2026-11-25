package net.chiretallyn.jing_zero.exceptions;

/** Thrown when a render or compute pipeline stage fails setup or transition. */
public class PipelineStageException extends JingZeroException {
    public PipelineStageException(String message) { super("pipeline", 0, "PIPELINE_STAGE", message, null); }
    public PipelineStageException(String message, Throwable cause) { super("pipeline", 0, "PIPELINE_STAGE", message, cause); }
    public PipelineStageException(int nativeCode, String message) { super("pipeline", nativeCode, "PIPELINE_STAGE", message, null); }
    public PipelineStageException(int nativeCode, String message, Throwable cause) { super("pipeline", nativeCode, "PIPELINE_STAGE", message, cause); }
}