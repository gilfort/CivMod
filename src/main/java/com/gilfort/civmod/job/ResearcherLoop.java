package com.gilfort.civmod.job;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * The Researcher's work loop (vault {@code Jobs/Researcher.md}): the Researcher stands at its desk and studies one item
 * every {@link StudyMaterials#STUDY_TICKS} ticks ({@link ResearcherStudy}), at every skill and without speed bonuses. It keeps the
 * desk stocked ({@link ResearcherSupply}); without material, or with nothing left to research, the settler goes to its next job.
 * Catch-up works the same way.
 */
final class ResearcherLoop implements CategoryLoop {

    private final SettlerWork shell;
    /** Work ticks already spent on the next item, by JobBlock (not saved: at most one item's time is lost). */
    private final Map<BlockPos, Double> spent = new HashMap<>();

    ResearcherLoop(SettlerWork shell) {
        this.shell = shell;
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        supply(level, job, site);
        Optional<JobStatus> idle = ResearcherStudy.idle(level, shell.settler(), site);
        if (idle.isPresent()) {
            return JobStep.skip(idle.get());
        }
        return JobStep.walk(site.pos(), SettlerWork.REACH, JobStatus.STUDYING);
    }

    @Override
    public Optional<Item> missingItem(SettlerJob job) {
        return Optional.of(Items.PAPER);
    }

    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        return JobStep.skip();
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        shell.settler().getLookControl().setLookAt(Vec3.atCenterOf(target));
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isEmpty()) {
            return JobStep.DONE;
        }
        if (spent.merge(job.jobBlock(), 1.0, Double::sum) >= StudyMaterials.STUDY_TICKS) {
            spent.remove(job.jobBlock());
            ResearcherStudy.study(level, shell, job, site.get());
            if (ResearcherStudy.idle(level, shell.settler(), site.get()).isPresent()) {
                return JobStep.WORKED_AND_DONE;
            }
        }
        return JobStep.WORK;
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return level.isLoaded(site.collect());
    }

    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isEmpty()) {
            shell.catchUp().endJob(job.jobBlock());
            return new SimulatedWork(0, workTicks);
        }
        double left = workTicks;
        int studied = 0;
        while (left > 0.0) {
            supply(level, job, site.get());
            Optional<JobStatus> idle = ResearcherStudy.idle(level, shell.settler(), site.get());
            if (idle.isPresent()) {
                shell.setStatus(job.jobBlock(), idle.get());
                return new SimulatedWork(studied, left);
            }
            double needed = StudyMaterials.STUDY_TICKS - spent.getOrDefault(job.jobBlock(), 0.0);
            if (left < needed) {
                spent.merge(job.jobBlock(), left, Double::sum);
                break;
            }
            left -= needed;
            spent.remove(job.jobBlock());
            ResearcherStudy.study(level, shell, job, site.get());
            studied++;
        }
        return new SimulatedWork(studied, 0.0);
    }

    @Override
    public void forget(BlockPos jobBlock) {
        spent.remove(jobBlock);
    }

    private void supply(ServerLevel level, SettlerJob job, JobBlockSite site) {
        ResearcherSupply.fill(new ConsumableOrders.Worker(level, shell.settler(), job, site));
    }
}
