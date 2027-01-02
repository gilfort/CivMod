package com.gilfort.civmod.job;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.Stage;
import com.gilfort.civmod.entertainment.Tavern;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.Schedule.Decision;
import com.gilfort.civmod.job.Schedule.Intent;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.StockRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * The catch-up runner of one settler (vault {@code Systems/Settlement.md}): the missed time while it was unloaded, the
 * scan readiness that lets {@link CatchUp} run it, and the simulation of each missed hour: needs, meals and foraging
 * on the spot, work through the category loops, the Tavern evening. While it runs the settler is quiet: no effects,
 * messages or thought bubbles. The live intents and the catch-up intents stay apart on purpose (vault
 * {@code Systems/Architecture.md}, decision of 2026-10-20); only the Schedule snapshot is shared ({@link SettlerSnapshots}).
 */
final class SettlerCatchUp {

    /** Minimum missed time that is caught up (2 real minutes). */
    static final long MIN_GAP = 2400;
    /** Schedule decisions per catch-up step at most (meals in a row; guards against a meal that never ends). */
    private static final int DECISIONS = 64;

    private final SettlerWork shell;
    private final Settler settler;
    /** The missed time waiting to be caught up. */
    private final CatchUpWindow window = new CatchUpWindow();
    private @Nullable SettlerJob busyJob;
    private boolean quiet;
    /** What the running catch-up produced. */
    private CatchUpCounters counters = CatchUpCounters.NONE;

    /**
     * @param shell the Settler Shell
     */
    SettlerCatchUp(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    /**
     * @return whether the settler is caught up (no effects, messages or sounds)
     */
    boolean quiet() {
        return quiet;
    }

    /**
     * Runs something as while catching up: effects, messages and thought bubbles are held back.
     *
     * @param action what to run
     */
    void quietly(Runnable action) {
        boolean was = quiet;
        quiet = true;
        try {
            action.run();
        } finally {
            quiet = was;
        }
    }

    /**
     * @return whether missed time is waiting to be caught up
     */
    boolean pending() {
        return window.pending();
    }

    /** The Job that took all the work time left in the last simulated hour, if one did ({@link SpecialistPreference}). */
    Optional<SettlerJob> busyJob() {
        return Optional.ofNullable(busyJob);
    }

    /**
     * Sets missed time to catch up (tests).
     *
     * @param from clock at which the settler was unloaded
     * @param to   clock at which it was loaded again
     */
    void set(long from, long to) {
        window.set(from, to);
    }

    /**
     * @return start of the missed time (capped to the maximum number of days)
     */
    long from() {
        return window.cappedFrom(CivModConfig.CATCH_UP_MAX_DAYS.get());
    }

    /**
     * @return end of the missed time
     */
    long to() {
        return window.to();
    }

    /**
     * @param clock the clock at saving
     * @return the catch-up bookkeeping to save
     */
    WorkSave.CatchUpState save(long clock) {
        return window.save(clock);
    }

    /**
     * @param saved the saved catch-up bookkeeping
     */
    void restore(WorkSave.CatchUpState saved) {
        window.restore(saved);
    }

    /**
     * First tick after loading: remembers the missed time for the catch-up simulation. Every tick; does nothing later.
     *
     * @param level the level
     */
    void noticeMissedTime(ServerLevel level) {
        window.resolveSaved(level.getOverworldClockTime(), MIN_GAP, settler.isHomeless());
    }

    /**
     * Registers the missed time with {@link CatchUp} once every block the settler needs is ready; drops it when the
     * settlement is gone.
     *
     * @param level the level
     */
    void registerWhenReady(ServerLevel level) {
        if (!window.pending() || window.registered()) {
            return;
        }
        if (SettlementData.get(level).settlement(settler.getSettlementId()).isEmpty()) {
            window.drop();
        } else if (scanReady(level)) {
            window.register();
            CatchUp.register(level, settler);
        }
    }

    /**
     * Whether all blocks the settler needs are loaded and a scan result exists. It also starts the scan of every block that
     * has none yet, so the answer changes on a later call: the caller asks again until it holds.
     *
     * @param level the level
     * @return whether the catch-up can run (false as well when the settlement is gone)
     */
    boolean scanReady(ServerLevel level) {
        SettlementData data = SettlementData.get(level);
        Optional<Settlement> settlement = data.settlement(settler.getSettlementId());
        if (settlement.isEmpty()) {
            return false;
        }
        for (SettlementBlock block : settlement.get().blocks()) {
            if (ClerkStorage.isPantry(block) && !level.isLoaded(block.pos())) {
                // Food points must be loaded.
                return false;
            }
            if (ClerkStorage.isClerk(block) && (!level.isLoaded(block.pos())
                    || !ClerkStorage.activeStorage(block).stream().allMatch(level::isLoaded))) {
                // Clerks serve tools and inputs from their linked storage in catch-up.
                return false;
            }
        }
        long clock = level.getOverworldClockTime();
        for (SettlerJob job : settler.getWorkingJobs()) {
            Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock()).filter(found -> found.settlement() == settlement.get());
            CategoryLoop loop = shell.loop(job);
            if (site.isEmpty() || loop == null || !site.get().block().connected()) {
                continue;
            }
            if (!loop.catchUpReady(level, job, site.get(), DayClock.day(clock), DayClock.dayTime(clock))) {
                return false;
            }
        }
        // A settler without a Job helps at a block: its scan must be ready as well.
        return shell.laborer().catchUpReady(level, DayClock.day(clock), DayClock.dayTime(clock));
    }

