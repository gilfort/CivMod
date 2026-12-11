package com.gilfort.civmod.job;

/**
 * The work ticks of a loop that are not applied yet (vault {@code Systems/Performance.md}). Work is applied every
 * {@value #TICKS} ticks, so its station, recipe and settlement lookups run twice a second instead of every tick. A loop
 * counts only the ticks the settler really works; after a missed one (a break, a walk, a meal) the batch starts over.
 */
final class WorkBatch {

    /** The ticks of a full batch: the rhythm of the arm swing. */
    static final int TICKS = 10;

    private long lastTick;
    private int pending;

    /**
     * Counts one work tick.
     *
     * @param gameTime the game time of the tick
     * @return the ticks to apply now: {@value #TICKS} once the batch is full, else 0
     */
    int add(long gameTime) {
        if (gameTime != lastTick + 1) {
            pending = 0;
        }
        lastTick = gameTime;
        return ++pending < TICKS ? 0 : drain();
    }

    /**
     * @return the ticks counted since the last batch, which the caller applies now
     */
    int drain() {
        int ticks = pending;
        pending = 0;
        return ticks;
    }
}
