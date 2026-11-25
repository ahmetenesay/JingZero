package net.chiretallyn.jing_zero.core;

import net.chiretallyn.jing_zero.annotations.AudioThreadOnly;
import net.chiretallyn.jing_zero.annotations.ExecutionThread;
import net.chiretallyn.jing_zero.annotations.RenderThreadOnly;
import net.chiretallyn.jing_zero.annotations.RequiresArena;
import net.chiretallyn.jing_zero.annotations.SideRestricted;
import net.chiretallyn.jing_zero.annotations.TargetSide;
import net.chiretallyn.jing_zero.api.annotations.ThreadAffinity;
import net.chiretallyn.jing_zero.api.exceptions.ApiContractException;
import net.chiretallyn.jing_zero.api.exceptions.InvalidStateTransitionException;
import net.chiretallyn.jing_zero.core.annotations.DirectMemory;
import net.chiretallyn.jing_zero.core.annotations.MainThreadOnly;
import net.chiretallyn.jing_zero.exceptions.AlignmentMismatchException;
import net.chiretallyn.jing_zero.exceptions.ArenaClosedException;
import net.chiretallyn.jing_zero.exceptions.SegmentBoundsException;
import net.chiretallyn.ktx.annotations.ZstdLevel;
import net.chiretallyn.zstd.exceptions.ZstdLevelOutOfRangeException;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.reflect.AnnotatedElement;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <h1>JingZeroContractEnforcer</h1>
 * Runtime contract enforcement engine connecting JingZero's {@code annotations} and {@code exceptions}.
 * <p>
 * Inspects annotated types/methods/fields for thread affinity ({@link RenderThreadOnly}, {@link AudioThreadOnly},
 * {@link MainThreadOnly}, {@link ThreadAffinity}), side isolation ({@link SideRestricted}),
 * Panama FFM memory contracts ({@link RequiresArena}, {@link DirectMemory}), and compression bounds ({@link ZstdLevel}),
 * throwing the exact subsystem exception when a contract is violated.
 */
public final class JingZeroContractEnforcer {

    private static final AtomicReference<Thread> RENDER_THREAD = new AtomicReference<>();
    private static final AtomicReference<Thread> AUDIO_THREAD = new AtomicReference<>();
    private static final AtomicReference<Thread> MAIN_THREAD = new AtomicReference<>();
    private static volatile TargetSide activeSide = TargetSide.CLIENT;

    private JingZeroContractEnforcer() {}

    public static void bindCurrentThreadAs(ExecutionThread role) {
        if (role == null) return;
        Thread current = Thread.currentThread();
        switch (role) {
            case RENDER -> RENDER_THREAD.set(current);
            case AUDIO -> AUDIO_THREAD.set(current);
            case MAIN -> MAIN_THREAD.set(current);
            default -> {}
        }
    }

    public static void setActiveSide(TargetSide side) {
        if (side != null) activeSide = side;
    }

    public static TargetSide getActiveSide() {
        return activeSide;
    }

    /** Enforces thread &amp; side annotations declared on {@code target}. */
    public static void enforce(AnnotatedElement target, String context) {
        if (target == null) return;
        Thread cur = Thread.currentThread();

        SideRestricted sideAnn = target.getAnnotation(SideRestricted.class);
        if (sideAnn != null && sideAnn.value() != TargetSide.BOTH && activeSide != TargetSide.BOTH
                && sideAnn.value() != activeSide) {
            throw new ApiContractException("Side contract violated in " + context
                    + ": requires " + sideAnn.value() + " but active side is " + activeSide);
        }

        if (target.isAnnotationPresent(RenderThreadOnly.class)
                || target.isAnnotationPresent(net.chiretallyn.jing_zero.core.annotations.RenderThreadOnly.class)) {
            Thread bound = RENDER_THREAD.get();
            if (bound != null && bound != cur) {
                throw new InvalidStateTransitionException("RenderThreadOnly violated in " + context
                        + ": expected '" + bound.getName() + "' but ran on '" + cur.getName() + "'");
            }
        }

        if (target.isAnnotationPresent(AudioThreadOnly.class)
                || target.isAnnotationPresent(net.chiretallyn.jing_zero.core.annotations.AudioThreadOnly.class)) {
            Thread bound = AUDIO_THREAD.get();
            if (bound != null && bound != cur) {
                throw new InvalidStateTransitionException("AudioThreadOnly violated in " + context
                        + ": expected '" + bound.getName() + "' but ran on '" + cur.getName() + "'");
            }
        }

        if (target.isAnnotationPresent(MainThreadOnly.class)) {
            Thread bound = MAIN_THREAD.get();
            if (bound != null && bound != cur) {
                throw new InvalidStateTransitionException("MainThreadOnly violated in " + context
                        + ": expected '" + bound.getName() + "' but ran on '" + cur.getName() + "'");
            }
        }

        ThreadAffinity affinity = target.getAnnotation(ThreadAffinity.class);
        if (affinity != null) {
            Thread expected = switch (affinity.value()) {
                case RENDER -> RENDER_THREAD.get();
                case AUDIO -> AUDIO_THREAD.get();
                case MAIN -> MAIN_THREAD.get();
                default -> null;
            };
            if (expected != null && expected != cur) {
                throw new InvalidStateTransitionException("ThreadAffinity(" + affinity.value() + ") violated in " + context
                        + ": expected '" + expected.getName() + "' but ran on '" + cur.getName() + "'");
            }
        }
    }

    /** Enforces {@link RequiresArena} contract on a live Panama FFM {@link Arena}. */
    public static Arena enforceArena(AnnotatedElement target, Arena arena, String context) {
        if (target != null && target.isAnnotationPresent(RequiresArena.class)) {
            return ArenaClosedException.requireAlive(arena, context);
        }
        return ArenaClosedException.requireAlive(arena, context);
    }

    /** Enforces {@link DirectMemory} alignment and byte-bounds contract on a {@link MemorySegment}. */
    public static MemorySegment enforceDirectMemory(AnnotatedElement target, MemorySegment seg,
                                                    long offset, long length, String context) {
        SegmentBoundsException.requireBounds(seg, offset, length, context);
        long align = 8L;
        if (target != null) {
            DirectMemory dm = target.getAnnotation(DirectMemory.class);
            if (dm != null && dm.alignment() > 0L) {
                align = dm.alignment();
            }
        }
        return AlignmentMismatchException.requireAligned(seg, align, context);
    }

    /** Enforces {@link ZstdLevel} bounds declared on an annotated method/field. */
    public static int enforceZstdLevel(AnnotatedElement target, int level, String context) {
        int min = 1;
        int max = 22;
        if (target != null) {
            ZstdLevel ann = target.getAnnotation(ZstdLevel.class);
            if (ann != null) {
                min = ann.min();
                max = ann.max();
            }
        }
        if (level < min || level > max) {
            throw new ZstdLevelOutOfRangeException(level,
                    context + " Zstd level " + level + " outside annotated range [" + min + ".." + max + "]");
        }
        return level;
    }
}