    /**
     * Prepares a catch-up run.
     */
    void start() {
        counters = CatchUpCounters.start(Math.max(0, window.to() - from()) / (double) DayClock.DAY_TICKS);
        quiet = true;
        shell.allLoops().forEach(CategoryLoop::startCatchUp);
        shell.workplaces().all().forEach(workplace -> workplace.setCatchUpEnded(false));
        busyJob = null;
    }

    /**
     * Ends a catch-up run and logs what happened.
     *
     * @param level the level
     */
    void finish(ServerLevel level) {
        CivMod.LOGGER.info("Catch-up {}: {} day(s), {} item(s), {} meal(s), skills {}", settler.getName().getString(),
                String.format(Locale.ROOT, "%.1f", counters.days()), counters.items(), counters.meals(),
                settler.getSkills().snapshot());
        shell.allLoops().forEach(loop -> loop.catchUpFinished(level));
        // Foraging that is over came back during the run (Schedule); one still going on continues live.
        window.clear();
        quiet = false;
        // Live play chooses anew.
        shell.laborer().interrupt(level);
        shell.netherTrips().afterCatchUp(level);
        shell.workplaces().all().stream().filter(Workplace::catchUpEnded).forEach(workplace -> {
            workplace.setStatus(JobStatus.DROP_OFF_FULL);
            workplace.setCatchUpEnded(false);
        });
    }

    /**
     * Simulates one hour of missed time (hour 0 = 06:00).
     *
     * @param level the level
     * @param day   the day
     * @param hour  the hour of the awake day (0–13)
     * @return the number of production rolls
     */
    int simulateHour(ServerLevel level, long day, int hour) {
        long hourStart = day * DayClock.DAY_TICKS + hour * DayClock.HOUR_TICKS;
        return shell.onDayResult(day, () -> GrantClock.at(hourStart, () -> simulateHourOf(level, day, hour)));
    }

