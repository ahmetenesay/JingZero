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
package net.chiretallyn.bepu.physics.constraints;

/**
 * Marks a type as determining the integration mode for a solver batch.
 * <p>Source: {@code BepuPhysics/Constraints/IBatchIntegrationMode.cs}</p>
 */
public interface IBatchIntegrationMode {

    /**
     * Marks a type as determining whether pose integration should be performed on bodies within the constraint batch.
     */
    interface IBatchPoseIntegrationAllowed {
    }

    /**
     * The batch was determined to have only constraints with integration responsibilities.
     */
    final class BatchShouldAlwaysIntegrate implements IBatchIntegrationMode {
        public static final BatchShouldAlwaysIntegrate INSTANCE = new BatchShouldAlwaysIntegrate();
    }

    /**
     * The batch was determined to have no constraints with integration responsibilities.
     */
    final class BatchShouldNeverIntegrate implements IBatchIntegrationMode {
        public static final BatchShouldNeverIntegrate INSTANCE = new BatchShouldNeverIntegrate();
    }

    /**
     * The batch was determined to have some constraints with integration responsibilities.
     */
    final class BatchShouldConditionallyIntegrate implements IBatchIntegrationMode {
        public static final BatchShouldConditionallyIntegrate INSTANCE = new BatchShouldConditionallyIntegrate();
    }

    /**
     * Marks a batch as integrating poses for any bodies with integration responsibility.
     */
    final class AllowPoseIntegration implements IBatchPoseIntegrationAllowed {
        public static final AllowPoseIntegration INSTANCE = new AllowPoseIntegration();
    }

    /**
     * Marks a batch as not integrating poses for any bodies within the constraint batch.
     */
    final class DisallowPoseIntegration implements IBatchPoseIntegrationAllowed {
        public static final DisallowPoseIntegration INSTANCE = new DisallowPoseIntegration();
    }
}
