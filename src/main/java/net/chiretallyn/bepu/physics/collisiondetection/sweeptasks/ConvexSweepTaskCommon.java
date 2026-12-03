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
package net.chiretallyn.bepu.physics.collisiondetection.sweeptasks;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.BodyVelocity;
import net.chiretallyn.bepu.physics.PoseIntegration;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.RigidPoseWide;
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.SweepTaskRegistry;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Common wide-SIMD conservative advancement sweep framework for convex-convex shape pairs.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/ConvexSweepTaskCommon.cs}</p>
 */
public final class ConvexSweepTaskCommon {
    private ConvexSweepTaskCommon() {
    }

    @SuppressWarnings("unchecked")
    private static <TShape extends IConvexShape, TShapeWide extends IShapeWide<TShape>> TShapeWide createWideShape(int typeId) {
        return switch (typeId) {
            case Sphere.Id -> (TShapeWide) new Sphere.SphereWide();
            case Capsule.Id -> (TShapeWide) new Capsule.CapsuleWide();
            case Box.Id -> (TShapeWide) new Box.BoxWide();
            case Triangle.Id -> (TShapeWide) new Triangle.TriangleWide();
            case Cylinder.Id -> (TShapeWide) new Cylinder.CylinderWide();
            case ConvexHull.Id -> (TShapeWide) new ConvexHull.ConvexHullWide();
            default -> throw new IllegalArgumentException("Unsupported convex shape typeId for sweep: " + typeId);
        };
    }

    /**
     * Creates a {@link ConvexPairSweepTask} for the given shape type IDs and distance tester.
     */
    public static <TShapeA extends IConvexShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IConvexShape, TShapeWideB extends IShapeWide<TShapeB>>
    ConvexPairSweepTask<TShapeA, TShapeWideA, TShapeB, TShapeWideB> createPairTask(
            int shapeTypeIdA, int shapeTypeIdB, IPairDistanceTester<TShapeWideA, TShapeWideB> distanceTester) {
        return new ConvexPairSweepTask<>(shapeTypeIdA, shapeTypeIdB, distanceTester);
    }

    private static boolean getSphereCastInterval(Vector3 origin, Vector3 direction, float radius, float[] t01Out) {
        float dLength = direction.Length();
        if (dLength == 0f) {
            t01Out[0] = 0f;
            t01Out[1] = Float.MAX_VALUE;
            return origin.LengthSquared() <= radius * radius;
        }
        float invDLength = 1f / dLength;
        Vector3 d = direction.scale(invDLength);
        float tOffset = -Vector3.Dot(origin, d) - radius;
        if (tOffset < 0f) tOffset = 0f;
        Vector3 o = origin.add(d.scale(tOffset));
        float b = Vector3.Dot(o, d);
        float c = Vector3.Dot(o, o) - radius * radius;
        if (b > 0f && c > 0f) {
            t01Out[0] = 0f;
            t01Out[1] = 0f;
            return false;
        }
        float discriminant = b * b - c;
        if (discriminant < 0f) {
            t01Out[0] = 0f;
            t01Out[1] = 0f;
            return false;
        }
        float intervalRadius = (float) Math.sqrt(discriminant);
        t01Out[0] = (tOffset - intervalRadius - b) * invDLength;
        t01Out[1] = (tOffset + intervalRadius - b) * invDLength;
        return true;
    }

