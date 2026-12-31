package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.TimeWindow;

/**
 * The Administrator's shift (vault {@code Jobs/Administrator.md}): the normal workday from 06:00 to 18:00, with a time window
 * only the hours of the window inside it. Pure rules; {@link AdministratorLoop} applies them.
 */
public final class AdministratorDuty {

    /** The Job's base EXP: what it earns for every in-game hour on duty, times the level of the Center Block. */
    public static final int EXP_PER_HOUR_AND_LEVEL = 3;
    /** Skill levels of the Administrator per percent of work EXP it adds for its settlement. */
    public static final int SKILL_LEVELS_PER_PERCENT = 10;
    /** The day time the shift ends at the latest: 18:00. */
    private static final long SHIFT_END_DAY_TIME = 12 * DayClock.HOUR_TICKS;

    private AdministratorDuty() {
    }

    /**
     * @param dayTime a day time (0 = 06:00)
     * @return whether it lies in the workday of an Administrator
     */
    static boolean inShift(long dayTime) {
        return dayTime >= 0 && dayTime < SHIFT_END_DAY_TIME;
    }

    /**
     * @param window  the Job's time window, empty for none
     * @param dayTime a day time
     * @return whether it lies in the shift inside that window
     */
    static boolean inShift(Optional<TimeWindow> window, long dayTime) {
        return inShift(dayTime) && TimeWindow.allows(window, dayTime);
    }

    /**
     * @param window the Job's time window, empty for none
     * @param day    the day
     * @param from   a clock value
     * @param to     a later clock value
     * @return how much of the time between them belongs to the shift of that day
     */
    static long shiftTicks(Optional<TimeWindow> window, long day, long from, long to) {
        long dayStart = day * DayClock.DAY_TICKS;
        long start = dayStart + window.map(TimeWindow::start).orElse(0L);
        long end = dayStart + Math.min(SHIFT_END_DAY_TIME, window.map(TimeWindow::end).orElse(SHIFT_END_DAY_TIME));
        return Math.max(0L, Math.min(to, end) - Math.max(from, start));
    }
}
