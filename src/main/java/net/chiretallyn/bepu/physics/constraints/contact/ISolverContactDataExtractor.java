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
package net.chiretallyn.bepu.physics.constraints.contact;

import net.chiretallyn.bepu.physics.BodyHandle;

/**
 * Callbacks for direct references to the solver's contact constraint data.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/ISolverContactDataExtractor.cs}</p>
 */
public interface ISolverContactDataExtractor {
    /**
     * Provides a reference to a convex one body contact constraint.
     */
    void ConvexOneBody(BodyHandle bodyHandle, ContactConvexCommon.IConvexContactPrestep prestep,
                       ContactConvexCommon.IConvexContactAccumulatedImpulses impulses);

    /**
     * Provides a reference to a convex two body contact constraint.
     */
    void ConvexTwoBody(BodyHandle bodyHandleA, BodyHandle bodyHandleB, ContactConvexCommon.ITwoBodyConvexContactPrestep prestep,
                       ContactConvexCommon.IConvexContactAccumulatedImpulses impulses);

    /**
     * Provides a reference to a nonconvex one body contact constraint.
     */
    void NonconvexOneBody(BodyHandle bodyHandle, ContactNonconvexCommon.INonconvexContactPrestep prestep,
                          ContactNonconvexCommon.INonconvexContactAccumulatedImpulses impulses);

    /**
     * Provides a reference to a nonconvex two body contact constraint.
     */
    void NonconvexTwoBody(BodyHandle bodyHandleA, BodyHandle bodyHandleB, ContactNonconvexCommon.ITwoBodyNonconvexContactPrestep prestep,
                          ContactNonconvexCommon.INonconvexContactAccumulatedImpulses impulses);

    /**
     * Callbacks for direct references to the solver's contact constraint data. Includes only prestep and impulse data.
     */
    interface ISolverContactPrestepAndImpulsesExtractor {
        void ConvexOneBody(ContactConvexCommon.IConvexContactPrestep prestep,
                           ContactConvexCommon.IConvexContactAccumulatedImpulses impulses);

        void ConvexTwoBody(ContactConvexCommon.ITwoBodyConvexContactPrestep prestep,
                           ContactConvexCommon.IConvexContactAccumulatedImpulses impulses);

        void NonconvexOneBody(ContactNonconvexCommon.INonconvexContactPrestep prestep,
                              ContactNonconvexCommon.INonconvexContactAccumulatedImpulses impulses);

        void NonconvexTwoBody(ContactNonconvexCommon.ITwoBodyNonconvexContactPrestep prestep,
                              ContactNonconvexCommon.INonconvexContactAccumulatedImpulses impulses);
    }
}
