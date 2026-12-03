package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The Doctor's work loop (vault {@code Jobs/Doctor.md}): the Doctor stands next to its Infirmary for its work hours and
 * sees to its stock ({@link DoctorSupply}) at each decision. It treats nobody yet and earns no EXP. Standing there uses the
 * work time, so the settler does not move on to its next job, live or in catch-up.
 */
final class DoctorLoop implements CategoryLoop {

    private final SettlerWork shell;

    DoctorLoop(SettlerWork shell) {
        this.shell = shell;
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        DoctorSupply.fill(new ConsumableOrders.Worker(level, shell.settler(), job, site));
        if (shell.deliverable(job)) {
            // Carry the empty bottles of used doses away.
            return JobStep.DELIVER;
        }
        return JobStep.walk(site.pos(), SettlerWork.REACH, JobStatus.SERVING);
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
        return new SimulatedWork(0, 0.0);
    }
}
