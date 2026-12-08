package com.gilfort.civmod.job;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;

/**
 * Where one Guard is on its route in Patrol or Roam mode (vault {@code Jobs/Guard.md}, "Modes"): the stop it walks to or waits
 * at, how long it still waits there, and what it learned about the way to the JobBlocks it roams to. The choice of the next stop
 * is the rule of {@link com.gilfort.civmod.settlement.GuardPosts}; this class keeps the state between two decisions. It is not
 * saved: after a reload a Guard starts its route anew. A fight does not touch it, so the Guard returns to where it was.
 */
public final class GuardRoute {

    /** The shortest wait at a stop (10 seconds). */
    public static final int MIN_WAIT_TICKS = 10 * SharedConstants.TICKS_PER_SECOND;
    /** The longest wait at a stop (20 seconds). */
    public static final int MAX_WAIT_TICKS = 20 * SharedConstants.TICKS_PER_SECOND;
    private static final long NOT_WAITING = Long.MIN_VALUE;
    /** Before any path search: no day has been checked yet. */
    private static final long NO_DAY = Long.MIN_VALUE;

    private @Nullable BlockPos stop;
    private long waitUntil = NOT_WAITING;
    /** Whether the wait at the stop is over: the next decision picks the next stop. */
    private boolean leaving;
    /** The stop whose way a path search checked. */
    private @Nullable BlockPos checked;
    /** JobBlocks a path search found no way to, valid for {@link #unreachableDay}. */
    private final Set<BlockPos> unreachable = new HashSet<>();
    private long unreachableDay = NO_DAY;

    /**
     * @return the stop the Guard walks to or waits at, empty before the first pick
     */
    Optional<BlockPos> stop() {
        return Optional.ofNullable(stop);
    }

    /**
     * @return whether the Guard waited long enough at its stop, so the next decision picks the next one
     */
    boolean leaving() {
        return leaving;
    }

    /**
     * Makes a place the stop. Picking the stop the Guard has already (a decision in the middle of the wait) changes nothing.
     *
     * @param next the place
     */
    void moveTo(BlockPos next) {
        if (next.equals(stop) && !leaving) {
            return;
        }
        stop = next.immutable();
        waitUntil = NOT_WAITING;
        leaving = false;
        checked = null;
    }

    /** The Guard has no route (its mode changed, or there is no place to go to): the next decision starts anew. */
    void clear() {
        stop = null;
        waitUntil = NOT_WAITING;
        leaving = false;
        checked = null;
    }

    /**
     * Called every tick the Guard stands at its stop: the first call starts the wait of 10 to 20 seconds.
     *
     * @param now    the game time
     * @param random source of the wait
     * @return whether the wait is over now; the Guard goes on to the next stop
     */
    boolean waitedAtStop(long now, RandomSource random) {
        if (stop == null || leaving) {
            return false;
        }
        if (waitUntil == NOT_WAITING) {
            waitUntil = now + MIN_WAIT_TICKS + random.nextInt(MAX_WAIT_TICKS - MIN_WAIT_TICKS + 1);
            return false;
        }
        if (now < waitUntil) {
            return false;
        }
        waitUntil = NOT_WAITING;
        leaving = true;
        return true;
    }

    /**
     * @param place a place to roam to
     * @param day   the day
     * @return whether a path search found no way to it today
     */
    boolean unreachable(BlockPos place, long day) {
        return unreachableDay == day && unreachable.contains(place);
    }

    void markUnreachable(BlockPos place, long day) {
        if (unreachableDay != day) {
            unreachable.clear();
            unreachableDay = day;
        }
        unreachable.add(place.immutable());
    }

    /**
     * @param place the stop
     * @return whether the way to it was checked since the Guard set out for it
     */
    boolean wayChecked(BlockPos place) {
        return place.equals(checked);
    }

    void markWayChecked(BlockPos place) {
        checked = place.immutable();
    }
}
