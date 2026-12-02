/*
 * Copyright (c) Bepu Entertainment LLC (Original C# BEPUphysics v2 implementation)
 * Java 25 Port Copyright (c) JingZero Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * See LICENSE_BEPU.txt and NOTICE_BEPU.txt in the project root for full license information.
 *
 * NOTE: This file is a direct, 1:1 Java 25 port of BEPUphysics v2 (C#).
 * Original namespace/type/member names and XML documentation comments are preserved.
 * Modified from the upstream C# source for Java 25 Panama FFM off-heap memory,
 * Vector API SIMD, Intel oneTBB, Intel oneMKL, and Intel Embree 4 integration.
 */
package net.chiretallyn.bepu.physics;

import net.chiretallyn.bepu.utilities.IForEachRef;

/**
 * Collection of reusable enumerator helpers for gathering body handles, body indices, raw references, and floats.
 * <p>Source: {@code BepuPhysics/HandyEnumerators.cs}</p>
 */
public final class HandyEnumerators {
    private HandyEnumerators() {
    }

    /**
     * Primitive int consumer interface avoiding boxing in hot constraint enumeration loops.
     */
    @FunctionalInterface
    public interface IIntForEach {
        void LoopBody(int value);
    }

    /**
     * Primitive float consumer interface avoiding boxing in hot enumeration loops.
     */
    @FunctionalInterface
    public interface IFloatForEach {
        void LoopBody(float value);
    }

    /**
     * Collects body handles associated with an active constraint as integers.
     */
    public static final class ActiveConstraintBodyHandleCollector implements IForEachRef.IForEach<Integer>, IIntForEach {
        public Bodies Bodies;
        public int[] Handles;
        public int Count;

        public ActiveConstraintBodyHandleCollector(Bodies bodies, int[] handles) {
            this.Bodies = bodies;
            this.Handles = handles;
            this.Count = 0;
        }

        @Override
        public void LoopBody(Integer encodedBodyIndex) {
            LoopBody(encodedBodyIndex.intValue());
        }

        @Override
        public void LoopBody(int encodedBodyIndex) {
            // Note that this enumerator is used with prefiltered body indices and with raw body indices.
            Handles[Count++] = Bodies.ActiveSet().IndexToHandle.get(encodedBodyIndex & net.chiretallyn.bepu.physics.Bodies.BodyReferenceMask).Value;
        }
    }

    /**
     * Collects dynamic body handles associated with an active constraint as integers.
     */
    public static final class ActiveConstraintDynamicBodyHandleCollector implements IForEachRef.IForEach<Integer>, IIntForEach {
        public Bodies Bodies;
        public int[] Handles;
        public int Count;

        public ActiveConstraintDynamicBodyHandleCollector(Bodies bodies, int[] handles) {
            this.Bodies = bodies;
            this.Handles = handles;
            this.Count = 0;
        }

        @Override
        public void LoopBody(Integer encodedBodyIndex) {
            LoopBody(encodedBodyIndex.intValue());
        }

        @Override
        public void LoopBody(int encodedBodyIndex) {
            if (net.chiretallyn.bepu.physics.Bodies.IsEncodedDynamicReference(encodedBodyIndex)) {
                Handles[Count++] = Bodies.ActiveSet().IndexToHandle.get(encodedBodyIndex & net.chiretallyn.bepu.physics.Bodies.BodyReferenceMask).Value;
            }
        }
    }

    /**
     * Collects body indices associated with an active constraint. Encoded metadata is stripped.
     */
    public static final class ActiveConstraintBodyIndexCollector implements IForEachRef.IForEach<Integer>, IIntForEach {
        public int[] Indices;
        public int Count;

        public ActiveConstraintBodyIndexCollector(int[] indices) {
            this.Indices = indices;
            this.Count = 0;
        }

        @Override
        public void LoopBody(Integer encodedBodyIndex) {
            LoopBody(encodedBodyIndex.intValue());
        }

        @Override
        public void LoopBody(int encodedBodyIndex) {
            Indices[Count++] = encodedBodyIndex & net.chiretallyn.bepu.physics.Bodies.BodyReferenceMask;
        }
    }

    /**
     * Directly reports references as provided by whatever is being enumerated.
     * For example, when used directly with the TypeProcessor's EnumerateConnectedRawBodyReferences, if the constraint is active, this will report encoded body indices. If the constraint is sleeping, this will report body handles.
     * If used with an enumerator that does filtering, the filtered results will be reported unmodified.
     */
    public static final class PassthroughReferenceCollector implements IForEachRef.IForEach<Integer>, IIntForEach {
        public int[] References;
        public int Index;

        public PassthroughReferenceCollector(int[] references) {
            this.References = references;
            this.Index = 0;
        }

        @Override
        public void LoopBody(Integer reference) {
            LoopBody(reference.intValue());
        }

        @Override
        public void LoopBody(int reference) {
            References[Index++] = reference;
        }
    }

    /**
     * Collects float values into an array.
     */
    public static final class FloatCollector implements IForEachRef.IForEach<Float>, IFloatForEach {
        public float[] Values;
        public int Index;

        public FloatCollector(float[] values) {
            this.Values = values;
            this.Index = 0;
        }

        @Override
        public void LoopBody(Float value) {
            LoopBody(value.floatValue());
        }

        @Override
        public void LoopBody(float value) {
            Values[Index++] = value;
        }
    }
}
