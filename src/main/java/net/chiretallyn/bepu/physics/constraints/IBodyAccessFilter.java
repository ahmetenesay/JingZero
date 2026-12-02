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
 * Constrains which body properties should be accessed in a body during constraint data gathering/scattering.
 * <p>Source: {@code BepuPhysics/Constraints/IBodyAccessFilter.cs}</p>
 */
public interface IBodyAccessFilter {
    boolean GatherPosition();

    boolean GatherOrientation();

    boolean GatherMass();

    boolean GatherInertiaTensor();

    boolean AccessLinearVelocity();

    boolean AccessAngularVelocity();

    final class AccessAll implements IBodyAccessFilter {
        public static final AccessAll INSTANCE = new AccessAll();

        @Override
        public boolean GatherPosition() {
            return true;
        }

        @Override
        public boolean GatherOrientation() {
            return true;
        }

        @Override
        public boolean GatherMass() {
            return true;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessNoInertia implements IBodyAccessFilter {
        public static final AccessNoInertia INSTANCE = new AccessNoInertia();

        @Override
        public boolean GatherPosition() {
            return true;
        }

        @Override
        public boolean GatherOrientation() {
            return true;
        }

        @Override
        public boolean GatherMass() {
            return false;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return false;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessNoPose implements IBodyAccessFilter {
        public static final AccessNoPose INSTANCE = new AccessNoPose();

        @Override
        public boolean GatherPosition() {
            return false;
        }

        @Override
        public boolean GatherOrientation() {
            return false;
        }

        @Override
        public boolean GatherMass() {
            return true;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessNoPosition implements IBodyAccessFilter {
        public static final AccessNoPosition INSTANCE = new AccessNoPosition();

        @Override
        public boolean GatherPosition() {
            return false;
        }

        @Override
        public boolean GatherOrientation() {
            return true;
        }

        @Override
        public boolean GatherMass() {
            return true;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessNoOrientation implements IBodyAccessFilter {
        public static final AccessNoOrientation INSTANCE = new AccessNoOrientation();

        @Override
        public boolean GatherPosition() {
            return true;
        }

        @Override
        public boolean GatherOrientation() {
            return false;
        }

        @Override
        public boolean GatherMass() {
            return true;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessOnlyVelocity implements IBodyAccessFilter {
        public static final AccessOnlyVelocity INSTANCE = new AccessOnlyVelocity();

        @Override
        public boolean GatherPosition() {
            return false;
        }

        @Override
        public boolean GatherOrientation() {
            return false;
        }

        @Override
        public boolean GatherMass() {
            return false;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return false;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessOnlyInertia implements IBodyAccessFilter {
        public static final AccessOnlyInertia INSTANCE = new AccessOnlyInertia();

        @Override
        public boolean GatherPosition() {
            return false;
        }

        @Override
        public boolean GatherOrientation() {
            return false;
        }

        @Override
        public boolean GatherMass() {
            return true;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return false;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return false;
        }
    }

    final class AccessOnlyAngular implements IBodyAccessFilter {
        public static final AccessOnlyAngular INSTANCE = new AccessOnlyAngular();

        @Override
        public boolean GatherPosition() {
            return false;
        }

        @Override
        public boolean GatherOrientation() {
            return true;
        }

        @Override
        public boolean GatherMass() {
            return false;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return false;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessOnlyAngularWithoutPose implements IBodyAccessFilter {
        public static final AccessOnlyAngularWithoutPose INSTANCE = new AccessOnlyAngularWithoutPose();

        @Override
        public boolean GatherPosition() {
            return false;
        }

        @Override
        public boolean GatherOrientation() {
            return false;
        }

        @Override
        public boolean GatherMass() {
            return false;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return true;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return false;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return true;
        }
    }

    final class AccessOnlyLinear implements IBodyAccessFilter {
        public static final AccessOnlyLinear INSTANCE = new AccessOnlyLinear();

        @Override
        public boolean GatherPosition() {
            return true;
        }

        @Override
        public boolean GatherOrientation() {
            return false;
        }

        @Override
        public boolean GatherMass() {
            return true;
        }

        @Override
        public boolean GatherInertiaTensor() {
            return false;
        }

        @Override
        public boolean AccessLinearVelocity() {
            return true;
        }

        @Override
        public boolean AccessAngularVelocity() {
            return false;
        }
    }
}
