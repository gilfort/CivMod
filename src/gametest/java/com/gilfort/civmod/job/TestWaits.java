package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.BlockPos;

/**
 * Lets a test outside this package make a job wait and see whether it still does, without knowing the Workplace.
 */
public final class TestWaits {

    private TestWaits() {
    }

    /**
     * Blocks the job at a JobBlock, as a settler does that finds nothing to do.
     *
     * @param settler  the settler
     * @param jobBlock the JobBlock of the job
     * @param status   what the job waits on
     * @param gameTime the game time now
     */
    public static void waitOn(Settler settler, BlockPos jobBlock, JobStatus status, long gameTime) {
        settler.getWork().workplace(jobBlock).block(status, gameTime);
    }

    /**
     * @param settler  the settler
     * @param jobBlock the JobBlock of the job
     * @param gameTime the game time now
     * @return whether the job is still blocked
     */
    public static boolean waits(Settler settler, BlockPos jobBlock, long gameTime) {
        return settler.getWork().workplace(jobBlock).isBlocked(gameTime);
    }
}
