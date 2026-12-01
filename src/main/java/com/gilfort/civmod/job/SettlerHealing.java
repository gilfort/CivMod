package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.server.level.ServerLevel;

/**
 * Natural healing of a settler (vault {@code Systems/Health.md}): one health per in-game hour while the settler is not hungry,
 * twice that while it sleeps in its own bed, and none below {@value #SEVERE_PERCENT} % of its health. Below that the settler is
 * severely injured and needs a Doctor or a potion.
 *
 * <p>Live play asks once per decision whether a new clock hour began ({@link #step}); that is a comparison of two numbers, no
 * scan. Catch-up heals once per simulated hour ({@link #catchUpHour}), without the bed bonus because the night is not simulated.
 */
public final class SettlerHealing {

    /** A settler below this share of its maximum health, in percent, is severely injured. */
    public static final int SEVERE_PERCENT = 30;
    /** Health a settler regains in one hour. */
    private static final float HEALTH_PER_HOUR = 1.0F;
    /** Factor on the healing while the settler sleeps in its own bed. */
    private static final int BED_FACTOR = 2;
    private static final int PERCENT = 100;
    /** Marks that no hour was seen yet. */
    private static final long NO_HOUR = Long.MIN_VALUE;

    private final Settler settler;
    private final SettlerMeals meals;
    private final SettlerRest resting;
    /**
     * The clock hour the settler last looked at (not saved: the first look after loading only notes the hour, so a settler loaded
     * again and again does not heal on every load; the hours it missed are caught up).
     */
    private long lastHour = NO_HOUR;

    /**
     * @param settler the settler
     * @param meals   its meals, which tell whether it is hungry
     * @param resting its rest, which tells whether it sleeps in its own bed
     */
    SettlerHealing(Settler settler, SettlerMeals meals, SettlerRest resting) {
        this.settler = settler;
        this.meals = meals;
        this.resting = resting;
    }

    /**
     * @param health    the current health
     * @param maxHealth the maximum health
     * @return whether the health is below {@value #SEVERE_PERCENT} % of the maximum; the edge is strict: 6 of 20 is fine, 5 is not
     */
    public static boolean isSevere(float health, float maxHealth) {
        return health * PERCENT < maxHealth * SEVERE_PERCENT;
    }

    /**
     * @param settler a settler
     * @return whether it is severely injured
     */
    public static boolean isSevere(Settler settler) {
        return isSevere(settler.getHealth(), settler.getMaxHealth());
    }

    /**
     * Live healing, called from every decision: heals when a new clock hour began since the last look. The hour is used up whether
     * the settler healed or not, so a hungry hour is lost. A settler that is away heals nothing.
     *
     * @param level   the level
     * @param clock   the clock time
     * @param dayTime the day time of the decision
     */
    void step(ServerLevel level, long clock, long dayTime) {
        long hour = Math.floorDiv(clock, DayClock.HOUR_TICKS);
        if (hour == lastHour) {
            return;
        }
        boolean firstLook = lastHour == NO_HOUR;
        lastHour = hour;
        if (firstLook || settler.isAway() || !canHeal(level, dayTime)) {
            return;
        }
        settler.heal(sleepsInOwnBed(level) ? HEALTH_PER_HOUR * BED_FACTOR : HEALTH_PER_HOUR);
    }

    /**
     * Healing for one simulated hour of catch-up, under the same conditions as live play but never with the bed bonus.
     *
     * @param level   the level
     * @param dayTime the day time of the simulated hour
     */
    void catchUpHour(ServerLevel level, long dayTime) {
        if (canHeal(level, dayTime)) {
            settler.heal(HEALTH_PER_HOUR);
        }
    }

    /** Hurt, not severely, and not hungry. The cheap checks come first. */
    private boolean canHeal(ServerLevel level, long dayTime) {
        return settler.getHealth() < settler.getMaxHealth() && !isSevere(settler)
                && meals.hungerState(meals.lookup(level, dayTime)::hasFood).isEmpty();
    }

    private boolean sleepsInOwnBed(ServerLevel level) {
        return settler.isSleeping() && resting.sleepsInOwnBed(level);
    }
}
