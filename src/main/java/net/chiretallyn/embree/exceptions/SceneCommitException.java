package net.chiretallyn.embree.exceptions;

/** Specialized {@code embree} exception {@code SceneCommitException}. */
public class SceneCommitException extends EmbreeException {
    public SceneCommitException(String message) { super(0, "SceneCommitException", message, null); }
    public SceneCommitException(String message, Throwable cause) { super(0, "SceneCommitException", message, cause); }
    public SceneCommitException(int nativeCode, String message) { super(nativeCode, describeError(nativeCode), message, null); }
    public SceneCommitException(int nativeCode, String message, Throwable cause) { super(nativeCode, describeError(nativeCode), message, cause); }
}