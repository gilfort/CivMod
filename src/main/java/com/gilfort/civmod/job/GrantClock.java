package com.gilfort.civmod.job;

import java.util.OptionalLong;
import java.util.function.Supplier;

import net.minecraft.server.level.ServerLevel;

/**
 * The clock at which EXP is granted: the world's, or the simulated one while missed time is made up. It is one for all
 * settlers, because a simulated action can pay another settler too (a Clerk's counter). Server thread only.
 */
final class GrantClock {

    private static OptionalLong simulated = OptionalLong.empty();

    private GrantClock() {
    }

    /**
     * @param level the level
     * @return the clock value EXP is granted at now
     */
    static long now(ServerLevel level) {
        return simulated.orElseGet(level::getOverworldClockTime);
    }

    /**
     * {@link #at(long, Supplier)} for something that returns nothing.
     *
     * @param clock  the clock value
     * @param action what to run
     */
    static void at(long clock, Runnable action) {
        at(clock, () -> {
            action.run();
            return null;
        });
    }

    /**
     * Runs something that grants EXP as if it were another time.
     *
     * @param clock  the clock value
     * @param action what to run
     * @return what it returns
     */
    static <T> T at(long clock, Supplier<T> action) {
        OptionalLong before = simulated;
        simulated = OptionalLong.of(clock);
        try {
            return action.get();
        } finally {
            simulated = before;
        }
    }
}
