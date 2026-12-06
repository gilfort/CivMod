package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * The Undertaker's work loop (vault {@code Jobs/Undertaker.md}). The Undertaker has no work yet: at every decision the job
 * is skipped, so the settler works its next job and, when there is none, helps as a Laborer. The fetching, the burial and
 * the revival come in later tickets of spec #400.
 * <p>
 * Catch-up simulates nothing and passes all the work time on to the next job.
 */
final class UndertakerLoop implements CategoryLoop {

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return JobStep.skip();
    }

    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        return JobStep.skip();
    }

    /** Never reached while {@link #plan} sends the settler nowhere. */
    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        return new JobStep.Done(false, false);
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        return new SimulatedWork(0, workTicks);
    }
}
