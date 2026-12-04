package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.server.level.ServerLevel;

/**
 * Natural healing of a settler (vault {@code Systems/Health.md}): one health per in-game hour while the settler is not hungry,
 * twice that while it sleeps in its own bed or lies in its Infirmary bed, and none below
 * {@value ThreatRules#SEVERE_BELOW_PERCENT} % of its health. Below that the settler is severely injured and needs a Doctor or a
 * potion.
 *
 * <p>Live play asks once per decision whether a new clock hour began ({@link #step}); that is a comparison of two numbers, no
 * scan. Catch-up heals once per simulated hour ({@link #catchUpHour}), without the bed bonus because the night is not simulated.
 */
public final class SettlerHealing {

    /** Health a settler regains in one hour. */
    private static final float HEALTH_PER_HOUR = 1.0F;
    /** Factor on the healing while the settler sleeps in its own bed or lies in its Infirmary bed. */
    private static final int BED_FACTOR = 2;
    /** Marks that no hour was seen yet. */
    private static final long NO_HOUR = Long.MIN_VALUE;

    private final Settler settler;
    private final SettlerMeals meals;
    private final SettlerRest resting;
    private final InfirmaryBedRest bedRest;
    /**
     * The clock hour the settler last looked at (not saved: the first look after loading only notes the hour, so a settler loaded
     * again and again does not heal on every load; the hours it missed are caught up).
     */
    private long lastHour = NO_HOUR;

    /**
     * @param settler the settler
     * @param meals   its meals, which tell whether it is hungry
     * @param resting its rest, which tells whether it sleeps in its own bed
     * @param bedRest which tells whether it lies in its Infirmary bed
     */
    SettlerHealing(Settler settler, SettlerMeals meals, SettlerRest resting, InfirmaryBedRest bedRest) {
        this.settler = settler;
        this.meals = meals;
        this.resting = resting;
        this.bedRest = bedRest;
    }

    /**
     * @param settler a settler
     * @return whether it is severely injured
     */
    public static boolean isSevere(Settler settler) {
        return ThreatRules.isSevere(settler.getHealth(), settler.getMaxHealth());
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
        settler.heal(restsInBed(level) ? HEALTH_PER_HOUR * BED_FACTOR : HEALTH_PER_HOUR);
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

    private boolean restsInBed(ServerLevel level) {
        return settler.isSleeping() && resting.sleepsInOwnBed(level) || bedRest.liesInBed(level);
    }
}
