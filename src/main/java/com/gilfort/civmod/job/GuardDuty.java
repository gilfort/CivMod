package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.server.level.ServerLevel;

/**
 * The rules that make a Guard a settler on duty around the clock (vault {@code Jobs/Guard.md}, "Guards work 24/7"): its
 * day has no end of work and no bedtime, and the duty EXP it earns for every in-game hour. Pure rules; the Guard loop
 * ({@link GuardLoop}) and the Settler Shell apply them.
 */
public final class GuardDuty {

    private GuardDuty() {
    }

    /**
     * @param settler a settler
     * @return its Job of the Guard category, of which it holds at most one
     */
    static Optional<SettlerJob> guardJob(Settler settler) {
        return settler.getWorkingJobs().stream().filter(job -> job.jobType().category() == JobCategory.GUARD).findFirst();
    }

    /**
     * @param settler a settler
     * @return whether it holds a Job of the Guard category, so it is on duty day and night
     */
    public static boolean holdsGuardJob(Settler settler) {
        return guardJob(settler).isPresent();
    }

    /**
     * @param level the level
     * @param job   a Guard Job
     * @return the mode of its Guard Post, empty if the post is not on record
     */
    static Optional<GuardMode> postMode(ServerLevel level, SettlerJob job) {
        return JobBlockSite.blockAt(level, job.jobBlock()).map(block -> block.guard().mode());
    }

    /**
     * @param settler a settler
     * @return whether it is a civilian that a mob can threaten: it lives, holds no Guard Job, is no visitor of the inn and is not
     *         away
     */
    public static boolean isCivilian(Settler settler) {
        return settler.isAlive() && Participation.TARGETING.includes(settler) && !settler.isAway() && !holdsGuardJob(settler);
    }

    /**
     * The Guards around a settler: those of its own settlement within the range (straight line) that live, are no visitors of
     * the inn and are not away. One query of the entities around it.
     *
     * @param level       the level
     * @param settler     the threatened settler
     * @param rangeBlocks how far a Guard may be from it
     * @return the Guards around it, not the settler itself
     */
    public static List<Settler> guardsAround(ServerLevel level, Settler settler, double rangeBlocks) {
        double rangeSquared = rangeBlocks * rangeBlocks;
        return level.getEntitiesOfClass(Settler.class, settler.getBoundingBox().inflate(rangeBlocks),
                other -> other != settler && other.isAlive() && other.getSettlementId() == settler.getSettlementId()
                        && settler.distanceToSqr(other) <= rangeSquared && Participation.JOBS.includes(other) && !other.isAway() && holdsGuardJob(other));
    }

    /**
     * The day times of a Guard: it is up from the start of the day and neither ends its work nor goes to bed, so the
     * Schedule never sends it to the Tavern, to bed or to the evening rest.
     *
     * @param settler the settler
     * @param usual   its usual day times
     * @return the day times of a Guard if the settler holds a Guard Job, else the usual ones
     */
    static Schedule.DayTimes dayTimes(Settler settler, Schedule.DayTimes usual) {
        return holdsGuardJob(settler) ? new Schedule.DayTimes(0L, DayClock.DAY_TICKS, DayClock.DAY_TICKS) : usual;
    }

    /**
     * Whether a Guard stands at a stop: on its guard point, at a point of its patrol, next to a JobBlock it roams to, or next to
     * its Guard Post while it has none of these. Never on the way there, and never while a threat has it, also not while it
     * recovers next to its post.
     *
     * @param onDutyStep   whether it is on a step of its Guard Job that leads to a stop: no meal, delivery, conversation, visit
     *                     to a Doctor or walk for a weapon
     * @param threatened   whether it fights, retreats, recovers or answers a help call
     * @param atStepTarget whether it is where that step leads
     * @return whether it stands at a stop
     */
    static boolean standsAtStop(boolean onDutyStep, boolean threatened, boolean atStepTarget) {
        return onDutyStep && !threatened && atStepTarget;
    }

    /**
     * @param ticks    the time on duty
     * @param baseExp  the Job's base EXP
     * @param jobLevel the level of the Guard Post
     * @return the duty EXP: the base EXP times the level of the Guard Post for every in-game hour, rounded down
     */
    public static int dutyExp(long ticks, int baseExp, int jobLevel) {
        return (int) (Math.max(0L, ticks) * baseExp * jobLevel / DayClock.HOUR_TICKS);
    }
}
