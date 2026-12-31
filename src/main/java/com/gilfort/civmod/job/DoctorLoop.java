package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * The Doctor's work loop (vault {@code Jobs/Doctor.md}): the Doctor stands next to its Infirmary for its work hours, sees to
 * its stock ({@link DoctorSupply}) at each decision and treats the patients that wait there or lie in its beds
 * ({@link DoctorTreatment}).
 * Standing there uses the work time, so the settler does not move on to its next job, live or in catch-up. In catch-up it
 * treats nobody and earns no EXP.
 * <p>
 * The loop also knows whether the Doctor is on shift: from a decision that plans its job until its work day ends, a higher
 * priority job takes over or the Doctor goes to bed hurt ({@link InfirmaryBedRest}). A meal in between does not end the
 * shift, so patients wait for the Doctor.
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
                || shell.firstOpenJob(level).filter(job -> job.jobType() == ModJobs.DOCTOR.get()).isPresent();
    }

    /**
     * Whether a hurt Doctor works on itself rather than lie in bed: in the work hours of its Doctor Job, until it had to send
     * itself to bed, and again as soon as it has something to treat itself with. Meanwhile it keeps ordering its supplies,
     * or nothing might ever get it up again.
     *
     * @param level   the level
     * @param day     the day
     * @param dayTime the day time of the decision
     * @return whether it does
     */
    boolean treatsItself(ServerLevel level, long day, long dayTime) {
        Optional<SettlerJob> job = shell.firstOpenJob(level, dayTime).filter(open -> open.jobType() == ModJobs.DOCTOR.get());
        Optional<JobBlockSite> site = job.flatMap(open -> JobBlockSite.at(level, open.jobBlock()));
        if (site.isEmpty()) {
            return false;
        }
        Schedule.DayTimes times = shell.dayTimes(day);
        if (dayTime < times.wake() || dayTime >= times.workEnd()) {
            return false;
        }
        if (!shell.patient().waitsForBed() && !shell.bedRest().hasBed(level)) {
            return true;
        }
        fill(level, job.get(), site.get());
        boolean material = DoctorSupply.hasDose(level, site.get()) || HealPool.available(level, site.get());
        if (material) {
            shell.patient().stopWaitingForBed();
        }
        return material;
    }

    /** The Doctor goes to bed: nobody comes to its Infirmary until it works there again. */
    void goOffShift() {
        shift = null;
    }

    /**
     * @param now the game time
     * @return whether the Doctor has a patient now
     */
    boolean treating(long now) {
        return treatment.busy(now);
    }

    /**
     * @param infirmary an Infirmary
     * @return whether a patient could not get what it needs there
     */
    boolean lacksMaterial(BlockPos infirmary) {
        return treatment.lacksMaterial(infirmary);
    }

    /**
     * Ends "Missing materials" until a patient finds the material still missing.
     *
     * @param infirmary the Infirmary
     */
    void forgetShortage(BlockPos infirmary) {
        treatment.forgetShortage(infirmary);
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        shift = new Shift(site.pos(), day);
        fill(level, job, site);
        treatment.checkShortage(level, site);
        if (DoctorSupply.emptiesWorthATrip(shell, job, site)) {
            return JobStep.DELIVER;
        }
        DoctorTreatment.Report report = treatment.report(level, site.pos());
        return new JobStep.Walk(site.pos().immutable(), SettlerWork.REACH, report.status(), report.subject());
    }

    @Override
    public void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
        endShift(job.jobBlock());
    }

    @Override
    public void dayEnded(ServerLevel level, SettlerJob job) {
        endShift(job.jobBlock());
        treatment.forgetShortage(job.jobBlock());
    }

    @Override
    public Optional<Item> missingItem(SettlerJob job) {
        return Optional.of(Items.POTION);
    }

    /** A running treatment holds the decision, so meals and the end of work wait for its few seconds. */
    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        if (!treatment.running(level.getGameTime())) {
            return JobStep.skip();
        }
        JobBlockSite.at(level, job.jobBlock()).ifPresent(site -> fill(level, job, site));
        DoctorTreatment.Report report = treatment.report(level, job.jobBlock());
        return new JobStep.Hold(report.status(), report.subject());
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        shell.settler().getLookControl().setLookAt(Vec3.atCenterOf(target));
        JobStep step = JobBlockSite.at(level, job.jobBlock()).map(site -> treatment.tick(level, job, site)).orElse(JobStep.WORK);
        // A treatment starts and ends between two decisions: the status follows at once.
        DoctorTreatment.Report report = treatment.report(level, job.jobBlock());
        shell.setStatus(job.jobBlock(), report.status(), report.subject());
        return step;
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        return new SimulatedWork(0, 0.0);
    }

    /**
     * The block is about to go: the Doctor of an Infirmary hands back its empty bottles. An Infirmary that is its own
     * drop-off point takes nothing any more, so they drop with what is left in the buffer.
     *
     * @param level the level
     * @param site  a JobBlock of the settler
     */
    void closing(ServerLevel level, JobBlockSite site) {
        if (InfirmaryBeds.isInfirmary(site.block()) && !site.dropOff().equals(site.pos())) {
            DoctorSupply.handBackEmpties(level, shell, site);
        }
    }

    /** A Doctor that loses its Job hands back its empty bottles while the buffer is still there. */
    @Override
    public void forget(BlockPos jobBlock) {
        if (shell.settler().level() instanceof ServerLevel level) {
            JobBlockSite.at(level, jobBlock).filter(site -> InfirmaryBeds.isInfirmary(site.block()))
                    .ifPresent(site -> DoctorSupply.handBackEmpties(level, shell, site));
        }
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
