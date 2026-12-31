package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementRoster;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Work loop of the Administrator (vault {@code Jobs/Administrator.md}): during its shift it stays at the Center Block and
 * takes fatigue breaks there.
 * <p>
 * It is on duty from the decision at which its Job gets its turn. Breaks, meals and conversations leave it on duty; anything
 * else ends the duty: another Job, the end of the shift, a visit to an Infirmary or a bed as a patient, foraging, a Book of
 * Knowledge, or standing idle because it starves or its Job is blocked. All of these but the end of the shift are also noted
 * in the settlement's Roster, where the {@link AdministratorBonus} reads them. Duty EXP
 * is the Job's base EXP times the level of the Center Block for every whole in-game hour: live from the clock, in catch-up for
 * the shift time the Job got.
 */
final class AdministratorLoop implements CategoryLoop {

    /** Time without a decision after which duty is not paid for the gap (the settler was away or unloaded). */
    private static final long MAX_UNPAID_GAP_TICKS = 2 * DayClock.HOUR_TICKS;
    /** A clock value that is not set. */
    private static final long NOT_SET = Long.MIN_VALUE;
    /** Keeps a whole hour of catch-up whole despite the rounding of its parts. */
    private static final double ROUNDING_TICKS = 0.001;

    private final SettlerWork shell;
    private final Fatigue fatigue = new Fatigue();
    /** The Administrator job the loop worked last, null before the first time. */
    private @Nullable SettlerJob job;
    private boolean onDuty;
    /** The clock value up to which live duty is paid. */
    private long paidUntil = NOT_SET;
    /** The clock value at which the duty ended, {@link #NOT_SET} while on duty. */
    private long leftAt = NOT_SET;
    /** Duty of the running catch-up that is not yet a whole hour. */
    private double catchUpTicks;

    AdministratorLoop(SettlerWork shell) {
        this.shell = shell;
    }

    /**
     * @return whether the settler is on duty as Administrator now
     */
    boolean onDuty() {
        return onDuty;
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        if (!AdministratorDuty.inShift(dayTime)) {
            return JobStep.skip(JobStatus.IDLE);
        }
        resume(level, job);
        return JobStep.walk(site.pos(), SettlerWork.REACH, fatigue.onBreak() ? JobStatus.PAUSING : JobStatus.ADMINISTERING);
    }

