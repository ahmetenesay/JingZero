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
package net.chiretallyn.bepu.utilities.taskscheduling;

import java.util.function.LongPredicate;

/**
 * Determines which jobs are allowed to serve a {@link TaskStack#TryPop(IJobFilter, Task)} request.
 * Includes built-in filters {@link AllowAllJobs}, {@link DelegateJobFilter}, {@link FunctionPointerJobFilter},
 * {@link MinimumTagFilter}, and {@link EqualTagFilter}.
 * <p>Source: {@code BepuUtilities/TaskScheduling/IJobFilter.cs}</p>
 */
@FunctionalInterface
public interface IJobFilter {

    /**
     * Determines whether a job with the given tag should be allowed to serve a pop request.
     *
     * @param jobTag Tag of the candidate job.
     * @return True if the job should be allowed to serve a request, false otherwise.
     */
    boolean AllowJob(long jobTag);

    /**
     * A filter that will allow pops from any jobs.
     */
    final class AllowAllJobs implements IJobFilter {
        public static final AllowAllJobs INSTANCE = new AllowAllJobs();

        @Override
        public boolean AllowJob(long jobTag) {
            return true;
        }
    }

    /**
     * A job filter that wraps a delegate predicate.
     */
    final class DelegateJobFilter implements IJobFilter {
        public LongPredicate Filter;

        public DelegateJobFilter(LongPredicate filter) {
            this.Filter = filter;
        }

        @Override
        public boolean AllowJob(long jobTag) {
            return Filter.test(jobTag);
        }
    }

    /**
     * A job filter wrapping a functional predicate (corresponding to C# function pointer filter).
     */
    final class FunctionPointerJobFilter implements IJobFilter {
        public LongPredicate Filter;

        public FunctionPointerJobFilter(LongPredicate filter) {
            this.Filter = filter;
        }

        @Override
        public boolean AllowJob(long jobTag) {
            return Filter.test(jobTag);
        }
    }

    /**
     * A job filter that requires the job tag to meet or exceed a threshold value (unsigned comparison).
     */
    final class MinimumTagFilter implements IJobFilter {
        public long MinimumTagValue;

        public MinimumTagFilter(long minimumTagValue) {
            this.MinimumTagValue = minimumTagValue;
        }

        @Override
        public boolean AllowJob(long jobTag) {
            return Long.compareUnsigned(jobTag, MinimumTagValue) >= 0;
        }
    }

    /**
     * A job filter that requires the job tag to match a specific value.
     */
    final class EqualTagFilter implements IJobFilter {
        public long RequiredTag;

        public EqualTagFilter(long requiredTag) {
            this.RequiredTag = requiredTag;
        }

        @Override
        public boolean AllowJob(long jobTag) {
            return jobTag == RequiredTag;
        }
    }
}
