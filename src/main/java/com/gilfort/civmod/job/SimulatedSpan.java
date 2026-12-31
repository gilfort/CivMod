package com.gilfort.civmod.job;

import java.util.OptionalLong;

import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.server.level.ServerLevel;

/**
 * The time a catch-up hour simulates, handed down to the loops and the work rules: the day time of the hour (at which Clerk
 * access is checked) and the clock span of its work, over which the speed bonuses are averaged. Live play passes
 * {@link #LIVE}, a constant, so nothing is allocated per tick.
 *
 * @param dayTime  the day time of the hour being simulated; Catch-up starts every day at 06:00 at the earliest, when every
 *                 Clerk (up 05:30–06:00) is already on shift
 * @param workFrom the clock value at which the simulated work begins, {@link #NOT_SIMULATING} live
 * @param workTo   the clock value at which it ends
 * @param fullWorkTicks the work ticks of the whole span, before a Book of Knowledge or a Job took any of them
 */
record SimulatedSpan(long dayTime, long workFrom, long workTo, double fullWorkTicks) {

    private static final long NOT_SIMULATING = Long.MIN_VALUE;

    /** Live play: no simulated time, the speed bonuses are those of now. */
    static final SimulatedSpan LIVE = new SimulatedSpan(0L, NOT_SIMULATING, NOT_SIMULATING, 0.0);

    /**
     * @return whether this is catch-up time
     */
    boolean simulated() {
        return workFrom != NOT_SIMULATING;
    }

    /**
     * @param level the level
     * @return the settler day of the work: today live, the simulated day in catch-up
     */
    long day(ServerLevel level) {
        return simulated() ? DayClock.day(workFrom) : DayClock.day(level);
    }

    /**
     * @return which hour of the clock is being caught up (catch-up only), the same for every settler
     */
    long hour() {
        return Math.floorDiv(workFrom, DayClock.HOUR_TICKS);
    }

    /**
     * @return the day time at which catch-up delivers straight into a drop-off; empty live (output goes into the buffer)
     */
    OptionalLong catchUpDayTime() {
        return simulated() ? OptionalLong.of(dayTime) : OptionalLong.empty();
    }
}
