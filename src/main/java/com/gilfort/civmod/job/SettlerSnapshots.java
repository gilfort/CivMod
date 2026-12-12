package com.gilfort.civmod.job;

import java.util.function.BooleanSupplier;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.Tavern;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;

/**
 * Builds the {@link Schedule.Snapshot} of a settler, for a live decision and a simulated catch-up hour alike: the one
 * place where the two read the settler (vault {@code Systems/Architecture.md}, decision of 2026-10-20). What differs
 * between them comes in as {@link Facts}.
 */
final class SettlerSnapshots {

    private final SettlerWork shell;
    private final SettlerMeals meals;

    /**
     * @param shell the Settler Shell (day times)
     * @param meals the settler's meals (pockets, food points)
     */
    SettlerSnapshots(SettlerWork shell, SettlerMeals meals) {
        this.shell = shell;
        this.meals = meals;
    }

    /**
     * The facts of a Schedule snapshot in which a live decision and a simulated catch-up hour differ; everything else
     * is read from the settler the same way for both ({@link #of}).
     *
     * @param nightSkipped    whether the night was skipped since the last decision
     * @param sleeping        whether the settler is asleep
     * @param activity        the current activity
     * @param jobStepHolds    whether the current job step holds the decision
     * @param deliveryPending whether a job has items to deliver to a drop-off that is not full, looked up once when asked
     * @param noFood          whether a meal just found nothing to take, so no food point or pocket food counts for
     *                        this decision
     * @param tavern          whether the settler goes to the Tavern this evening
     */
    record Facts(boolean nightSkipped, boolean sleeping, Activity activity, BooleanSupplier jobStepHolds,
            BooleanSupplier deliveryPending, boolean noFood, BooleanSupplier tavern) {

        /**
         * Catch-up: awake, no skipped night (catch-up runs whole hours of the day), idle, no job step holding the
         * decision (work is simulated per hour), nothing left to deliver (output goes straight to the drop-off), no walk
         * to the Tavern (a missed Tavern evening is simulated apart, {@link Tavern#catchUp}).
         *
         * @param noFood whether a meal just found nothing to take
         */
        static Facts catchUp(boolean noFood) {
            boolean nightSkipped = false;
            boolean sleeping = false;
            Activity activity = Activity.IDLE;
            BooleanSupplier jobStepHolds = () -> false;
            BooleanSupplier deliveryPending = () -> false;
            return new Facts(nightSkipped, sleeping, activity, jobStepHolds, deliveryPending, noFood, () -> false);
        }
    }

    /**
     * Builds the Schedule snapshot. Food points are looked up (once) only if a rule asks; the job step is asked only
     * during a job step.
     *
     * @param level      the level
     * @param day        the day
     * @param dayTime    the day time
     * @param foodLookup the food points, looked up once when asked
     * @param facts      what differs between a live decision and catch-up ({@link Facts#catchUp})
     * @return the snapshot
     */
    Schedule.Snapshot of(ServerLevel level, long day, long dayTime, SettlerMeals.FoodLookup foodLookup, Facts facts) {
        Settler settler = shell.settler();
        SettlerFood food = settler.getFood();
        boolean noFood = facts.noFood();
        return new Schedule.Snapshot(day, dayTime, food.level(), meals.provisions(),
                CivModConfig.PROVISION_NUTRITION.get(), !noFood && meals.hasPocketMeal(),
                () -> !noFood && foodLookup.get().isPresent(), () -> meals.pantryToWaitAt(level).isPresent(), settler.isHomeless(),
                facts.sleeping(), food.forageDay(), facts.nightSkipped(), facts.activity(), facts.jobStepHolds(),
                food.morningDay() == day, food.eatenDay() == day, meals.waitStart(day), facts.deliveryPending(), facts.tavern(),
                shell.dayTimes(day), settler.getFlight().recentlyThreatened(level.getGameTime()),
                Participation.FORAGING.includes(settler));
    }
}
