package com.gilfort.civmod.job;

/**
 * The clock of an Undertaker's ceremony, at the Mortuary for a revival and at the grave for a burial. The ceremony runs while the
 * settler is there and starts over when the settler was held away, for example by a flight.
 */
final class CeremonyClock {

    /** A gap this long between two ticks says the settler was held away, so the ceremony starts over. */
    private static final long GAP_TICKS = 5L;
    /** What {@link #start()} says while no ceremony runs. */
    static final long NOT_STARTED = -1L;

    private long start = NOT_STARTED;
    private long lastTick;

    /**
     * Counts one tick of the ceremony. Call it on every tick the settler is where the ceremony is held.
     *
     * @param now         the game time
     * @param interrupted whether the settler is held away from the ceremony right now (it flees)
     * @return whether the ceremony starts with this tick: the first one, or the first after it started over
     */
    boolean tick(long now, boolean interrupted) {
        if (interrupted || now - lastTick > GAP_TICKS) {
            start = NOT_STARTED;
        }
        lastTick = now;
        if (running()) {
            return false;
        }
        start = now;
        return true;
    }

    /**
     * @return whether the ceremony has started and not started over since
     */
    boolean running() {
        return start != NOT_STARTED;
    }

    /**
     * @return the game time the running ceremony started at, {@code -1} while none runs
     */
    long start() {
        return start;
    }

    /**
     * @param now   the game time
     * @param ticks how long the ceremony takes
     * @return whether the running ceremony has taken that long
     */
    boolean over(long now, long ticks) {
        return now - start >= ticks;
    }
}
