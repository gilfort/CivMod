package com.gilfort.civmod.npc;

import net.minecraft.SharedConstants;

/**
 * The numbers and the plain rules of the vulnerability of settlers (vault {@code Systems/Health.md}, spec #357): how much health a
 * settler has and when it counts as severely injured, which mobs go for it from how far, when a hostile mob counts as a threat and
 * how a flight ends, when a Guard retreats and fights again, and who hears of a death. Everything the flight of a civilian
 * ({@link SettlerFlight}), the Guard, the healing and the Schedule use is named here, so a number is changed in one place.
 */
public final class ThreatRules {

    /** The maximum health of a settler, in health points (ten hearts). */
    public static final double SETTLER_MAX_HEALTH = 20.0;
    /** The health a revived settler has, in health points. */
    public static final float REVIVED_HEALTH = 1.0F;
    /** A settler below this share of its maximum health, in percent, is severely injured. */
    public static final int SEVERE_BELOW_PERCENT = 30;
    /** A settler that has lost less than this share of its maximum health, in percent, has a minor injury (vault {@code Jobs/Doctor.md}). */
    public static final int MINOR_LOST_BELOW_PERCENT = 20;
    /** How far past a settlement border a mob may join the level and still get the goal to go for settlers, in blocks. */
    public static final double MOB_TARGET_RANGE_BLOCKS = 64.0;
    /** Players within this distance of a settler that died hear of it, in blocks. */
    public static final double DEATH_NEWS_RANGE_BLOCKS = 32.0;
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
    /** Walking speed factor of a flight, as of a chase. */
    public static final double FLIGHT_SPEED = 1.0;
    /** A settler this close to its refuge, horizontally, has arrived and stands still, in blocks. */
    public static final double ARRIVED_BLOCKS = 2.5;
    /** A Guard counts as arrived at a spot only within this height difference to it, in blocks. */
    public static final int ARRIVED_HEIGHT_BLOCKS = 2;
    /** Ticks between two looks at the way to the refuge while fleeing (1 second): a Guard moves, a path breaks. */
    public static final int REPATH_TICKS = SharedConstants.TICKS_PER_SECOND;
    /** How far a settler without a refuge runs away from the mob, in blocks. */
    public static final int RUN_AWAY_BLOCKS = 16;
    /** The height the run away may differ by, in blocks. */
    public static final int RUN_AWAY_HEIGHT_BLOCKS = 7;

    private static final int PERCENT = 100;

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
        return guardRetreats(health, maxHealth, GUARD_RETREAT_BELOW_PERCENT);
    }

    /**
     * @param health       the health of a Guard
     * @param maxHealth    its maximum health
     * @param belowPercent the share of its Job, in percent
     * @return whether it breaks off and retreats: its health is below that share of the maximum, strictly
     */
    public static boolean guardRetreats(float health, float maxHealth, int belowPercent) {
        return compareToShare(health, maxHealth, belowPercent) < 0;
    }

    /**
     * @param health    the health of a Guard that retreated
     * @param maxHealth its maximum health
     * @return whether it fights again: its health is above {@value #GUARD_FIGHTS_ABOVE_PERCENT} % of the maximum; the edge is
     *         strict, 16 of 20 still recovers and 17 fights
     */
    public static boolean guardFightsAgain(float health, float maxHealth) {
        return compareToShare(health, maxHealth, GUARD_FIGHTS_ABOVE_PERCENT) > 0;
    }

    /**
     * @param health    the current health
     * @param maxHealth the maximum health
     * @return whether the health is below {@value #SEVERE_BELOW_PERCENT} % of the maximum, so the settler is severely injured; the
     *         edge is strict: 6 of 20 is fine, 5 is not
     */
    public static boolean isSevere(float health, float maxHealth) {
        return compareToShare(health, maxHealth, SEVERE_BELOW_PERCENT) < 0;
    }

    /**
     * @param maxHealth the maximum health
     * @return the least health that is no severe injury ({@link #isSevere}): 6 of 20
     */
    public static float severeBelow(float maxHealth) {
        return maxHealth * SEVERE_BELOW_PERCENT / PERCENT;
    }

    /**
     * @param health    the current health
     * @param maxHealth the maximum health
     * @return whether less than {@value #MINOR_LOST_BELOW_PERCENT} % of the maximum is lost, so an injury is minor; the edge is
     *         strict: 17 of 20 is minor, 16 is not. Full health counts as well
     */
    public static boolean isMinor(float health, float maxHealth) {
        return compareToShare(health, maxHealth, PERCENT - MINOR_LOST_BELOW_PERCENT) > 0;
    }

    /** Negative below, zero at and positive above the given share of the maximum health: the edges of the rules are strict. */
    private static int compareToShare(float health, float maxHealth, int percent) {
        return Float.compare(health * PERCENT, maxHealth * percent);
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
