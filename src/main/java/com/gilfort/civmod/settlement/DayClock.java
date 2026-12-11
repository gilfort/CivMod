package com.gilfort.civmod.settlement;

import net.minecraft.server.level.ServerLevel;

/**
 * Day and time of day of a clock value (ticks; day time 0 = 06:00). Settlers follow the overworld clock.
 */
public final class DayClock {

    /** Ticks per day. */
    public static final long DAY_TICKS = 24000L;

    /** Ticks per game hour. */
    public static final long HOUR_TICKS = 1000L;

    private DayClock() {
    }

    /**
     * @param clock a clock value
     * @return its day
     */
    public static long day(long clock) {
        return Math.floorDiv(clock, DAY_TICKS);
    }

    /**
     * @param clock a clock value
     * @return its time of day (0 = 06:00)
     */
    public static long dayTime(long clock) {
        return Math.floorMod(clock, DAY_TICKS);
    }

    /**
     * The settlement day of a clock day: the founding day is Day 1. A day before the founding (the clock was set back) is Day 1
     * as well.
     *
     * @param foundingDay the day the settlement was founded on
     * @param day         a day
     * @return the day number counted from the founding, at least 1
     */
    public static long settlementDay(long foundingDay, long day) {
        return Math.max(1L, day - foundingDay + 1);
    }

    /**
     * @param level the level
     * @return the day of the overworld clock now
     */
    public static long day(ServerLevel level) {
        return day(level.getOverworldClockTime());
    }

    /**
     * @param level the level
     * @return the time of day of the overworld clock now
     */
    public static long dayTime(ServerLevel level) {
        return dayTime(level.getOverworldClockTime());
    }
}
