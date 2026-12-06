package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.server.level.ServerLevel;

/** Lets GameTests look into the loop of the Undertaker. */
public final class TestUndertaker {

    private TestUndertaker() {
    }

    private static UndertakerLoop loop(Settler settler) {
        return settler.getWork().undertakerLoop();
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

    /**
     * @param settler a settler with the Undertaker job
     * @return whether it carries a dead settler
     */
    public static boolean carrying(Settler settler) {
        return loop(settler).busy();
    }

    /**
     * @param settler a settler with the Undertaker job
     * @return whether it has a dead settler to bury (the gear is delivered, the walk to the grave spot and the ceremony are ahead)
     */
    public static boolean burying(Settler settler) {
        return loop(settler).burying();
    }

    /**
     * @param settler a settler with the Undertaker job
     * @return what its save keeps of the burial, empty when none is going on
     */
    public static Optional<CarriedDead> carriedDead(Settler settler) {
        return loop(settler).carried();
    }

    /**
     * @param settler a settler with the Undertaker job
     * @return whether it is on its way to a corpse
     */
    public static boolean fetching(Settler settler) {
        return loop(settler).fetching();
    }

    /**
     * @param settler a settler with the Undertaker job
     * @param dead    the UUID of a dead settler
     * @return whether it gave up on that one today
     */
    public static boolean gaveUpOn(Settler settler, UUID dead) {
        return loop(settler).gaveUpOn(dead);
    }

    /**
     * @param settler a settler with the Undertaker job
     * @return whether it is on its way to a grave or holds the ceremony there
     */
    public static boolean visiting(Settler settler) {
        return loop(settler).visiting();
    }

    /**
     * @param settler a settler with the Undertaker job
     * @param dead    the UUID of a dead settler
     * @return whether it is on its way to the grave of that settler
     */
    public static boolean visitingGraveOf(Settler settler, UUID dead) {
        return loop(settler).visitingGraveOf(dead);
    }

    /**
     * @param settler a settler with the Undertaker job
     * @param dead    the UUID of a dead settler
     * @return whether it gave up on the grave of that settler today
     */
    public static boolean gaveUpOnGraveOf(Settler settler, UUID dead) {
        return loop(settler).gaveUpOnGraveOf(dead);
    }

    /**
     * @param settler a settler with the Undertaker job
     * @return the game time its ceremony started at, -1 while none runs
     */
    public static long ceremonyStart(Settler settler) {
        return loop(settler).ceremonyStart();
    }

    /**
     * @param settler a settler with the Undertaker job
     * @return the UUID of the dead settler it carries
     */
    public static Optional<UUID> carriedId(Settler settler) {
        return loop(settler).carried().map(carried -> carried.dead().settlerId());
    }

    /**
     * @param settler a settler
     * @return whether the Settler Shell would teleport it when it is stuck on its walk now
     */
    public static boolean teleportsWhenStuck(Settler settler) {
        return settler.getWork().teleportsWhenStuck();
    }

    /**
     * @param level   the level
     * @param settler a settler
     * @return whether a conversation may interrupt it
     */
    public static boolean interruptible(ServerLevel level, Settler settler) {
        return settler.getWork().interruptible(level);
    }

    /**
     * @param blocksPastBorder how far a corpse lies beyond the border of the settlement
     * @return whether an Undertaker goes for it
     */
    public static boolean inFetchRange(double blocksPastBorder) {
        return UndertakerRules.inFetchRange(blocksPastBorder);
    }

    /**
     * @return how far past the border of its settlement an Undertaker still goes for a corpse, in blocks
     */
    public static double fetchRangePastBorder() {
        return UndertakerRules.FETCH_RANGE_PAST_BORDER_BLOCKS;
    }

    /**
     * @param chancePercent the chance to keep the Totem, in percent
     * @param rollPercent   a roll from 0 up to, not including, 100
     * @return whether the Undertaker keeps the Totem
     */
    public static boolean keepsTotem(double chancePercent, double rollPercent) {
        return UndertakerRules.keepsTotem(chancePercent, rollPercent);
    }

    /**
     * @param ticksStuck how long a settler does not get closer to its target
     * @param stallTicks how long without progress is too long
     * @return whether the walk is stalled by then (see {@link WalkProgress})
     */
    public static boolean walkStalls(long ticksStuck, long stallTicks) {
        WalkProgress progress = new WalkProgress();
        progress.stalled(0L, 20.0, stallTicks);
        boolean stalledBefore = false;
        // Checks every decision interval, the settler never gets closer.
        for (long now = SettlerWork.DECISION_INTERVAL; now <= ticksStuck; now += SettlerWork.DECISION_INTERVAL) {
            stalledBefore = progress.stalled(now, 20.0, stallTicks);
        }
        return stalledBefore;
    }

    /**
     * @param stallTicks how long without progress is too long
     * @return whether progress that keeps coming never stalls, and a long gap between two checks starts the clock again
     */
    public static boolean walkProgressResets(long stallTicks) {
        WalkProgress progress = new WalkProgress();
        double distance = 100.0;
        for (long now = 0L; now <= 5 * stallTicks; now += SettlerWork.DECISION_INTERVAL) {
            distance -= 2.0;
            if (progress.stalled(now, distance, stallTicks)) {
                return false;
            }
        }
        // Nothing for a stall time, but only a single check at the end: the settler was held away, the clock starts again.
        progress.stalled(10 * stallTicks, 50.0, stallTicks);
        return !progress.stalled(10 * stallTicks + SettlerWork.DECISION_INTERVAL, 50.0, stallTicks);
    }

    /**
     * Asks the loop of the Undertaker whether it holds the decision, as the Schedule does at every decision.
     *
     * @param level   the level
     * @param settler a settler with the Undertaker job
     */
    public static void holdsDecision(ServerLevel level, Settler settler) {
        SettlerJob job = settler.getJobs().stream().filter(held -> held.jobType() == ModJobs.UNDERTAKER.get()).findFirst().orElseThrow();
        loop(settler).holdsDecision(level, job);
    }
}
