package com.gilfort.civmod.npc;

import net.minecraft.SharedConstants;

/**
 * The numbers and the plain rules of what a mob does to a settler's behaviour (vault {@code Systems/Health.md}, spec #357):
 * when a hostile mob counts as a threat, how long a settler stays awake after the last one, and how a flight ends. Everything
 * the flight of a civilian ({@link SettlerFlight}) and the Schedule use is named here, so a number is changed in one place.
 */
public final class ThreatRules {

    /** A mob that targets the settler from within this distance keeps it from lying down, in blocks. */
    public static final double THREAT_RANGE_BLOCKS = 16.0;
    /** A settler lies down again only after this long without a threat (10 seconds). */
    public static final long CALM_TICKS = 10L * SharedConstants.TICKS_PER_SECOND;
    /**
     * A flight goes on while a mob that targets the settler is within this distance, in blocks. A zombie picks its target from
     * 35 blocks, so the mob that has just picked the settler must still count from there.
     */
    public static final double FLIGHT_RANGE_BLOCKS = 40.0;
    /** How far around itself a settler looks for a Guard to run to, in blocks (the range of a help call). */
    public static final double GUARD_SEARCH_BLOCKS = 32.0;
    /** A Guard retreats to its Guard Post when its health falls below this share of the maximum, in percent. */
    public static final int GUARD_RETREAT_BELOW_PERCENT = 50;
    /** A Guard that retreated fights again when its health is above this share of the maximum, in percent. */
    public static final int GUARD_FIGHTS_ABOVE_PERCENT = 80;
    /** A help call stands for this long (30 seconds): a Guard that has not met the threat by then goes back to its duty. */
    public static final long HELP_CALL_TICKS = 30L * SharedConstants.TICKS_PER_SECOND;
    /** A Guard that has not reached its Guard Post after this long (1 minute) rests where it stands. */
    public static final long RETREAT_GIVE_UP_TICKS = 60L * SharedConstants.TICKS_PER_SECOND;
    private static final int PERCENT = 100;
    /** Walking speed factor of a flight, as of a chase. */
    public static final double FLIGHT_SPEED = 1.0;
    /** A settler this close to its refuge, horizontally, has arrived and stands still, in blocks. */
    public static final double ARRIVED_BLOCKS = 2.5;
    /** Ticks between two looks at the way to the refuge while fleeing (1 second): a Guard moves, a path breaks. */
    public static final int REPATH_TICKS = SharedConstants.TICKS_PER_SECOND;
    /** How far a settler without a refuge runs away from the mob, in blocks. */
    public static final int RUN_AWAY_BLOCKS = 16;
    /** The height the run away may differ by, in blocks. */
    public static final int RUN_AWAY_HEIGHT_BLOCKS = 7;

    private ThreatRules() {
    }

    /**
     * @param mobAlive       whether the mob lives and is in the world
     * @param targetsSettler whether it has the settler as its target
     * @param distanceBlocks the distance between them
     * @return whether the mob keeps a flight going: it is after the settler from within {@link #FLIGHT_RANGE_BLOCKS}
     */
    public static boolean keepsFlightGoing(boolean mobAlive, boolean targetsSettler, double distanceBlocks) {
        return mobAlive && targetsSettler && distanceBlocks <= FLIGHT_RANGE_BLOCKS;
    }

    /**
     * @param mobAlive       whether the mob lives and is in the world
     * @param targetsSettler whether it has the settler as its target
     * @param distanceBlocks the distance between them
     * @return whether the mob keeps the settler from lying down: it is after the settler from within
     *         {@link #THREAT_RANGE_BLOCKS}
     */
    public static boolean keepsSettlerUp(boolean mobAlive, boolean targetsSettler, double distanceBlocks) {
        return mobAlive && targetsSettler && distanceBlocks <= THREAT_RANGE_BLOCKS;
    }

    /**
     * @param health    the health of a Guard
     * @param maxHealth its maximum health
     * @return whether the Guard breaks off and retreats: its health is below {@value #GUARD_RETREAT_BELOW_PERCENT} % of the
     *         maximum; the edge is strict, 10 of 20 still fights and 9 retreats
     */
    public static boolean guardRetreats(float health, float maxHealth) {
        return health * PERCENT < maxHealth * GUARD_RETREAT_BELOW_PERCENT;
    }

    /**
     * @param health    the health of a Guard that retreated
     * @param maxHealth its maximum health
     * @return whether it fights again: its health is above {@value #GUARD_FIGHTS_ABOVE_PERCENT} % of the maximum; the edge is
     *         strict, 16 of 20 still recovers and 17 fights
     */
    public static boolean guardFightsAgain(float health, float maxHealth) {
        return health * PERCENT > maxHealth * GUARD_FIGHTS_ABOVE_PERCENT;
    }

    /**
     * @param lastThreatTick the game time a mob last kept the settler up
     * @param now            the game time now
     * @return whether the settler had {@link #CALM_TICKS} without a threat since then
     */
    public static boolean isCalm(long lastThreatTick, long now) {
        return now - lastThreatTick >= CALM_TICKS;
    }
}
