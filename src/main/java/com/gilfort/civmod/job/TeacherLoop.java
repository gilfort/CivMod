package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The Teacher's work loop (vault {@code Jobs/Teacher.md}): the Teacher stands at its desk for the whole work day. What the
 * children get out of it is counted by each of them ({@link SettlerSchool}), so the loop itself produces nothing.
 */
final class TeacherLoop implements CategoryLoop {

    private final SettlerWork shell;

    TeacherLoop(SettlerWork shell) {
        this.shell = shell;
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return JobStep.walk(site.pos(), SettlerWork.REACH, JobStatus.TEACHING);
    }

    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        return JobStep.skip();
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        shell.settler().getLookControl().setLookAt(Vec3.atCenterOf(target));
        return JobStep.WORK;
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        // No school in missed time; the Teacher spends it at its desk as it would live.
        return new SimulatedWork(0, 0.0);
    }
}
