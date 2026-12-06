package com.gilfort.civmod.job;

/**
 * Whether a settler on a long walk gets anywhere, for a loop that must not rely on the shell teleporting a settler that is
 * stuck ({@link CategoryLoop#teleportsWhenStuck}): the walk is stalled when the distance to the target has not shrunk by more than
 * a block for a given time. The check runs at decisions; a longer gap between two of them means the settler was held away from
 * its walk (it fled), and the clock starts again.
 */
final class WalkProgress {

    /** The distance has to shrink by more than this many blocks to count as progress. */
    private static final double PROGRESS_BLOCKS = 1.0;
    /** A gap between two checks this long says the settler did not walk meanwhile. */
    private static final long HELD_GAP_TICKS = 3L * SettlerWork.DECISION_INTERVAL;
    private static final long NEVER = Long.MIN_VALUE;

    private double nearest = Double.MAX_VALUE;
    private long progressAt;
    private long checkedAt = NEVER;

    /**
     * Looks at the walk.
     *
     * @param now        the game time
     * @param distance   the distance to the target
     * @param stallTicks how long without progress is too long
     * @return whether the walk has made no progress for longer than that
     */
    boolean stalled(long now, double distance, long stallTicks) {
        if (checkedAt == NEVER || now - checkedAt > HELD_GAP_TICKS || distance < nearest - PROGRESS_BLOCKS) {
            nearest = distance;
            progressAt = now;
        }
        checkedAt = now;
        return now - progressAt > stallTicks;
    }

    /**
     * The settler is where it wants to be: standing still there is no stall.
     *
     * @param now the game time
     */
    void arrived(long now) {
        nearest = Double.MAX_VALUE;
        progressAt = now;
        checkedAt = now;
    }
}
