package com.gilfort.civmod.job;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The Doctor's work loop (vault {@code Jobs/Doctor.md}): the Doctor stands next to its Infirmary for its work hours, sees to
 * its stock ({@link DoctorSupply}) at each decision and treats the patients that wait there ({@link DoctorTreatment}).
 * Standing there uses the work time, so the settler does not move on to its next job, live or in catch-up. In catch-up it
 * treats nobody and earns no EXP.
 * <p>
 * The loop also knows whether the Doctor is on shift: from a decision that plans its job until its work day ends or a higher
 * priority job takes over. A meal in between does not end the shift, so patients wait for the Doctor.
 */
final class DoctorLoop implements CategoryLoop {

    private final SettlerWork shell;
    private final DoctorTreatment treatment;
    private @Nullable Shift shift;

    /**
     * A running shift (not saved: the first decision after loading starts it again).
     *
     * @param infirmary the Infirmary
     * @param day       the day of the shift
     */
    private record Shift(BlockPos infirmary, long day) {
    }

    DoctorLoop(SettlerWork shell) {
        this.shell = shell;
        this.treatment = new DoctorTreatment(shell);
    }

    /**
     * @param level     the level
     * @param infirmary an Infirmary
     * @return whether this Doctor is on shift there, so patients may come
     */
    boolean onShift(ServerLevel level, BlockPos infirmary) {
        Shift current = shift;
        return current != null && current.infirmary().equals(infirmary)
                && current.day() == shell.moment(level.getOverworldClockTime()).day()
                && !shell.workplace(infirmary).isBlocked(level.getGameTime()) && !shell.settler().isAway();
    }

    /**
     * @param level the level
     * @return whether the settler is busy as a Doctor itself: it is on shift, or the Doctor Job comes first among the jobs
     *         that can work. Hurt, it treats itself and visits no Infirmary.
     */
    boolean worksAsDoctor(ServerLevel level) {
        Shift current = shift;
        return current != null && onShift(level, current.infirmary())
                || shell.jobs().stream()
                        .filter(job -> shell.existingWorkplace(job.jobBlock())
                                .filter(workplace -> workplace.isBlocked(level.getGameTime())).isEmpty())
                        .findFirst()
                        .filter(job -> job.jobType() == ModJobs.DOCTOR.get())
                        .isPresent();
    }

    /**
     * @param now the game time
     * @return whether the Doctor has a patient now
     */
    boolean treating(long now) {
        return treatment.busy(now);
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        shift = new Shift(site.pos(), day);
        fill(level, job, site);
        if (DoctorSupply.emptiesWorthATrip(shell, job, site)) {
            return JobStep.DELIVER;
        }
        return JobStep.walk(site.pos(), SettlerWork.REACH, JobStatus.SERVING);
    }

    @Override
    public void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
        endShift(job.jobBlock());
    }

    @Override
    public void dayEnded(ServerLevel level, SettlerJob job) {
        endShift(job.jobBlock());
    }

    /** A running treatment holds the decision, so meals and the end of work wait for its few seconds. */
    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        if (!treatment.running(level.getGameTime())) {
            return JobStep.skip();
        }
        JobBlockSite.at(level, job.jobBlock()).ifPresent(site -> fill(level, job, site));
        return new JobStep.Hold(JobStatus.SERVING);
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        shell.settler().getLookControl().setLookAt(Vec3.atCenterOf(target));
        return JobBlockSite.at(level, job.jobBlock()).map(site -> treatment.tick(level, job, site)).orElse(JobStep.WORK);
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        return new SimulatedWork(0, 0.0);
    }

    @Override
    public void forget(BlockPos jobBlock) {
        endShift(jobBlock);
        treatment.forget(jobBlock);
    }

    private void endShift(BlockPos infirmary) {
        Shift current = shift;
        if (current != null && current.infirmary().equals(infirmary)) {
            shift = null;
        }
    }

    private void fill(ServerLevel level, SettlerJob job, JobBlockSite site) {
        DoctorSupply.fill(new ConsumableOrders.Worker(level, shell.settler(), job, site));
    }
}