    private static FloatVector getSampleTimes(float t0, float t1) {
        float[] samples = new float[BepuSimd.VECTOR_WIDTH];
        float spacing = (t1 - t0) * (1f / (BepuSimd.VECTOR_WIDTH - 1));
        for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
            samples[i] = t0 + i * spacing;
        }
        return FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, samples, 0);
    }

    /**
     * Computes wide SIMD separation distances, closest points, and normals between two convex shapes.
     */
    public interface IPairDistanceTester<TShapeWideA, TShapeWideB> {
        void Test(TShapeWideA a, TShapeWideB b, Vector3Wide offsetB,
                  QuaternionWide orientationA, QuaternionWide orientationB,
                  IntVector inactiveLanes, DistanceResult out);
    }

    private interface ISweepModifier {
        boolean getSphereCastInterval(
                Vector3 offsetB, Vector3 linearVelocityB, float maximumT, float maximumRadiusA, float maximumRadiusB,
                Quaternion orientationA, Vector3 angularVelocityA, float angularSpeedA,
                Quaternion orientationB, Vector3 angularVelocityB, float angularSpeedB,
                SweepTaskRegistry.SweepResult out);

        FloatVector constructSamples(
                float t0, float t1, Vector3Wide linearB, Vector3Wide angularA, Vector3Wide angularB,
                Vector3Wide initialOffsetB, QuaternionWide initialOrientationA, QuaternionWide initialOrientationB,
                Vector3Wide sampleOffsetB, QuaternionWide sampleOrientationA, QuaternionWide sampleOrientationB);

        void getNonlinearVelocityContribution(
                Vector3Wide normal, FloatVector[] out4);

        Vector3 adjustHitLocation(Quaternion initialOrientationA, BodyVelocity velocityA, float t0, Vector3 hitLocation);
    }

    /**
     * Output container for {@link IPairDistanceTester#Test}.
     */
    public static final class DistanceResult {
        public final Vector3Wide ClosestA = new Vector3Wide();
        public final Vector3Wide Normal = new Vector3Wide();
        public IntVector Intersected = BepuSimd.ZERO_I;
        public FloatVector Distance = BepuSimd.ZERO_F;
    }

    private static final class UnoffsetSweep implements ISweepModifier {
        @Override
        public Vector3 adjustHitLocation(Quaternion initialOrientationA, BodyVelocity velocityA, float t0, Vector3 hitLocation) {
            return hitLocation.add(velocityA.Linear.scale(t0));
        }

        @Override
        public FloatVector constructSamples(
                float t0, float t1, Vector3Wide linearB, Vector3Wide angularA, Vector3Wide angularB,
                Vector3Wide initialOffsetB, QuaternionWide initialOrientationA, QuaternionWide initialOrientationB,
                Vector3Wide sampleOffsetB, QuaternionWide sampleOrientationA, QuaternionWide sampleOrientationB) {
            FloatVector samples = getSampleTimes(t0, t1);
            Vector3Wide disp = new Vector3Wide();
            Vector3Wide.Scale(linearB, samples, disp);
            Vector3Wide.Add(initialOffsetB, disp, sampleOffsetB);
            FloatVector halfSamples = samples.mul(0.5f);
            PoseIntegration.Integrate(initialOrientationA, angularA, halfSamples, sampleOrientationA);
            PoseIntegration.Integrate(initialOrientationB, angularB, halfSamples, sampleOrientationB);
            return samples;
        }

        @Override
        public boolean getSphereCastInterval(
                Vector3 offsetB, Vector3 linearVelocityB, float maximumT, float maximumRadiusA, float maximumRadiusB,
                Quaternion orientationA, Vector3 angularVelocityA, float angularSpeedA,
                Quaternion orientationB, Vector3 angularVelocityB, float angularSpeedB,
                SweepTaskRegistry.SweepResult out) {
            float[] t01 = new float[2];
            boolean hit = ConvexSweepTaskCommon.getSphereCastInterval(offsetB, linearVelocityB, maximumRadiusA + maximumRadiusB, t01);
            out.T0 = t01[0];
            out.T1 = t01[1];
            Vector3 loc = offsetB.add(linearVelocityB.scale(t01[0]));
            float len = loc.Length();
            out.HitNormal = len > 1e-15f ? loc.scale(-1f / len) : new Vector3(0f, 1f, 0f);
            out.HitLocation = loc.add(out.HitNormal.scale(maximumRadiusB));
            return hit;
        }

        @Override
        public void getNonlinearVelocityContribution(Vector3Wide normal, FloatVector[] out4) {
            out4[0] = BepuSimd.ZERO_F;
            out4[1] = BepuSimd.ZERO_F;
            out4[2] = BepuSimd.ZERO_F;
            out4[3] = BepuSimd.ZERO_F;
        }
    }

    private static final class OffsetSweep implements ISweepModifier {
        final RigidPose LocalPoseA;
        final RigidPose LocalPoseB;
        float TangentSpeedA;
        float TangentSpeedB;
        float TwiceRadiusA;
        float TwiceRadiusB;
        Vector3 AngularVelocityDirectionA = Vector3.Zero();
        Vector3 AngularVelocityDirectionB = Vector3.Zero();

        OffsetSweep(RigidPose localPoseA, RigidPose localPoseB) {
            this.LocalPoseA = localPoseA;
            this.LocalPoseB = localPoseB;
        }

        @Override
        public Vector3 adjustHitLocation(Quaternion initialOrientationA, BodyVelocity velocityA, float t0, Vector3 hitLocation) {
            RigidPose initPose = new RigidPose(Vector3.Zero(), initialOrientationA);
            RigidPose integrated = new RigidPose();
            PoseIntegration.Integrate(initPose, velocityA, t0, integrated);
            Vector3 childOffset = new Vector3();
            QuaternionEx.Transform(LocalPoseA.Position, integrated.Orientation, childOffset);
            return hitLocation.add(integrated.Position).add(childOffset);
        }

        @Override
        public FloatVector constructSamples(
                float t0, float t1, Vector3Wide linearB, Vector3Wide angularA, Vector3Wide angularB,
                Vector3Wide initialOffsetB, QuaternionWide initialOrientationA, QuaternionWide initialOrientationB,
                Vector3Wide sampleOffsetB, QuaternionWide sampleOrientationA, QuaternionWide sampleOrientationB) {
            FloatVector samples = getSampleTimes(t0, t1);
            Vector3Wide disp = new Vector3Wide();
            Vector3Wide.Scale(linearB, samples, disp);
            Vector3Wide.Add(initialOffsetB, disp, sampleOffsetB);

            FloatVector halfSamples = samples.mul(0.5f);
            RigidPoseWide localPosesA = new RigidPoseWide();
            RigidPoseWide.Broadcast(LocalPoseA, localPosesA);
            QuaternionWide integratedA = new QuaternionWide();
            PoseIntegration.Integrate(initialOrientationA, angularA, halfSamples, integratedA);
            Vector3Wide childPosA = new Vector3Wide();
            Compound.GetRotatedChildPose(localPosesA, integratedA, childPosA, sampleOrientationA);

            RigidPoseWide localPosesB = new RigidPoseWide();
            RigidPoseWide.Broadcast(LocalPoseB, localPosesB);
            QuaternionWide integratedB = new QuaternionWide();
            PoseIntegration.Integrate(initialOrientationB, angularB, halfSamples, integratedB);
            Vector3Wide childPosB = new Vector3Wide();
            Compound.GetRotatedChildPose(localPosesB, integratedB, childPosB, sampleOrientationB);

            Vector3Wide netOffsetB = new Vector3Wide();
            Vector3Wide.Subtract(childPosB, childPosA, netOffsetB);
            Vector3Wide.Add(sampleOffsetB, netOffsetB, sampleOffsetB);
            return samples;
        }

        @Override
        public boolean getSphereCastInterval(
                Vector3 offsetB, Vector3 linearVelocityB, float maximumT, float maximumRadiusA, float maximumRadiusB,
                Quaternion orientationA, Vector3 angularVelocityA, float angularSpeedA,
                Quaternion orientationB, Vector3 angularVelocityB, float angularSpeedB,
                SweepTaskRegistry.SweepResult out) {
            Vector3 rA = new Vector3(), rB = new Vector3();
            QuaternionEx.TransformWithoutOverlap(LocalPoseA.Position, orientationA, rA);
            TangentSpeedA = Vector3.Cross(rA, angularVelocityA).Length();
            QuaternionEx.TransformWithoutOverlap(LocalPoseB.Position, orientationB, rB);
            TangentSpeedB = Vector3.Cross(rB, angularVelocityB).Length();
            TwiceRadiusA = 2f * LocalPoseA.Position.Length();
            TwiceRadiusB = 2f * LocalPoseB.Position.Length();
            AngularVelocityDirectionA = angularSpeedA > 1e-8f ? angularVelocityA.scale(1f / angularSpeedA) : Vector3.Zero();
            AngularVelocityDirectionB = angularSpeedB > 1e-8f ? angularVelocityB.scale(1f / angularSpeedB) : Vector3.Zero();
            float nonlinearExpansion = Math.min(maximumT * (TangentSpeedA + TangentSpeedB), TwiceRadiusA + TwiceRadiusB);
            Vector3 offsetBWithChild = offsetB.add(rB).subtract(rA);
            float[] t01 = new float[2];
            boolean hit = ConvexSweepTaskCommon.getSphereCastInterval(offsetBWithChild, linearVelocityB,
                    maximumRadiusA + maximumRadiusB + nonlinearExpansion, t01);
            out.T0 = t01[0];
            out.T1 = t01[1];
            Vector3 loc = offsetBWithChild.add(linearVelocityB.scale(t01[0]));
            float len = loc.Length();
            out.HitNormal = len > 1e-15f ? loc.scale(-1f / len) : new Vector3(0f, 1f, 0f);
            out.HitLocation = loc.add(out.HitNormal.scale(maximumRadiusB + nonlinearExpansion));
            return hit;
        }

        @Override
        public void getNonlinearVelocityContribution(Vector3Wide normal, FloatVector[] out4) {
            Vector3Wide dirA = new Vector3Wide(), dirB = new Vector3Wide();
            Vector3Wide.Broadcast(AngularVelocityDirectionA, dirA);
            Vector3Wide.Broadcast(AngularVelocityDirectionB, dirB);
            FloatVector dotA = Vector3Wide.Dot(normal, dirA);
            FloatVector dotB = Vector3Wide.Dot(normal, dirB);
            FloatVector scaleA = BepuSimd.ONE_F.sub(dotA.mul(dotA)).max(BepuSimd.ZERO_F).sqrt();
            FloatVector scaleB = BepuSimd.ONE_F.sub(dotB.mul(dotB)).max(BepuSimd.ZERO_F).sqrt();
            out4[0] = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, TangentSpeedA).mul(scaleA);
            out4[1] = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, TwiceRadiusA).mul(scaleA);
            out4[2] = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, TangentSpeedB).mul(scaleB);
            out4[3] = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, TwiceRadiusB).mul(scaleB);
        }
    }

    /**
     * Sweep task executing conservative advancement between two convex shapes.
     */
    public static final class ConvexPairSweepTask<TShapeA extends IConvexShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IConvexShape, TShapeWideB extends IShapeWide<TShapeB>> extends SweepTaskRegistry.SweepTask {

        private final IPairDistanceTester<TShapeWideA, TShapeWideB> pairTester;

        public ConvexPairSweepTask(int typeIdA, int typeIdB, IPairDistanceTester<TShapeWideA, TShapeWideB> pairTester) {
            this.ShapeTypeIndexA = typeIdA;
            this.ShapeTypeIndexB = typeIdB;
            this.pairTester = pairTester;
        }

        @Override
        protected boolean PreorderedTypeSweep(
                Object shapeDataA, RigidPose localPoseA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, RigidPose localPoseB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                SweepTaskRegistry.SweepResult out) {
            OffsetSweep modifier = new OffsetSweep(localPoseA, localPoseB);
            return executeSweep(shapeDataA, orientationA, velocityA, shapeDataB, offsetB, orientationB, velocityB,
                    maximumT, minimumProgression, convergenceThreshold, maximumIterationCount, modifier, out);
        }

        @Override
        protected boolean PreorderedTypeSweep(
                Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                boolean flipRequired, SweepTaskRegistry.ISweepFilter filter, Shapes shapes,
                SweepTaskRegistry sweepTasks, BufferPool pool, SweepTaskRegistry.SweepResult out) {
            UnoffsetSweep modifier = new UnoffsetSweep();
            return executeSweep(shapeDataA, orientationA, velocityA, shapeDataB, offsetB, orientationB, velocityB,
                    maximumT, minimumProgression, convergenceThreshold, maximumIterationCount, modifier, out);
        }

        @SuppressWarnings("unchecked")
        private boolean executeSweep(
                Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                ISweepModifier sweepModifier, SweepTaskRegistry.SweepResult out) {
            TShapeA shapeA = (TShapeA) shapeDataA;
            TShapeB shapeB = (TShapeB) shapeDataB;
            TShapeWideA wideA = createWideShape(ShapeTypeIndexA);
            TShapeWideB wideB = createWideShape(ShapeTypeIndexB);
            wideA.Broadcast(shapeA);
            wideB.Broadcast(shapeB);

            Vector3 linearVelocityB = velocityB.Linear.subtract(velocityA.Linear);
            float[] maxRadA = new float[1], maxAngExpA = new float[1];
            float[] maxRadB = new float[1], maxAngExpB = new float[1];
            shapeA.ComputeAngularExpansionData(maxRadA, maxAngExpA);
            shapeB.ComputeAngularExpansionData(maxRadB, maxAngExpB);
            float angularSpeedA = velocityA.Angular.Length();
            float angularSpeedB = velocityB.Angular.Length();

            if (!sweepModifier.getSphereCastInterval(
                    offsetB, linearVelocityB, maximumT, maxRadA[0], maxRadB[0],
                    orientationA, velocityA.Angular, angularSpeedA,
                    orientationB, velocityB.Angular, angularSpeedB, out)
                    || out.T0 > maximumT || out.T1 < 0f) {
                out.HitLocation = Vector3.Zero();
                out.HitNormal = Vector3.Zero();
                return false;
            }
            float t0 = Math.max(0f, out.T0);
            float t1 = Math.min(maximumT, out.T1);
            Vector3 hitNormal = out.HitNormal;
            Vector3 hitLocation = out.HitLocation;

            FloatVector tangentSpeedA = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, maxRadA[0] * angularSpeedA);
            FloatVector tangentSpeedB = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, maxRadB[0] * angularSpeedB);
            FloatVector maxAngularExpansionA = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, maxAngExpA[0]);
            FloatVector maxAngularExpansionB = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, maxAngExpB[0]);

            Vector3Wide initialOffsetB = new Vector3Wide();
            Vector3Wide.Broadcast(offsetB, initialOffsetB);
            QuaternionWide initialOrientationA = new QuaternionWide(), initialOrientationB = new QuaternionWide();
            QuaternionWide.Broadcast(orientationA, initialOrientationA);
            QuaternionWide.Broadcast(orientationB, initialOrientationB);
            Vector3Wide wideLinearVelocityB = new Vector3Wide(), wideAngularA = new Vector3Wide(), wideAngularB = new Vector3Wide();
            Vector3Wide.Broadcast(linearVelocityB, wideLinearVelocityB);
            Vector3Wide.Broadcast(velocityA.Angular, wideAngularA);
            Vector3Wide.Broadcast(velocityB.Angular, wideAngularB);

            Vector3Wide sampleOffsetB = new Vector3Wide();
            QuaternionWide sampleOriA = new QuaternionWide(), sampleOriB = new QuaternionWide();
            FloatVector minimumProgressionWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, minimumProgression);
            FloatVector divGuard = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);

            float next0 = t0;
            float next1 = t1;
            FloatVector samples = sweepModifier.constructSamples(t0, t1,
                    wideLinearVelocityB, wideAngularA, wideAngularB,
                    initialOffsetB, initialOrientationA, initialOrientationB,
                    sampleOffsetB, sampleOriA, sampleOriB);

            boolean intersectionEncountered = false;
            int iterationIndex = 0;
            DistanceResult distRes = new DistanceResult();
            FloatVector[] nonlin = new FloatVector[4];

            while (true) {
                pairTester.Test(wideA, wideB, sampleOffsetB, sampleOriA, sampleOriB, BepuSimd.ZERO_I, distRes);
                IntVector intersections = distRes.Intersected;
                FloatVector distances = distRes.Distance;
                Vector3Wide closestA = distRes.ClosestA;
                Vector3Wide normals = distRes.Normal;

                FloatVector linVelAlongNormal = Vector3Wide.Dot(normals, wideLinearVelocityB);
                sweepModifier.getNonlinearVelocityContribution(normals, nonlin);

                FloatVector aWorst = distances.sub(maxAngularExpansionA).sub(nonlin[1]).max(BepuSimd.ZERO_F);
                FloatVector angDispB = maxAngularExpansionB.add(nonlin[3]);
                FloatVector bWorst = distances.sub(angDispB).max(BepuSimd.ZERO_F);
                FloatVector bothWorst = aWorst.sub(angDispB).max(BepuSimd.ZERO_F);

                FloatVector bothNext = bothWorst.div(linVelAlongNormal.max(divGuard));
                FloatVector angContribA = nonlin[0].add(tangentSpeedA);
                FloatVector angContribB = nonlin[2].add(tangentSpeedB);
                FloatVector aNext = aWorst.div(linVelAlongNormal.add(angContribB).max(divGuard));
                FloatVector bNext = bWorst.div(linVelAlongNormal.add(angContribA).max(divGuard));
                FloatVector bestNext = distances.div(linVelAlongNormal.add(angContribA).add(angContribB).max(divGuard));
                FloatVector timeToNext = bothNext.max(aNext).max(bNext.max(bestNext));

                FloatVector aPrev = aWorst.div(angContribB.sub(linVelAlongNormal).max(divGuard));
                FloatVector bPrev = bWorst.div(angContribA.sub(linVelAlongNormal).max(divGuard));
                FloatVector bestPrev = distances.div(angContribA.add(angContribB).sub(linVelAlongNormal).max(divGuard));
                FloatVector timeToPrev = bothNext.neg().max(aPrev).max(bPrev.max(bestPrev));

                FloatVector safeStart = samples.sub(timeToPrev);
                FloatVector safeEnd = samples.add(timeToNext);
                FloatVector forcedEnd = samples.add(timeToNext.max(minimumProgressionWide));

                if (intersections.lane(0) < 0) {
                    next1 = samples.lane(0);
                    intersectionEncountered = true;
                } else {
                    int firstIntersecting = BepuSimd.VECTOR_WIDTH;
                    for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
                        if (intersections.lane(i) < 0) {
                            firstIntersecting = i;
                            next1 = samples.lane(i);
                            intersectionEncountered = true;
                            break;
                        }
                    }
                    int lastSafe = 0;
                    for (int i = 0; i < firstIntersecting; ++i) {
                        lastSafe = i;
                        if (i + 1 < firstIntersecting && safeStart.lane(i + 1) > forcedEnd.lane(i)) {
                            break;
                        }
                    }
                    next0 = safeEnd.lane(lastSafe);
                    hitNormal = new Vector3(normals.X.lane(lastSafe), normals.Y.lane(lastSafe), normals.Z.lane(lastSafe));
                    hitLocation = new Vector3(closestA.X.lane(lastSafe), closestA.Y.lane(lastSafe), closestA.Z.lane(lastSafe));

                    if (!intersectionEncountered) {
                        for (int i = BepuSimd.VECTOR_WIDTH - 1; i >= 0; --i) {
                            next1 = safeStart.lane(i);
                            if (i > 0 && forcedEnd.lane(i - 1) < next1) {
                                break;
                            }
                        }
                    }
                }

                float sample0 = t0 + minimumProgression;
                float sample1 = t1 - minimumProgression;
                float prevSpan = t1 - t0;
                t0 += (next0 - t0) * 0.9999f;
                t1 = next1;

                float span = t1 - t0;
                if (span < 0f
                        || (intersectionEncountered && span < convergenceThreshold)
                        || span >= prevSpan
                        || ++iterationIndex >= maximumIterationCount) {
                    break;
                }

                if (sample0 < t0) sample0 = t0;
                else if (sample0 > t1) sample0 = t1;
                if (sample1 < t0) sample1 = t0;
                else if (sample1 > t1) sample1 = t1;

                float minSpan = minimumProgression * (BepuSimd.VECTOR_WIDTH - 1);
                float sampleSpan = sample1 - sample0;
                if (sampleSpan < minSpan) {
                    sample0 -= (minSpan - sampleSpan);
                    if (sample0 < t0) sample0 = t0;
                    sampleSpan = sample1 - sample0;
                    if (sampleSpan < minSpan) {
                        sample1 += Math.min(minSpan - sampleSpan, (t1 - sample1) * 0.5f);
                    }
                }

                samples = sweepModifier.constructSamples(sample0, sample1,
                        wideLinearVelocityB, wideAngularA, wideAngularB,
                        initialOffsetB, initialOrientationA, initialOrientationB,
                        sampleOffsetB, sampleOriA, sampleOriB);
            }

            out.T0 = t0;
            out.T1 = t1;
            out.HitNormal = hitNormal;
            out.HitLocation = sweepModifier.adjustHitLocation(orientationA, velocityA, t0, hitLocation);
            return intersectionEncountered;
        }
    }
}
