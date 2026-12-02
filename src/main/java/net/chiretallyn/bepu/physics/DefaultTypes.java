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

import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.*;
import net.chiretallyn.bepu.physics.collisiondetection.sweeptasks.*;
import net.chiretallyn.bepu.physics.constraints.*;
import net.chiretallyn.bepu.physics.constraints.contact.*;

/**
 * Helper class to register the default types within a simulation instance.
 * <p>Source: {@code BepuPhysics/DefaultTypes.cs}</p>
 */
public final class DefaultTypes {
    private DefaultTypes() {
    }

    /**
     * Registers the set of constraints that are packaged in the engine.
     *
     * @param solver      Solver to register constraint type processors with.
     * @param narrowPhase Narrow phase to register contact constraint accessors with.
     */
    public static void RegisterDefaults(Solver solver, NarrowPhase narrowPhase) {
        solver.Register(new BallSocket());
        solver.Register(new AngularHinge());
        solver.Register(new AngularSwivelHinge());
        solver.Register(new SwingLimit());
        solver.Register(new TwistServo());
        solver.Register(new TwistLimit());
        solver.Register(new TwistMotor());
        solver.Register(new AngularServo());
        solver.Register(new AngularMotor());
        solver.Register(new Weld());
        solver.Register(new VolumeConstraint());
        solver.Register(new DistanceServo());
        solver.Register(new DistanceLimit());
        solver.Register(new CenterDistanceConstraint());
        solver.Register(new AreaConstraint());
        solver.Register(new PointOnLineServo());
        solver.Register(new LinearAxisServo());
        solver.Register(new LinearAxisMotor());
        solver.Register(new LinearAxisLimit());
        solver.Register(new AngularAxisMotor());
        solver.Register(new OneBodyAngularServo());
        solver.Register(new OneBodyAngularMotor());
        solver.Register(new OneBodyLinearServo());
        solver.Register(new OneBodyLinearMotor());
        solver.Register(new SwivelHinge());
        solver.Register(new Hinge());
        solver.Register(new BallSocketMotor());
        solver.Register(new BallSocketServo());
        solver.Register(new AngularAxisGearMotor());
        solver.Register(new CenterDistanceLimit());

        solver.Register(new ContactConvexTypes.Contact1OneBody());
        solver.Register(new ContactConvexTypes.Contact2OneBody());
        solver.Register(new ContactConvexTypes.Contact3OneBody());
        solver.Register(new ContactConvexTypes.Contact4OneBody());
        solver.Register(new ContactConvexTypes.Contact1());
        solver.Register(new ContactConvexTypes.Contact2());
        solver.Register(new ContactConvexTypes.Contact3());
        solver.Register(new ContactConvexTypes.Contact4());
        solver.Register(new ContactNonconvexTypes.Contact2NonconvexOneBody());
        solver.Register(new ContactNonconvexTypes.Contact3NonconvexOneBody());
        solver.Register(new ContactNonconvexTypes.Contact4NonconvexOneBody());
        solver.Register(new ContactNonconvexTypes.Contact2Nonconvex());
        solver.Register(new ContactNonconvexTypes.Contact3Nonconvex());
        solver.Register(new ContactNonconvexTypes.Contact4Nonconvex());

        if (narrowPhase != null) {
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createNonconvexTwoBody(4));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createNonconvexTwoBody(3));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createNonconvexTwoBody(2));

            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createNonconvexOneBody(4));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createNonconvexOneBody(3));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createNonconvexOneBody(2));

            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexTwoBody(4));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexTwoBody(3));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexTwoBody(2));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexTwoBody(1));

            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexOneBody(4));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexOneBody(3));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexOneBody(2));
            narrowPhase.RegisterContactConstraintAccessor(ContactConstraintAccessor.createConvexOneBody(1));
        }
    }

    /**
     * Creates a task registry containing the default collision pair types.
     *
     * @return Populated collision task registry.
     */
    public static CollisionTaskRegistry CreateDefaultCollisionTaskRegistry() {
        CollisionTaskRegistry defaultTaskRegistry = new CollisionTaskRegistry();

        // Sphere pairs
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Sphere.Id, Sphere.Id, Sphere.CODEC, Sphere.CODEC, Sphere.SphereWide::new, Sphere.SphereWide::new, new SpherePairTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Sphere.Id, Capsule.Id, Sphere.CODEC, Capsule.CODEC, Sphere.SphereWide::new, Capsule.CapsuleWide::new, new SphereCapsuleTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Sphere.Id, Box.Id, Sphere.CODEC, Box.CODEC, Sphere.SphereWide::new, Box.BoxWide::new, new SphereBoxTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Sphere.Id, Triangle.Id, Sphere.CODEC, Triangle.CODEC, Sphere.SphereWide::new, Triangle.TriangleWide::new, new SphereTriangleTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Sphere.Id, Cylinder.Id, Sphere.CODEC, Cylinder.CODEC, Sphere.SphereWide::new, Cylinder.CylinderWide::new, new SphereCylinderTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Sphere.Id, ConvexHull.Id, Sphere.CODEC, ConvexHull.CODEC, Sphere.SphereWide::new, ConvexHull.ConvexHullWide::new, new SphereConvexHullTester()));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Sphere.Id, Compound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Sphere.Id, BigCompound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Sphere.Id, Mesh.Id, true));

        // Capsule pairs
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Capsule.Id, Capsule.Id, Capsule.CODEC, Capsule.CODEC, Capsule.CapsuleWide::new, Capsule.CapsuleWide::new, new CapsulePairTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Capsule.Id, Box.Id, Capsule.CODEC, Box.CODEC, Capsule.CapsuleWide::new, Box.BoxWide::new, new CapsuleBoxTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Capsule.Id, Triangle.Id, Capsule.CODEC, Triangle.CODEC, Capsule.CapsuleWide::new, Triangle.TriangleWide::new, new CapsuleTriangleTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Capsule.Id, Cylinder.Id, Capsule.CODEC, Cylinder.CODEC, Capsule.CapsuleWide::new, Cylinder.CylinderWide::new, new CapsuleCylinderTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Capsule.Id, ConvexHull.Id, Capsule.CODEC, ConvexHull.CODEC, Capsule.CapsuleWide::new, ConvexHull.ConvexHullWide::new, new CapsuleConvexHullTester()));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Capsule.Id, Compound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Capsule.Id, BigCompound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Capsule.Id, Mesh.Id, true));

        // Box pairs
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Box.Id, Box.Id, Box.CODEC, Box.CODEC, Box.BoxWide::new, Box.BoxWide::new, new BoxPairTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Box.Id, Triangle.Id, Box.CODEC, Triangle.CODEC, Box.BoxWide::new, Triangle.TriangleWide::new, new BoxTriangleTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Box.Id, Cylinder.Id, Box.CODEC, Cylinder.CODEC, Box.BoxWide::new, Cylinder.CylinderWide::new, new BoxCylinderTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Box.Id, ConvexHull.Id, Box.CODEC, ConvexHull.CODEC, Box.BoxWide::new, ConvexHull.ConvexHullWide::new, new BoxConvexHullTester()));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Box.Id, Compound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Box.Id, BigCompound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Box.Id, Mesh.Id, true));

        // Triangle pairs
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Triangle.Id, Triangle.Id, Triangle.CODEC, Triangle.CODEC, Triangle.TriangleWide::new, Triangle.TriangleWide::new, new TrianglePairTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Triangle.Id, Cylinder.Id, Triangle.CODEC, Cylinder.CODEC, Triangle.TriangleWide::new, Cylinder.CylinderWide::new, new TriangleCylinderTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Triangle.Id, ConvexHull.Id, Triangle.CODEC, ConvexHull.CODEC, Triangle.TriangleWide::new, ConvexHull.ConvexHullWide::new, new TriangleConvexHullTester()));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Triangle.Id, Compound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Triangle.Id, BigCompound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Triangle.Id, Mesh.Id, true));

        // Cylinder pairs
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Cylinder.Id, Cylinder.Id, Cylinder.CODEC, Cylinder.CODEC, Cylinder.CylinderWide::new, Cylinder.CylinderWide::new, new CylinderPairTester()));
        defaultTaskRegistry.Register(ConvexCollisionTask.create(Cylinder.Id, ConvexHull.Id, Cylinder.CODEC, ConvexHull.CODEC, Cylinder.CylinderWide::new, ConvexHull.ConvexHullWide::new, new CylinderConvexHullTester()));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Cylinder.Id, Compound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Cylinder.Id, BigCompound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(Cylinder.Id, Mesh.Id, true));

        // ConvexHull pairs
        defaultTaskRegistry.Register(ConvexCollisionTask.create(ConvexHull.Id, ConvexHull.Id, ConvexHull.CODEC, ConvexHull.CODEC, ConvexHull.ConvexHullWide::new, ConvexHull.ConvexHullWide::new, new ConvexHullPairTester()));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(ConvexHull.Id, Compound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(ConvexHull.Id, BigCompound.Id, false));
        defaultTaskRegistry.Register(ConvexCompoundCollisionTask.create(ConvexHull.Id, Mesh.Id, true));

        // Compound / Mesh pairs
        defaultTaskRegistry.Register(CompoundPairCollisionTask.create(Compound.Id, Compound.Id, false, false));
        defaultTaskRegistry.Register(CompoundPairCollisionTask.create(Compound.Id, BigCompound.Id, false, false));
        defaultTaskRegistry.Register(CompoundPairCollisionTask.create(Compound.Id, Mesh.Id, false, true));
        defaultTaskRegistry.Register(CompoundPairCollisionTask.create(BigCompound.Id, BigCompound.Id, false, false));
        defaultTaskRegistry.Register(CompoundPairCollisionTask.create(BigCompound.Id, Mesh.Id, false, true));
        defaultTaskRegistry.Register(CompoundPairCollisionTask.create(Mesh.Id, Mesh.Id, true, true));

        return defaultTaskRegistry;
    }

    /**
     * Creates a task registry containing the default sweep task types.
     *
     * @return Populated sweep task registry.
     */
    public static SweepTaskRegistry CreateDefaultSweepTaskRegistry() {
        SweepTaskRegistry defaultTaskRegistry = new SweepTaskRegistry();

        // Sphere sweeps
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Sphere.Id, Sphere.Id, new SpherePairDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Sphere.Id, Capsule.Id, new SphereCapsuleDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Sphere.Id, Cylinder.Id, new SphereCylinderDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Sphere.Id, Box.Id, new SphereBoxDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Sphere.Id, Triangle.Id, new SphereTriangleDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Sphere.Id, ConvexHull.Id, new GJKDistanceTester<>(new Sphere.SphereSupportFinder(), new ConvexHull.ConvexHullSupportFinder())));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Sphere.Id, Compound.Id));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Sphere.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new ConvexHomogeneousCompoundSweepTask(Sphere.Id, Mesh.Id, Triangle.Id));

        // Capsule sweeps
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Capsule.Id, Capsule.Id, new CapsulePairDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Capsule.Id, Cylinder.Id, new CapsuleCylinderDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Capsule.Id, Box.Id, new CapsuleBoxDistanceTester()));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Capsule.Id, Triangle.Id, new GJKDistanceTester<>(new Capsule.CapsuleSupportFinder(), new Triangle.TriangleSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Capsule.Id, ConvexHull.Id, new GJKDistanceTester<>(new Capsule.CapsuleSupportFinder(), new ConvexHull.ConvexHullSupportFinder())));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Capsule.Id, Compound.Id));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Capsule.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new ConvexHomogeneousCompoundSweepTask(Capsule.Id, Mesh.Id, Triangle.Id));

        // Cylinder sweeps
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Cylinder.Id, Cylinder.Id, new GJKDistanceTester<>(new Cylinder.CylinderSupportFinder(), new Cylinder.CylinderSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Cylinder.Id, Box.Id, new GJKDistanceTester<>(new Cylinder.CylinderSupportFinder(), new Box.BoxSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Cylinder.Id, Triangle.Id, new GJKDistanceTester<>(new Cylinder.CylinderSupportFinder(), new Triangle.TriangleSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Cylinder.Id, ConvexHull.Id, new GJKDistanceTester<>(new Cylinder.CylinderSupportFinder(), new ConvexHull.ConvexHullSupportFinder())));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Cylinder.Id, Compound.Id));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Cylinder.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new ConvexHomogeneousCompoundSweepTask(Cylinder.Id, Mesh.Id, Triangle.Id));

        // Box sweeps
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Box.Id, Box.Id, new GJKDistanceTester<>(new Box.BoxSupportFinder(), new Box.BoxSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Box.Id, Triangle.Id, new GJKDistanceTester<>(new Box.BoxSupportFinder(), new Triangle.TriangleSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Box.Id, ConvexHull.Id, new GJKDistanceTester<>(new Box.BoxSupportFinder(), new ConvexHull.ConvexHullSupportFinder())));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Box.Id, Compound.Id));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Box.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new ConvexHomogeneousCompoundSweepTask(Box.Id, Mesh.Id, Triangle.Id));

        // Triangle sweeps
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Triangle.Id, Triangle.Id, new GJKDistanceTester<>(new Triangle.TriangleSupportFinder(), new Triangle.TriangleSupportFinder())));
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(Triangle.Id, ConvexHull.Id, new GJKDistanceTester<>(new Triangle.TriangleSupportFinder(), new ConvexHull.ConvexHullSupportFinder())));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Triangle.Id, Compound.Id));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(Triangle.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new ConvexHomogeneousCompoundSweepTask(Triangle.Id, Mesh.Id, Triangle.Id));

        // ConvexHull sweeps
        defaultTaskRegistry.Register(ConvexSweepTaskCommon.createPairTask(ConvexHull.Id, ConvexHull.Id, new GJKDistanceTester<>(new ConvexHull.ConvexHullSupportFinder(), new ConvexHull.ConvexHullSupportFinder())));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(ConvexHull.Id, Compound.Id));
        defaultTaskRegistry.Register(new ConvexCompoundSweepTask(ConvexHull.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new ConvexHomogeneousCompoundSweepTask(ConvexHull.Id, Mesh.Id, Triangle.Id));

        // Compound sweeps
        defaultTaskRegistry.Register(new CompoundPairSweepTask(Compound.Id, Compound.Id));
        defaultTaskRegistry.Register(new CompoundPairSweepTask(Compound.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new CompoundHomogeneousCompoundSweepTask(Compound.Id, Mesh.Id, Triangle.Id));
        defaultTaskRegistry.Register(new CompoundPairSweepTask(BigCompound.Id, BigCompound.Id));
        defaultTaskRegistry.Register(new CompoundHomogeneousCompoundSweepTask(BigCompound.Id, Mesh.Id, Triangle.Id));

        return defaultTaskRegistry;
    }
}
