package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.server.level.ServerLevel;

/** Lets GameTests look into the loop of the Undertaker. */
public final class TestUndertaker {

    private TestUndertaker() {
    }

    /**
     * @param level     the level
     * @param settler   a settler with the Undertaker job
     * @param workTicks the work ticks of a catch-up hour
     * @return whether the loop simulates nothing in them and leaves all of them for the next job
     */
    public static boolean passesTimeOn(ServerLevel level, Settler settler, double workTicks) {
        SettlerJob job = settler.getJobs().stream().filter(held -> held.jobType() == ModJobs.UNDERTAKER.get()).findFirst().orElseThrow();
        CategoryLoop.SimulatedWork work = settler.getWork().loop(job).simulateWork(level, job, 0L, workTicks, SimulatedSpan.LIVE);
        return work.rolls() == 0 && work.remaining() == workTicks;
    }
}