    private int simulateHourOf(ServerLevel level, long day, int hour) {
        long hourStart = day * DayClock.DAY_TICKS + hour * DayClock.HOUR_TICKS;
        long from = Math.max(hourStart, from());
        long to = Math.min(hourStart + DayClock.HOUR_TICKS, window.to());
        if (to <= from || settler.isHomeless()) {
            return 0;
        }
        // Progress is saved: a settler unloaded during the run continues later instead of repeating hours.
        window.advanceTo(to);
        MissionLoop missions = shell.missions();
        if ((missions.departed() && !missions.returnInCatchUp(level, from, to)) || settler.isRemoved()) {
            // On the mission all hour (no hunger, no work), or died on it.
            return 0;
        }
        NetherTrips trips = shell.netherTrips();
        // Unloaded on a trip of an earlier day: home first, then the day as usual.
        trips.endEarlierTrip(level, day);
        // The same daily offset as in live play; the hourly segments only approximate it (accepted).
        Schedule.DayTimes times = shell.dayTimes(day);
        long workEndDayTime = times.workEnd();
        long workEndTick = day * DayClock.DAY_TICKS + workEndDayTime;
        // Not up before its waking time (Schedule): the day starts then. A Clerk's early start before 06:00 is not
        // simulated (hour 0 begins at 06:00; accepted).
        from = Math.max(from, day * DayClock.DAY_TICKS + times.wake());
        if (to <= from) {
            return 0;
        }
        if (trips.isAway()) {
            return netherHour(level, day, from, to, times);
        }
        long dayTime = from - day * DayClock.DAY_TICKS;
        long hourDayTime = dayTime;
        // A window over by this hour ends its job's work, as it does live.
        shell.hours().passed(level, settler.getWorkingJobs(), hourDayTime);
        // A patient does no work and goes nowhere in the evening.
        InfirmaryBedRest bedRest = shell.bedRest();
        bedRest.releaseIfFull(level);
        boolean abed = bedRest.keptInBed(level);
        if (abed) {
            shell.guards().restedInCatchUp(to);
        }

        // The same need rules as live: the first hour of a day is its wake-up.
        SettlerMeals meals = shell.meals();
        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
        shell.needs().step(level, day, dayTime, foodLookup::hasFood);

        // Start of the hour: back from foraging, the morning plan, a meal if hungry.
        if (decide(level, day, dayTime) == Intent.FORAGE) {
            // Away while foraging (no hunger, no work).
            if (to <= workEndTick) {
                return 0;
            }
            // Back at the end of work (the Schedule hands out the food): the rest of the hour is an ordinary evening.
            from = workEndTick;
            dayTime = workEndDayTime;
            decide(level, day, dayTime);
        }
        long awake = to - from;
        long work = Math.max(0, Math.min(to, workEndTick) - from);

        double share = Fatigue.expectedWorkShare();
        double factor = settler.getWorkingJobs().stream()
                .filter(job -> job.openAt(hourDayTime) && !ended(job) && SettlerWork.connected(level, job) && !trips.over(job, day)).findFirst()
                .map(job -> SettlerMeals.hungerFactor(settler, job)).orElse(0.0);
        meals.exhaust(level, awake, abed ? 0.0 : work * share * factor);

        // After the hour's hunger: a meal if hungry; starving stops the work.
        int rolls = 0;
        if (decide(level, day, dayTime) == Intent.WORK && work > 0 && !abed) {
            // The blessing counts where it falls into the simulated work time.
            double workShare = share * CivModConfig.CATCH_UP_MULTIPLIER.get();
            SimulatedSpan span = new SimulatedSpan(hourDayTime, from, from + work, work * workShare);
            // Writing and reading a book take their time off the job work.
            long jobWork = work - shell.books().catchUp(work, hourDayTime);
            rolls = simulateWork(level, day, jobWork * workShare, span);
        }
        // A settler away heals nothing.
        if (!trips.isAway()) {
            shell.healing().catchUpHour(level, dayTime);
        }
        bedRest.releaseIfFull(level);
        endWork(level, day, to, workEndDayTime, dayTime);
        if (!abed) {
            eveningAtTavern(level, day, to);
        }
        return rolls;
    }

