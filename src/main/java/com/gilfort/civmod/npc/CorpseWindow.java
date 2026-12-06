package com.gilfort.civmod.npc;

/**
 * The revival window of a {@link Corpse} (vault {@code Jobs/Undertaker.md}) as plain day numbers ({@code DayClock}): a corpse
 * lies through the whole days after the day of its death and is gone on the morning after them, like the grace of a settlement
 * without a Center Block. Nothing here touches the world.
 */
public final class CorpseWindow {

    private CorpseWindow() {
    }

    /**
     * @param deathDay   the day of the death
     * @param windowDays the whole days the window lasts after the day of death
     * @return the day whose morning ends the window
     */
    public static long endDay(long deathDay, int windowDays) {
        return deathDay + windowDays + 1;
    }

    /**
     * @param endDay the day whose morning ends the window
     * @param today  the day now
     * @return the days left, counted whole: the last day before the end reads 1 and the end day and every day after it 0
     */
    public static int daysLeft(long endDay, long today) {
        return Math.clamp(endDay - today, 0, Integer.MAX_VALUE);
    }

    /**
     * @param endDay the day whose morning ends the window
     * @param today  the day now
     * @return whether the window is over, whatever number of mornings went by unnoticed
     */
    public static boolean isOver(long endDay, long today) {
        return today >= endDay;
    }
}
