package com.gilfort.civmod.job;

import java.util.OptionalLong;
import java.util.function.Supplier;

import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.server.level.ServerLevel;

/**
 * The day on which what happens to a settler happens (vault {@code Systems/Chronicle.md}): today in live play, the missed day
 * while it is caught up, so that what the settler writes down carries the day of the event.
 */
final class EventDay {

    /** The past day being worked through, empty in live play. */
    private OptionalLong pastDay = OptionalLong.empty();

    /**
     * @param day    the day on which the events happen
     * @param events what happens
     * @return what {@code events} returns
     */
    <T> T during(long day, Supplier<T> events) {
        OptionalLong before = pastDay;
        pastDay = OptionalLong.of(day);
        try {
            return events.get();
        } finally {
            pastDay = before;
        }
    }

    /**
     * @param day    the day on which the events happen
     * @param events what happens
     */
    void run(long day, Runnable events) {
        during(day, () -> {
            events.run();
            return null;
        });
    }

    /**
     * @param live the day in live play
     * @return the day of what happens now: the past day being worked through, else {@code live}
     */
    long or(long live) {
        return pastDay.orElse(live);
    }

    /**
     * @param level the level
     * @return the day of what happens now
     */
    long of(ServerLevel level) {
        return pastDay.orElseGet(() -> DayClock.day(level));
    }
}