    /**
     * One simulated hour of a Netherminer that is behind the portal, as live: hunger runs, it eats from its pockets and
     * nothing else is decided until it is back.
     *
     * @return the number of production rolls
     */
    private int netherHour(ServerLevel level, long day, long from, long to, Schedule.DayTimes times) {
        NetherTrips trips = shell.netherTrips();
        SettlerMeals meals = shell.meals();
        long workEndTick = day * DayClock.DAY_TICKS + times.workEnd();
        double share = Fatigue.expectedWorkShare();
        double factor = trips.job().map(job -> SettlerMeals.hungerFactor(settler, job)).orElse(0.0);
        meals.exhaust(level, to - from, Math.max(0, Math.min(to, workEndTick) - from) * share * factor);
        boolean ate = false;
        while (settler.getFood().level() < SettlerFood.HUNGRY && meals.eatFromPockets(level, day)) {
            ate = true;
        }
        if (ate) {
            counters = counters.withMeal();
        }
        int rolls = trips.catchUpHour(level, day, from, to, share * CivModConfig.CATCH_UP_MULTIPLIER.get());
        if (!trips.isAway()) {
            boolean abed = shell.bedRest().keptInBed(level);
            endWork(level, day, to, times.workEnd(), to - day * DayClock.DAY_TICKS);
            if (!abed) {
                eveningAtTavern(level, day, to);
            }
        }
        return rolls;
    }

    /** The end of work, if the simulated hour reaches it: with its evening meal. */
    private void endWork(ServerLevel level, long day, long to, long workEndDayTime, long dayTime) {
        if (to >= day * DayClock.DAY_TICKS + workEndDayTime) {
            shell.endDay(level);
            // Work is over: the evening meal.
            decide(level, day, Math.max(dayTime, workEndDayTime));
        }
    }

    /** The Tavern evening, if the simulated hour reaches its end; for a settler that is not kept in bed. */
    private void eveningAtTavern(ServerLevel level, long day, long to) {
        if (to >= day * DayClock.DAY_TICKS + ClerkStorage.TAVERN_SHIFT_END && !GuardDuty.holdsGuardJob(settler)) {
            // The whole Tavern evening was missed (one that is still going on is lived and counted live).
            Tavern.catchUp(level, settler, day);
            // The Bard's missed day: a flat point, nothing played.
            Stage.catchUp(level, settler, day);
        }
    }

    /**
     * Asks the Schedule what the settler does during catch-up and simulates meals and the start of foraging on the
     * spot (no walking, no messages), until the Schedule asks for something else.
     *
     * @param level   the level
     * @param day     the day
     * @param dayTime the day time of the decision
     * @return {@link Intent#FORAGE} while foraging, otherwise the intent of the last decision ({@link Intent#WORK},
     *         {@link Intent#IDLE} when starving, an evening intent after work)
     */
    private Intent decide(ServerLevel level, long day, long dayTime) {
        SettlerMeals meals = shell.meals();
        SettlerFood food = settler.getFood();
        int levelBefore = food.level();
        boolean noFood = false;
        try {
            for (int step = 0; step < DECISIONS; step++) {
                SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
                Schedule.Snapshot snapshot = shell.snapshots().of(level, day, dayTime, foodLookup, SettlerSnapshots.Facts.catchUp(noFood));
                Optional<Intent> body = Schedule.wakeUp(snapshot);
                if (body.isPresent()) {
                    // Only foraging settles the body in catch-up (awake, no skipped night).
                    if (body.get() == Intent.FORAGE) {
                        return Intent.FORAGE;
                    }
                    // END_FORAGING: back with the day's food, which is not a meal.
                    int beforeReturn = food.level();
                    shell.returnFromForaging();
                    levelBefore += food.level() - beforeReturn;
                    continue;
                }
                Decision decision = Schedule.next(snapshot);
                meals.mark(decision, day, dayTime);
                int foodBefore = food.level();
                int pocketsBefore = meals.provisions();
                switch (decision.intent()) {
                    case EAT_FROM_POCKETS -> meals.eatFromPockets(level, day);
                    case EAT_UNTIL_FULL -> {
                        while (meals.eatFromPockets(level, day)) {
                            // Until nothing fits any more.
                        }
                    }
                    case FETCH_FOOD -> meals.visitFoodPointNow(level, foodLookup.get().orElseThrow(), decision.purpose(), day, dayTime);
                    case START_FORAGING -> {
                        meals.startForagingNow(day);
                        return Intent.FORAGE;
                    }
                    case WAIT_FOR_FOOD -> {
                        // Waiting at a Pantry's queue: no work this hour (a Tavern Host waits at its own counter, at work);
                        // the Schedule sends it foraging once the 2 hours are over.
                        return shell.counters().ownPantry().isPresent() ? Intent.WORK : Intent.IDLE;
                    }
                    default -> {
                        return decision.intent();
                    }
                }
                // A meal that found nothing to take counts as no food, so the Schedule decides again without it.
                noFood = food.level() == foodBefore && meals.provisions() == pocketsBefore;
            }
            return Intent.IDLE;
        } finally {
            if (food.level() > levelBefore) {
                counters = counters.withMeal();
            }
            settler.getInventory().setChanged();
        }
    }