    /** A break sits the Administrator down; it starts one only at the Center Block. */
    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        if (fatigue.onBreak()) {
            boolean still = fatigue.advance(SettlerWork.DECISION_INTERVAL, level.getRandom());
            return still ? new JobStep.Pause(JobStatus.PAUSING) : JobStep.skip(JobStatus.ADMINISTERING);
        }
        if (shell.atStepTarget() && fatigue.advance(SettlerWork.DECISION_INTERVAL, level.getRandom())) {
            return new JobStep.Pause(JobStatus.PAUSING);
        }
        return JobStep.skip();
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        shell.settler().getLookControl().setLookAt(Vec3.atCenterOf(target));
        return fatigue.onBreak() ? JobStep.STAND : JobStep.WORK;
    }

    /**
     * Called at the end of every decision with what the settler does now: pays the duty that goes on, or ends it.
     *
     * @param level    the level
     * @param activity what the settler does
     * @param active   its active job
     */
    void observe(ServerLevel level, Activity activity, Optional<SettlerJob> active) {
        noteAway(level, activity, active);
        SettlerJob own = job;
        if (!onDuty || own == null) {
            return;
        }
        boolean stays = switch (activity) {
            case JOB -> active.filter(found -> found.jobBlock().equals(own.jobBlock())).isPresent();
            case FETCH_FOOD, EATING, WAIT_FOR_FOOD, TALK -> true;
            default -> false;
        };
        if (stays) {
            payLiveDuty(level, own);
        } else {
            leave(level);
        }
    }

    /**
     * A higher priority Job or a Book of Knowledge takes the settler: the duty ends before the settler counts as working
     * the Center Block, which a book at this Job's own block would look like.
     */
    @Override
    public void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
        leave(level);
        if (AdministratorDuty.inShift(job.window(), dayTime)) {
            SettlementRoster.recordAway(shell.settler(), true);
        }
    }

    /**
     * Notes that the Administrator is not administering. A patient is noted at any hour, as one that is admitted after its
     * shift still lies there when the next one starts; everything else only during the shift.
     */
    private void noteAway(ServerLevel level, Activity activity, Optional<SettlerJob> active) {
        long dayTime = DayClock.dayTime(level);
        shell.settler().getWorkingJobs().stream().filter(held -> held.jobType() == ModJobs.ADMINISTRATOR.get()).findFirst()
                .filter(own -> isPatient(activity)
                        || AdministratorDuty.inShift(own.window(), dayTime) && isElsewhere(level, own, activity, active))
                .ifPresent(own -> SettlementRoster.recordAway(shell.settler(), true));
    }

    /** On a visit to an Infirmary, or in a bed there or at home. A normal night's sleep is neither. */
    private boolean isPatient(Activity activity) {
        return switch (activity) {
            case PATIENT -> true;
            case GO_TO_BED, SLEEP -> shell.bedRest().holdsInfirmaryBed() || shell.bedRest().holdsOwnBed();
            default -> false;
        };
    }

    /** Foraging, at another Job, or standing idle because it starves or cannot work at its JobBlock. */
    private boolean isElsewhere(ServerLevel level, SettlerJob own, Activity activity, Optional<SettlerJob> active) {
        return switch (activity) {
            case FORAGE -> true;
            case JOB, DELIVER -> active.filter(found -> found.jobType() != ModJobs.ADMINISTRATOR.get()).isPresent();
            case IDLE -> shell.settler().getFood().level() <= 0
                    || shell.workplace(own.jobBlock()).isBlocked(level.getGameTime())
                    || !SettlerWork.connected(level, own);
            default -> false;
        };
    }

    @Override
    public void dayEnded(ServerLevel level, SettlerJob job) {
        leave(level);
    }

    private void resume(ServerLevel level, SettlerJob found) {
        if (shell.quiet()) {
            return;
        }
        job = found;
        if (leftAt != NOT_SET) {
            // Back on duty: the time away drops out, what was on duty before it stays.
            paidUntil += level.getOverworldClockTime() - leftAt;
            leftAt = NOT_SET;
        }
        onDuty = true;
        SettlementRoster.recordAway(shell.settler(), false);
        payLiveDuty(level, found);
    }

    private void leave(ServerLevel level) {
        SettlerJob own = job;
        if (!onDuty || own == null || shell.quiet()) {
            return;
        }
        payLiveDuty(level, own);
        leftAt = level.getOverworldClockTime();
        onDuty = false;
    }

    /** Pays the whole hours on duty since the last payment; a long gap is not paid. */
    private void payLiveDuty(ServerLevel level, SettlerJob own) {
        long clock = level.getOverworldClockTime();
        if (paidUntil == NOT_SET || clock < paidUntil || clock - paidUntil > MAX_UNPAID_GAP_TICKS) {
            paidUntil = clock;
            return;
        }
        long hours = (clock - paidUntil) / DayClock.HOUR_TICKS;
        if (hours > 0) {
            paidUntil += hours * DayClock.HOUR_TICKS;
            pay(level, own, hours);
        }
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    @Override
    public void startCatchUp() {
        catchUpTicks = 0.0;
    }

    /**
     * The Job takes all the time left. Its share of the hour's shift counts as duty: the part of the work ticks that no
     * higher priority Job and no Book of Knowledge took.
     */
    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        long shift = AdministratorDuty.shiftTicks(job.window(), day, span.workFrom(), span.workTo());
        catchUpTicks += shift * workTicks / span.fullWorkTicks();
        long hours = (long) ((catchUpTicks + ROUNDING_TICKS) / DayClock.HOUR_TICKS);
        if (hours > 0) {
            catchUpTicks -= hours * DayClock.HOUR_TICKS;
            pay(level, job, hours);
        }
        return new SimulatedWork(0, 0.0);
    }

    /** Live duty counts from the end of the missed time. */
    @Override
    public void catchUpFinished(ServerLevel level) {
        paidUntil = NOT_SET;
        leftAt = NOT_SET;
    }

    @Override
    public void forget(BlockPos jobBlock) {
        if (job != null && job.jobBlock().equals(jobBlock)) {
            job = null;
            onDuty = false;
            paidUntil = NOT_SET;
            leftAt = NOT_SET;
        }
    }

    private void pay(ServerLevel level, SettlerJob own, long hours) {
        int blockLevel = shell.jobBlockLevel(own);
        int exp = GuardDuty.dutyExp(hours * DayClock.HOUR_TICKS, own.jobType().baseExp(), blockLevel);
        shell.gainExp(level, own, exp, SettlementRules.skillCap(blockLevel));
    }
}