    /**
     * Simulates some work ticks during catch-up through the category loops, in job priority order.
     *
     * @param span the simulated day time and work span of the hour
     * @return the number of rolls
     */
    private int simulateWork(ServerLevel level, long day, double workTicks, SimulatedSpan span) {
        int rolls = 0;
        double remaining = workTicks;
        busyJob = null;
        for (SettlerJob job : settler.getWorkingJobs()) {
            if (!job.openAt(span.dayTime()) || ended(job) || remaining <= 0.0 || !SettlerWork.connected(level, job)) {
                continue;
            }
            CategoryLoop loop = shell.loop(job);
            if (loop == null) {
                endJob(job.jobBlock());
                continue;
            }
            CategoryLoop.SimulatedWork simulated = loop.simulateWork(level, job, day, remaining, span);
            rolls += simulated.rolls();
            if (simulated.remaining() < remaining) {
                settler.showJob(job);
            }
            remaining = simulated.remaining();
            if (remaining <= 0.0) {
                busyJob = job;
            }
        }
        boolean onlyApprentice = settler.getWorkingJobs().isEmpty() && !settler.getJobs().isEmpty();
        if (remaining > 0.0 && !onlyApprentice) {
            // No Job of the list can use the time left: the Laborer helps, at a fraction of the speed.
            rolls += shell.laborer().simulate(level, day, remaining, span);
        }
        return rolls;
    }

    /**
     * Ends a job for the rest of the catch-up run (it shows "Drop-off full" afterwards).
     *
     * @param jobBlock the JobBlock position
     */
    void endJob(BlockPos jobBlock) {
        shell.workplace(jobBlock).setCatchUpEnded(true);
    }

    private boolean ended(SettlerJob job) {
        return shell.workplaces().existing(job.jobBlock()).map(Workplace::catchUpEnded).orElse(false);
    }

    /**
     * Delivers output straight into the drop-off; what does not fit goes into the buffer.
     *
     * @param level   the level
     * @param site    the JobBlock site
     * @param stacks  the output
     * @param dayTime the simulated day time, at which Clerk access is checked
     * @return false when the buffer is full as well (the job ends)
     */
    boolean deliverDirect(ServerLevel level, JobBlockSite site, List<ItemStack> stacks, long dayTime) {
        // No walking in catch-up; a Clerk drop-off takes into its linked storage at any time.
        Stock dropOff = ClerkStorage.dropOff(level, site.dropOff());
        JobBuffer buffer = shell.workplace(site.pos()).buffer();
        for (ItemStack stack : stacks) {
            ItemStack rest = dropOff.insert(stack);
            counters = counters.withItems(stack.getCount() - rest.getCount());
            if (!rest.isEmpty()) {
                buffer.add(rest);
                counters = counters.withItems(rest.getCount());
            }
        }
        // A delivery into a Clerk: its stock rules are checked right away; a harvest in a drop-off may be a pickup.
        StockRules.check(level, site.dropOff(), dayTime);
        Pickups.delivered(level, site, !buffer.isEmpty());
        return !buffer.isFull();
    }
}
