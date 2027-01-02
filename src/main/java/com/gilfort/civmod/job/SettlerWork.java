package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.BiomeBonus;
import com.gilfort.civmod.api.BlockingReason;
import com.gilfort.civmod.api.Entertain;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.guard.Control;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.job.Schedule.Decision;
import com.gilfort.civmod.job.Schedule.Intent;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.google.common.base.Suppliers;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * The Settler Shell (vault {@code Systems/Job Categories.md}): the behaviour shared by every Job Category – schedule,
 * walking / anti-stuck, food, sleep, job priorities, EXP, one {@link Workplace} per job (buffer, status, work place of
 * the day, scan) with delivery and the catch-up driver. It picks the first job of the priority list that can work and
 * hands control to the {@link CategoryLoop} of that job's {@link JobCategory}.
 * <p>
 * Decisions run every {@value #DECISION_INTERVAL} ticks (staggered per settler): the {@link Schedule} decides from a
 * snapshot, the shell acts on its intent; movement uses vanilla navigation. Meal intents are carried out by
 * {@link SettlerMeals}, rest intents by {@link SettlerRest}; they answer with a {@link BodyStep} that only the shell
 * applies.
 */
public final class SettlerWork {

    /** Ticks between decisions. */
    public static final int DECISION_INTERVAL = 100;
    /**
     * Start of the end-of-work window (17:30; day time 0 = 06:00); each settler's work ends at its daily offset inside
     * the window ({@link #dayTimes}).
     */
    public static final long WORK_END = 11500;
    /** Daily scans that start within this many day ticks are spread randomly over that window. */
    public static final int SCAN_SPREAD_TICKS = 1200;
    /** Reach for walking targets (category loops may use a different one for their steps). */
    static final double REACH = 2.5;

    /** Start of the going-to-bed window (20:00); each settler goes to bed at its daily offset inside the window. */
    public static final long SLEEP_TIME = 14000;

    /**
     * Where a settler spends the night.
     *
     * @param pos   the bed head, straw bed spot or ground spot
     * @param bed   whether it is a real bed
     * @param straw the straw bed spot (null for a bed or the bare ground)
     */
    public record RestPlace(BlockPos pos, boolean bed, SettlerBeds.@Nullable StrawSpot straw) {
    }

    private final Settler settler;
    /** One Workplace per JobBlock the settler works for. */
    private final Workplaces workplaces;
    /** The work loops and which job each one runs. */
    private final SettlerLoops loops;
    private final EventDay eventDay = new EventDay();
    /** The visit of a hurt settler to an Infirmary. */
    private final SettlerPatient patient;
    /** The timed speed boost from a {@code WorkSpeed} effect (saved with the settler). */
    private SpeedBoost speedBoost = SpeedBoost.NONE;
    /** The Control of the day (saved with the settler). */
    private Control control = Control.NONE;
    private final Laborer laborer;
    /** The trades the settler makes as a Guard. */
    private final ControlTrades controlTrades;

    private Activity activity = Activity.IDLE;
    /** Whether the last applied job step is a work break (the settler sits at the end of the decision). */
    private boolean breakApplied;
    /** Whether the settler is in a work break whose sitting was already decided (not saved: it sits again after loading). */
    private boolean breakStarted;
    private @Nullable SettlerJob activeJob;
    /** Walking and anti-stuck: the target and the progress towards it. */
    private final SettlerMovement movement;
    /** Builds the Schedule snapshot for live decisions and catch-up. */
    private final SettlerSnapshots snapshots;
    private long lastClock = -1;
    /** Meals: carries out the meal intents of the Schedule. */
    private final SettlerMeals meals;
    /** Rest: carries out the rest intents of the Schedule. */
    private final SettlerRest resting;
    /** A patient with a bed of an Infirmary: goes before the Schedule. */
    private final InfirmaryBedRest bedRest;
    /** Tavern: books a seat in the evening and sits there. */
    private final SettlerDrinks drinks;
    private final SettlerTavern tavern;
    private final SettlerSchool school;
    private final SettlerBookStudy books;
    /** Needs: the need tier and the limit it puts on the level the settler works at. */
    private final SettlerNeeds needs;
    /** Social life: the meeting check, the greetings and the conversations it leads to. */
    private final SettlerSocial social;
    /** What the meeting check reads of the settler: asleep, unseen, threatened, busy. */
    private final SocialSituation situation;
    /** Natural healing: one health an hour while not hungry, none when severely injured. */
    private final SettlerHealing healing;
    /** What this settler can reach of the Clerk counters and Pantries. */
    private final CounterAccess counters;
    /** Delivering a job's buffer to its drop-off. */
    private final SettlerDelivery delivery;
    /** The time windows of the jobs. */
    private final JobHours hours;
    /** Thought bubbles: sent when what the settler does changes. */
    private final SettlerThoughts thoughts;
    /** What the settler shows: thought bubbles and the held item. */
    private final SettlerDisplay display;
    /** EXP per job and the XP counter. */
    private final SettlerExp exp;

    /** Catch-up: the missed time while unloaded and its simulation; quiet while it runs. */
    private final SettlerCatchUp catchUp;

    /** @param settler the settler */
    public SettlerWork(Settler settler) {
        this.settler = settler;
        workplaces = new Workplaces(settler);
        catchUp = new SettlerCatchUp(this);
        counters = new CounterAccess(settler);
        loops = new SettlerLoops(this);
        delivery = new SettlerDelivery(this, loops, counters);
        hours = new JobHours(this, delivery);
        patient = new SettlerPatient(this, loops.guards());
        laborer = new Laborer(this);
        thoughts = new SettlerThoughts(settler);
        display = new SettlerDisplay(this, thoughts);
        exp = new SettlerExp(settler, this, catchUp, thoughts);
        meals = new SettlerMeals(this);
        resting = new SettlerRest(settler);
        movement = new SettlerMovement(settler, resting);
        snapshots = new SettlerSnapshots(this, meals);
        bedRest = new InfirmaryBedRest(this);
        drinks = new SettlerDrinks(this);
        tavern = new SettlerTavern(this, drinks);
        school = new SettlerSchool(this);
        books = new SettlerBookStudy(this, movement);
        needs = new SettlerNeeds(this);
        social = new SettlerSocial(settler);
        situation = new SocialSituation(this, loops, movement, school, social);
        healing = new SettlerHealing(settler, meals, resting, bedRest);
        controlTrades = new ControlTrades(settler);
    }

    /** @return every work loop of this settler (the category loops and the Deliveryman's) */
    List<CategoryLoop> allLoops() {
        return loops.all();
    }

    /** Runs one decision now (for tests; live decisions run every {@value #DECISION_INTERVAL} ticks). */
    public void decideNow(ServerLevel level) {
        decide(level);
    }

    /** Decides once as while catching up: effects, messages and thought bubbles are held back (tests). */
    public void decideQuietly(ServerLevel level) {
        catchUp.quietly(() -> decide(level));
    }

    /** @return whether the settler is caught up (no effects, messages or sounds) */
    boolean quiet() {
        return catchUp.quiet();
    }

    /** @return the catch-up runner of this settler */
    SettlerCatchUp catchUp() {
        return catchUp;
    }

    /** Tells every loop that the settler's work day is over. */
    void endDay(ServerLevel level) {
        for (SettlerJob job : workJobs(level)) {
            CategoryLoop loop = loop(job);
            if (loop != null) {
                loop.dayEnded(level, job);
            }
        }
        // The Laborer stops helping: tomorrow it chooses anew.
        laborer.interrupt(level);
    }

    /**
     * @param level the level
     * @return the jobs the settler has work state for: its job list, then the block it helps as a Laborer and the blocks
     *         it left a buffer at (delivered after work)
     */
    private List<SettlerJob> workJobs(ServerLevel level) {
        List<SettlerJob> extra = laborer.extraJobs(level);
        if (extra.isEmpty()) {
            return settler.getJobs();
        }
        List<SettlerJob> all = new ArrayList<>(settler.getJobs());
        all.addAll(extra);
        return all;
    }

    /** @return the Laborer fallback of the settler */
    Laborer laborer() {
        return laborer;
    }

    /** @return the block and Job the settler helps as a Laborer now, empty while it does not */
    public Optional<SettlerJob> helping() {
        return laborer.helping();
    }

    /**
     * @return this settler's waking, end of work and bed times on that day (daily offsets inside the Schedule windows);
     *         a Clerk wakes early (05:30–06:00, its shift opens then) and its work ends with its shift at 18:00 (a Tavern Host: 20:00), a
     *         Bard has its stage act as the evening appointment ({@link ServiceActs#dayTimes}), a settler back from a mission
     *         ended its work day on its return
     */
    public Schedule.DayTimes dayTimes(long day) {
        OptionalLong shiftEnd = shiftEnd();
        Schedule.DayTimes times = Schedule.dayTimes(settler.getUUID(), day, shiftEnd.isPresent());
        if (shiftEnd.isPresent()) {
            times = times.withWorkEnd(shiftEnd.getAsLong());
        }
        // A Service Job's windows: one that ends after the end of work keeps the settler at work, a stationary act that
        // opens after it is the evening appointment (the Bard's stage act).
        times = ServiceActs.dayTimes(settler.getWorkingJobs(), times);
        OptionalLong returned = loops.missions().returnedOn(day);
        if (returned.isPresent() && returned.getAsLong() < times.workEnd()) {
            times = times.withWorkEnd(returned.getAsLong());
        }
        // Last, so nothing above ends the day of a Guard: it is on duty around the clock.
        return GuardDuty.dayTimes(settler, times);
    }

    /** @return whether this settler is a Clerk on a fatigue break (its counter starts no new service) */
    boolean clerkOnBreak() {
        return loops.clerks().onBreak();
    }

    /** @return the Mission loop (reserved or current mission) */
    MissionLoop missions() {
        return loops.missions();
    }

    /** @return the Priest's loop */
    PriestLoop priests() {
        return loops.priests();
    }

    /** @return the Doctor loop (shift and patient of a Doctor) */
    DoctorLoop doctors() {
        return loops.doctors();
    }

    /** @return the settler as a patient in bed */
    InfirmaryBedRest bedRest() {
        return bedRest;
    }

    /** @return the settler as a patient of an Infirmary */
    SettlerPatient patient() {
        return patient;
    }

    /**
     * @return whether the settler is on its way to deliver: the delivery of a buffer, a Producing Job carrying its result
     *         or a Deliveryman with its load
     */
    boolean delivering() {
        SettlerJob job = activeJob;
        return activity == Activity.DELIVER || activity == Activity.JOB && job != null
                && (status(job.jobBlock()) == JobStatus.DELIVERING || loop(job) == loops.deliverymen() && delivery.deliverable(job));
    }

    /** @return the settler */
    Settler settler() {
        return settler;
    }

    /** @return the work loop of the job's category (null if the category is not implemented) */
    @Nullable CategoryLoop loop(SettlerJob job) {
        return loops.of(job);
    }

    /** @return the goal that drives movement and work while the settler has something to do */
    public Goal goal() {
        return new WorkGoal();
    }

    /** @return the goal that fights the enemies of a Guard; it outranks {@link #goal()} while a fight lasts */
    public Goal guardGoal() {
        return loops.guards().fightGoal();
    }

    /** @return the retreat and the help call of a Guard: its goal walks it to the post or to a call, and it tells the status */
    public GuardRetreat guardRetreat() {
        return loops.guards().retreat();
    }

    /** @return what the settler window says while the settler is a patient, empty while it is none */
    public Optional<Component> patientStatus() {
        return patient.statusText();
    }

    /** A Guard that is called away or withdraws leaves a meal or a delivery; a job step goes on, the Guard's own walk moves it. */
    void leaveActivity() {
        // A Guard that is called from its bed stands up first.
        getOutOfBed();
        if (activity != Activity.JOB && activity != Activity.IDLE && activity != Activity.TALK) {
            stop();
        }
    }

    /** @return the mode the Guard acts on: the one of its last decision outside a fight */
    public Optional<GuardMode> appliedGuardMode(BlockPos jobBlock) {
        return loops.guards().appliedMode(jobBlock);
    }

    /** @return where the Guard's route in Patrol or Roam mode leads now (a guard point or a JobBlock), empty in Guard mode */
    public Optional<BlockPos> guardStop(BlockPos jobBlock) {
        return loops.guards().stopOf(jobBlock);
    }

    /** @return whether the settler is a Guard that stands at a stop right now ({@link GuardDuty#standsAtStop}) */
    public boolean standsAtGuardStop() {
        return loops.guards().standsAtStop();
    }

    /** @return the Control trades the settler makes as a Guard */
    public ControlTrades controlTrades() {
        return controlTrades;
    }

    /** @return whether the settler is on a job step of that job, walking to its work or working */
    boolean isWorking(SettlerJob job) {
        return activity == Activity.JOB && activeJob != null && job.jobBlock().equals(activeJob.jobBlock());
    }

    // ---------------------------------------------------------------- persistence

    /** @return the work state to save ({@link WorkSave}) */
    public WorkSave.BuffersSnapshot snapshot() {
        List<WorkSave.BufferEntry> buffers = new ArrayList<>();
        List<WorkSave.WorkPlaceEntry> workPlaces = new ArrayList<>();
        List<SavedScan> saved = new ArrayList<>();
        workplaces.save(buffers, workPlaces, saved);
        long clock = settler.level() instanceof ServerLevel level ? level.getOverworldClockTime() : -1L;
        return new WorkSave.BuffersSnapshot(buffers, workPlaces, saved, catchUp.save(clock), loops.missions().trip(), loops.undertakers().carried(),
                loops.netherTrips().save());
    }

    /**
     * Restores the saved work state into the Workplaces (status and blocked time are not saved and stay).
     *
     * @param snapshot the saved work state
     */
    public void restore(WorkSave.BuffersSnapshot snapshot) {
        workplaces.restore(snapshot);
        allLoops().forEach(loop -> loop.restore(snapshot));
        catchUp.restore(snapshot.catchUp());
    }

    // ---------------------------------------------------------------- queries for the GUI

    /** @return the status of that job */
    public JobStatus status(BlockPos jobBlock) {
        return workplaces.status(jobBlock);
    }

    /** @return the biome bonuses acting on the settler's job at a JobBlock today ({@link Workplaces#biomeBonus}) */
    public BiomeBonus biomeBonus(ServerLevel level, BlockPos jobBlock) {
        return workplaces.biomeBonus(level, jobBlock);
    }

    /** @return the base job factor acting on the settler's job at a JobBlock today ({@link Workplaces#jobFactor}) */
    public double jobFactor(ServerLevel level, BlockPos jobBlock) {
        return workplaces.jobFactor(level, jobBlock);
    }

    /** @return the status of that job as text, naming what it is about (e.g. "Collecting – Lumberjack") */
    public Component statusText(BlockPos jobBlock) {
        return workplaces.statusText(jobBlock);
    }

    /** @return a Deliveryman's carry capacity in stacks (9 at skill level 1 to 27 at 100), 0 for other jobs */
    public int carryStacks(SettlerJob job) {
        return loop(job) == loops.deliverymen() ? DeliverymanLoop.carryStacks(effectiveLevel(job)) : 0;
    }

    /** @return the buffer of that job (empty if none) */
    public JobBuffer buffer(BlockPos jobBlock) {
        return workplaces.existing(jobBlock).map(Workplace::buffer).orElseGet(JobBuffer::new);
    }

    /**
     * @return whether the settler is away on a mission (invisible, no AI, no hunger) or in the Nether (invisible, no AI;
     *         hunger runs)
     */
    public boolean isAway() {
        return loops.missions().isAway() || loops.netherTrips().isAway();
    }

    /** @return a Netherminer's time behind the portal */
    NetherTrips netherTrips() {
        return loops.netherTrips();
    }

    /** @return whether the settler is a Netherminer behind the portal now */
    public boolean isInNether() {
        return loops.netherTrips().isAway();
    }

    /** Fixes the damage of every following hour behind the portal instead of rolling it, 0 for none (for tests). */
    public void forceNetherDamage(int damage) {
        loops.netherTrips().hazard().force(damage);
    }

    /** @return what the settler window says while the settler is away */
    public Optional<Component> awayStatus() {
        return isInNether() ? Optional.of(JobStatus.IN_THE_NETHER.displayName()) : missionStatus();
    }

    /** @return whether the settler is on a job step, walking to its work or working (the Bard's round looks for such settlers) */
    public boolean atWork() {
        return activity == Activity.JOB && activeJob != null;
    }

    /** @return the mission the settler is away on or waits to leave for, for the GUI */
    public Optional<Component> missionStatus() {
        return settler.level() instanceof ServerLevel level ? loops.missions().status(level) : Optional.empty();
    }

    /** @return the reserved or current mission */
    public Optional<MissionTrip> missionTrip() {
        return loops.missions().trip();
    }

    /** Ends the mission if its return time has passed (called at every decision; public for tests). @return whether the settler returned */
    public boolean returnFromMission(ServerLevel level, long clock) {
        return loops.missions().returnIfDue(level, clock);
    }

    /** Fixes the outcomes of the following mission rolls, in order and the last one repeating (for tests). */
    public void forceMissionOutcome(com.gilfort.civmod.mission.MissionRules.Outcome... outcomes) {
        loops.missions().forceOutcome(outcomes);
    }

    /**
     * @return the job the settler works at now, on a job step or while it delivers the result of one; empty while it rests, eats or
     *         walks elsewhere, although {@link #activeJob()} still names the last job then
     */
    Optional<SettlerJob> jobInProgress() {
        return activity == Activity.JOB || activity == Activity.DELIVER ? activeJob() : Optional.empty();
    }

    /**
     * @return whether the settler is on duty as Administrator: its Job got its turn and it works it, or takes a break, a meal
     *         or a conversation from it. Not saved: false after loading until the next decision.
     */
    public boolean administratorOnDuty() {
        return loops.administrators().onDuty();
    }

    /** @return whether the settler has reached the target of its current step */
    boolean atStepTarget() {
        return movement.isAtTarget();
    }

    /** @return the job the settler currently works on */
    public Optional<SettlerJob> activeJob() {
        return Optional.ofNullable(activeJob);
    }

    /**
     * @return whether the settler works the block now and players must not open it (it stands at its target and its job
     *         uses the block: the target, see {@link CategoryLoop#usesTarget}, or a further one, see
     *         {@link CategoryLoop#usesPlace})
     */
    public boolean worksAt(BlockPos pos) {
        SettlerJob job = activeJob;
        CategoryLoop loop = job == null ? null : loop(job);
        return activity == Activity.JOB && loop != null && movement.isAtTarget() && loop.usesTarget(job)
                && (pos.equals(movement.target()) || loop.usesPlace(job, pos));
    }

    /**
     * A JobBlock the settler works at is about to leave its settlement. It is still on record, which it is not any more
     * when {@link #forget} follows.
     */
    public void jobBlockClosing(ServerLevel level, JobBlockSite site) {
        loops.doctors().closing(level, site);
    }

    /**
     * The settler dies or is removed for good: an Undertaker puts down the dead settler it carries where it stands and frees the
     * corpse it was on its way to. Call before the settler is saved for its own corpse.
     */
    public void settlerGone(ServerLevel level) {
        loops.undertakers().settlerGone(level);
    }

    /**
     * Forgets everything about a removed job: its whole Workplace goes (the buffer is dropped at the settler's position).
     *
     * @param jobBlock the JobBlock position
     */
    public void forget(BlockPos jobBlock) {
        laborer.forgotten(jobBlock);
        // The loops first: they still see the Workplace (a Producing Job empties its buffer into the drop-off).
        allLoops().forEach(loop -> loop.forget(jobBlock));
        Workplace workplace = workplaces.remove(jobBlock);
        if (settler.level() instanceof ServerLevel level) {
            // Its work places are free for the other settlers again.
            OccupiedPlaces.releaseJob(SettlementData.get(level), settler.getUUID(), jobBlock);
            if (workplace != null) {
                workplace.buffer().stacks().forEach(stack -> settler.spawnAtLocation(level, stack.copy()));
            }
        }
        stopIfActive(jobBlock);
    }

    /** Empties the buffers of every job without dropping or delivering them (a settler that perished); before its jobs are forgotten. */
    public void loseBuffers() {
        workplaces.loseBuffers();
    }

    // ---------------------------------------------------------------- decisions

    /**
     * Called every tick from the settler's AI step; settles hunger and decides every {@value #DECISION_INTERVAL} ticks.
     *
     * @param level the level
     */
    public void aiStep(ServerLevel level) {
        // First tick after loading: remember missed time for the catch-up simulation.
        catchUp.noticeMissedTime(level);
        if ((settler.tickCount + settler.getId()) % DECISION_INTERVAL == 0) {
            long profile = com.gilfort.civmod.debug.CivProfiler.start();
            meals.accountHunger(level);
            catchUp.registerWhenReady(level);
            decide(level);
            com.gilfort.civmod.debug.CivProfiler.stop(com.gilfort.civmod.debug.CivProfiler.Section.DECISIONS, profile);
        }
        controlTrades.step(level);
    }

    /** @return where the settler spends (or spent) the night, if already decided */
    public Optional<RestPlace> restPlace() {
        return resting.restPlace();
    }

    /** Decides the next step, then shows what changed (pose, thought bubble, held item). */
    private void decide(ServerLevel level) {
        // A settler loaded without the job it carried a dead settler for puts it down first.
        loops.undertakers().putDownWithoutJob(level);
        Apprenticeship.review(level, settler);
        startDecision();
        decideStep(level);
        loops.administrators().observe(level, activity, activeJob());
        endDecision();
    }

    /** Starts a decision: no work break applied yet. */
    void startDecision() {
        breakApplied = false;
    }

    /**
     * Ends a decision: the settler sits exactly while its job step is a work break (vault {@code Systems/Sitting.md}),
     * then shows what changed. Whether it sits is decided once at the start of the break, only on the ground and out of
     * fluids; a settler stood up during the break (damage) stays standing until the next one.
     */
    void endDecision() {
        if (!breakApplied) {
            if (!tavern.sitsAtSeat(activity) && !school.sitsAtSeat(activity)) {
                endBreak();
            }
        } else if (!breakStarted) {
            breakStarted = true;
            if (settler.onGround() && !settler.isInLiquid()) {
                settler.sitDown(settler.position(), settler.getYRot());
            }
        }
        BriskStride.apply(settler);
        BiomeStride.apply(settler);
        observe();
    }

    /** The work break is over (or never was): the settler stands up. */
    void endBreak() {
        breakStarted = false;
        settler.standUp();
    }

    private void decideStep(ServerLevel level) {
        long clock = level.getOverworldClockTime();
        Schedule.Moment moment = moment(clock);
        long dayTime = moment.dayTime();
        long day = moment.day();
        // A Guard never slept, so a skipped night does not put it to bed.
        boolean jumped = !GuardDuty.holdsGuardJob(settler) && SettlerBeds.nightSkipped(lastClock, clock, DECISION_INTERVAL, WORK_END);
        lastClock = clock;
        healing.step(level, clock, dayTime);
        school.observe(level, day, dayTime, activity);
        books.observe(activity);
        if (isInNether() && (catchUp.pending() || loops.netherTrips().step(level))) {
            // Behind the portal: nothing else to decide until the return (missed time is caught up first).
            return;
        }
        if (loops.missions().departed() && (catchUp.pending() || !loops.missions().returnIfDue(level, clock))) {
            if (loops.missions().isAway()) {
                // Away: nothing to decide until the return (missed time is caught up first).
                return;
            }
            if (activity != Activity.JOB) {
                // Walking out was interrupted (loaded again, or not started): it goes on before anything else.
                loops.missions().resumeLeaving().ifPresent(job -> apply(level, job, loops.missions().leave(level)));
                return;
            }
        }
        if (settler.isRemoved()) {
            // Died on the mission.
            return;
        }
        if (activity != Activity.JOB) {
            // Back from a Villager mission (its return ended the work day): leading the Villagers to the board goes
            // first; from then on the job step holds the decision.
            Optional<SettlerJob> leading = loops.missions().leadingJob(level);
            if (leading.isPresent() && apply(level, leading.get(), loops.missions().lead(level))) {
                return;
            }
        }
        if (activity == Activity.SLEEP && !settler.isSleeping()) {
            // Woken by something else than the Schedule (vanilla wakes sleepers on its own): up as after the night,
            // so the Schedule can send it to bed again and nothing holds it in place.
            wake();
        }
        if (settler.getFlight().holdsSettler(level.getGameTime())) {
            // Fleeing from a mob: nothing is decided until it is gone, as during a Guard's fight.
            return;
        }
        if (loops.guards().retreat().takesOverDecision(level)) {
            // A Guard on its way to its post, or to a help call: its goal walks it, nothing is decided meanwhile.
            return;
        }
        if (loops.guards().fighting() && (activity == Activity.PATIENT || bedRest.holdsInfirmaryBed())) {
            // A Guard that hits back on its visit to a Doctor, or from its bed there, goes on once the fight is over.
            return;
        }
        if (restsAsPatient(level, day, dayTime)) {
            // Before the Schedule, which would wake a patient in the morning or send it to its own bed.
            return;
        }
        // The body first: stay asleep, wake, return to the rest place after a skipped night, keep foraging.
        boolean woke = false;
        Optional<Intent> body = Schedule.wakeUp(snapshots.of(level, day, dayTime, meals.lookup(level, dayTime),
                liveFacts(level, jumped, false)));
        while (body.isPresent()) {
            Intent intent = body.get();
            if (intent == Intent.SLEEP) {
                return;
            }
            if (intent == Intent.FORAGE) {
                forage(level);
                return;
            }
            if (intent == Intent.END_FORAGING) {
                returnFromForaging();
                stop();
                return;
            }
            if (intent == Intent.WAKE) {
                wake();
                woke = true;
            } else {
                // The night was skipped while this settler was not in bed: appear at the bed as if it slept there.
                resting.returnSpot(level, day).ifPresent(spot -> {
                    settler.teleportTo(spot.x, spot.y, spot.z);
                    settler.getNavigation().stop();
                });
            }
            body = Schedule.wakeUp(snapshots.of(level, day, dayTime, meals.lookup(level, dayTime), liveFacts(level, false, woke)));
        }
        meals.checkHunger();
        checkStuck(level);

        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
        checkNeeds(level, day, dayTime, foodLookup);
        if (CivModConfig.SOCIAL_LIFE.get() && !social.holdsDecision() && !catchUp.pending() && !quiet()) {
            // Live only: greetings and conversations are not simulated in catch-up. A seated Tavern guest never starts one.
            social.meet(level, interruptible(level), !tavern.sitsAtSeat(activity));
        }
        if (social.holdsDecision()) {
            // In a conversation (also one that just began): nothing is decided until it ends, and then the settler goes
            // back to its step.
            return;
        }
        Decision decision = Schedule.next(snapshots.of(level, day, dayTime, foodLookup, liveFacts(level, false, woke)));
        act(level, decision, foodLookup, day, dayTime);
    }

    private void checkNeeds(ServerLevel level, long day, long dayTime, SettlerMeals.FoodLookup foodLookup) {
        if (!catchUp.pending() && dayTime >= dayTimes(day).wake()) {
            // Missed days first: catch-up checks them in their order.
            needs.step(level, day, dayTime, foodLookup::hasFood);
        }
    }

    /** The decision of a patient in bed ({@link InfirmaryBedRest}); false while the normal day goes on. */
    private boolean restsAsPatient(ServerLevel level, long day, long dayTime) {
        Optional<BodyStep> step = bedRest.step(level, day, dayTime);
        if (step.isEmpty()) {
            return false;
        }
        meals.checkHunger();
        if (activity == Activity.GO_TO_BED || activity == Activity.PATIENT) {
            checkStuck(level);
        }
        checkNeeds(level, day, dayTime, meals.lookup(level, dayTime));
        // A Guard in bed knows its post and weapon, to hit back and to answer a call.
        loops.guards().visitsDoctor(level);
        go(level, step.get());
        return true;
    }

    /**
     * Whether the Schedule would send the settler, up and with nothing else to do, to a meal now: to a food point, to wait
     * for food or out foraging. A settler that finds none complains as usual.
     */
    boolean mealDue(ServerLevel level, long day, long dayTime) {
        // The facts of a catch-up decision say just that: awake, idle, nothing to deliver, no job step that holds it.
        Decision decision = Schedule.next(snapshots.of(level, day, dayTime, meals.lookup(level, dayTime), SettlerSnapshots.Facts.catchUp(false)));
        if (decision.complain()) {
            meals.complain(level, day);
        }
        return switch (decision.intent()) {
            case EAT_FROM_POCKETS, EAT_UNTIL_FULL, FETCH_FOOD, WAIT_FOR_FOOD, START_FORAGING -> true;
            default -> false;
        };
    }

    /**
     * The settler is a patient now: it stops helping as a Laborer, leaves the Tavern, is off shift as a Doctor and its job
     * shows idle. A full drop-off stays shown, and a Doctor keeps showing what it misses.
     */
    void dropOtherPlans(ServerLevel level) {
        loops.doctors().goOffShift();
        laborer.interrupt(level);
        tavern.leave();
        SettlerJob job = activeJob;
        if (job != null && !status(job.jobBlock()).waitsForRoom() && !loops.doctors().lacksMaterial(job.jobBlock())) {
            setStatus(job.jobBlock(), JobStatus.IDLE);
        }
    }

    /** A sleeping settler gets up, as after the night; one that is up stays as it is. */
    void getOutOfBed() {
        if (activity == Activity.SLEEP) {
            wake();
        }
    }

    /** The patient gets up from the bed it was sent to, or stops walking there. */
    void leaveBed(BlockPos bed) {
        if (bed.equals(movement.target()) && (activity == Activity.SLEEP || activity == Activity.GO_TO_BED)) {
            wake();
            settler.getNavigation().stop();
        }
    }

    /** Whether the settler may be interrupted by company ({@link SocialSituation#interruptible}). */
    boolean interruptible(ServerLevel level) {
        return situation.interruptible(level);
    }

    /** @return whether the settler is awake and not on a mission, as the meeting check reads it */
    boolean awakeAndNotOnMission() {
        return situation.awakeAndNotOnMission();
    }

    /** Whether a threat has the settler: it flees from a mob or fights as a Guard ({@link SocialSituation#threatened}). */
    boolean threatened() {
        return situation.threatened();
    }

    /**
     * A threat reaches the settler (a mob goes for it or hurts it, a help call): a running conversation ends at once,
     * without points and without a cooldown. Does nothing for a settler that talks to nobody.
     */
    public void breakOffTalk() {
        social.breakOff();
    }

    /** @return the social life of this settler */
    SettlerSocial social() {
        return social;
    }

    /**
     * Every tick: keeps the head turned towards the one just greeted and drives a conversation. Runs after the sitting
     * look, which would take the head back.
     */
    public void socialTick() {
        if (settler.level() instanceof ServerLevel level) {
            social.tick(level);
        }
    }

    /** @return whether a conversation holds the settler's decisions: it stands still or walks to its partner */
    public boolean talkHoldsDecision() {
        return social.holdsDecision();
    }

    /**
     * The meeting check of a visitor, with the rules of a settler's (vault {@code Systems/Entertainment.md}). A visitor has no work
     * decision, so its own decision step runs the check. Nothing happens while it is in a conversation or the config
     * {@code socialLife} is off.
     */
    public void meetAsVisitor(ServerLevel level) {
        if (CivModConfig.SOCIAL_LIFE.get() && !social.holdsDecision()) {
            social.meet(level, interruptible(level), true);
        }
    }

    /** What a settler did before a conversation stopped it: the step it goes back to afterwards. */
    record Resume(Activity activity, @Nullable BlockPos target, double reach) {
    }

    /**
     * A conversation stops the settler: a work break ends, the walk stops, and the activity is {@code TALK}, which
     * nothing else changes until the conversation ends. The current job stays, so the carried item comes back with the
     * step ({@link #stop} would lose it).
     *
     * @param level  the level
     * @param walkTo where to walk to for the conversation, null to stand where it is
     * @return what to go back to
     */
    Resume interruptForTalk(ServerLevel level, @Nullable BlockPos walkTo) {
        Resume before = new Resume(activity, movement.target(), movement.reach());
        endBreak();
        settler.getNavigation().stop();
        if (walkTo == null) {
            activity = Activity.TALK;
            movement.clear();
        } else {
            moveTo(level, Activity.TALK, walkTo, SettlerSocial.TALK_DISTANCE);
        }
        return before;
    }

    /**
     * The conversation is over (or dropped): the settler takes up its previous step again, walking back to its target if
     * it is not there. Does nothing if something else has taken over the activity meanwhile.
     *
     * @param level  the level
     * @param before what the settler did before
     */
    void resumeAfterTalk(ServerLevel level, Resume before) {
        if (activity != Activity.TALK) {
            return;
        }
        activity = before.activity();
        movement.resume(level, before.target(), before.reach());
        if (activity != Activity.SLEEP) {
            movement.walkBackIfAway();
        }
        observe();
    }

    /** Replaces the random rolls of the meeting check (tests). */
    public void scriptSocialRolls(@Nullable DoubleSupplier rolls) {
        social.script(rolls);
    }

    /** Replaces the random source of the Mastery rolls of the Producing Jobs (tests). */
    public void scriptMasteryRandom(@Nullable RandomSource random) {
        loops.producing().scriptMastery(random);
    }

    /** @return what the settler is doing now */
    Activity activity() {
        return activity;
    }

    /** @return whether the settler is in the activity of a conversation (stopped, or walking to its partner) */
    boolean talking() {
        return activity == Activity.TALK;
    }

    /** @return whether the settler sits at its Tavern seat */
    boolean seatedGuest() {
        return tavern.sitsAtSeat(activity);
    }

    /** Shows the speech bubble of a conversation above the settler. */
    void conversationBubble() {
        thoughts.conversation(!quiet());
    }

    /** @return this settler's day and day time then: a Clerk's day begins at its early waking time before 06:00 */
    public Schedule.Moment moment(long clock) {
        return Schedule.moment(clock, dayTimes(DayClock.day(clock) + 1));
    }

    /**
     * The snapshot facts of a live decision: the settler as it is now.
     *
     * @param nightSkipped whether the night was skipped since the last decision
     * @param woke         whether the settler was just woken in this decision (it counts as awake)
     */
    private SettlerSnapshots.Facts liveFacts(ServerLevel level, boolean nightSkipped, boolean woke) {
        boolean sleeping = settler.isSleeping() && !woke;
        BooleanSupplier jobStepHolds = () -> jobStepHolds(level);
        Schedule.Moment now = moment(level.getOverworldClockTime());
        long day = now.day();
        Supplier<Boolean> deliveryPending = Suppliers.memoize(() -> workJobs(level).stream().anyMatch(job -> delivery.due(job, day)));
        boolean noFood = false;
        return new SettlerSnapshots.Facts(nightSkipped, sleeping, activity, jobStepHolds, deliveryPending::get, noFood,
                () -> tavern.attends(level, day, now.dayTime()));
    }

    private boolean jobStepHolds(ServerLevel level) {
        SettlerJob job = activeJob;
        CategoryLoop loop = job == null ? null : loop(job);
        return activity == Activity.JOB && loop != null && connected(level, job) && apply(level, job, loop.holdsDecision(level, job));
    }

    static boolean connected(ServerLevel level, SettlerJob job) {
        return JobBlockSite.blockAt(level, job.jobBlock()).filter(SettlementBlock::connected).isPresent();
    }

    // ---------------------------------------------------------------- thought bubbles and held item

    /** @return the last thought bubbles this settler sent (bubbles and problem on / off), oldest first */
    public List<ThoughtBubble.Show> recentThoughts() {
        return thoughts.recent();
    }

    /** Shows the Job's thought bubble after an automatic assignment. */
    public void assigned(SettlerJob job) {
        thoughts.assigned(job, !quiet());
    }

    /** Sends the problems that are on to a player that starts seeing the settler. */
    public void showProblemsTo(net.minecraft.server.level.ServerPlayer player) {
        thoughts.showProblemsTo(player);
    }

    /** Sends the thought bubbles of what changed and lets the held item follow the activity ({@link SettlerDisplay#observe}). */
    void observe() {
        display.observe(activity, activeJob).ifPresent(this::hold);
    }

    /** Uses up the settler's chance to share a story aspect today: it told one, or it was hired as a visitor today. */
    public void spendStoryToday(ServerLevel level) {
        display.spendStoryToday(level);
    }

    /** @return what the settler shows: thought bubbles and the held item */
    SettlerDisplay display() {
        return display;
    }

    /**
     * Acts on a decision of the Schedule: meal intents go to {@link SettlerMeals}, rest intents to {@link SettlerRest},
     * work and delivery stay here; the shell applies what the modules answer ({@link #go}).
     */
    private void act(ServerLevel level, Decision decision, SettlerMeals.FoodLookup foodLookup, long day, long dayTime) {
        if (decision.intent() == Intent.CONTINUE) {
            if (breakApplied) {
                visitInfirmary(level, decision.intent(), dayTime);
            }
            return;
        }
        meals.mark(decision, day, dayTime);
        if (decision.intent() != Intent.GO_TO_TAVERN) {
            drinks.drop();
        }
        if (decision.complain()) {
            meals.complain(level, day);
        }
        SettlerJob toDeliver = null;
        if (decision.afterWork()) {
            endDay(level);
            // Jobs show idle after work, except the first one with something to deliver and any with a full drop-off.
            for (SettlerJob job : workJobs(level)) {
                if (delivery.due(job, day)) {
                    toDeliver = job;
                    break;
                }
                if (!status(job.jobBlock()).waitsForRoom()) {
                    setStatus(job.jobBlock(), JobStatus.IDLE);
                }
            }
            // A job outside its window stays marked (vault Systems/Jobs.md).
            hours.mark(settler.getJobs(), dayTime);
        } else {
            resting.clear();
        }
        if (visitInfirmary(level, decision.intent(), dayTime)) {
            return;
        }
        switch (decision.intent()) {
            case IDLE -> stop();
            case EAT_FROM_POCKETS -> go(level, meals.pocketMeal(false));
            case EAT_UNTIL_FULL -> go(level, meals.pocketMeal(true));
            case FETCH_FOOD -> {
                // Standing still first: the meal module searches its path to the counter from there.
                stop();
                go(level, meals.fetchFood(level, foodLookup.get().orElseThrow(), Objects.requireNonNull(decision.purpose())));
            }
            case WAIT_FOR_FOOD -> go(level, meals.waitForFood(level));
            case START_FORAGING -> {
                stop();
                go(level, meals.startForaging(level, day));
            }
            case DELIVER -> startDelivery(level, Objects.requireNonNull(toDeliver));
            case REST, GO_TO_BED -> go(level, resting.evening(level, day, decision.intent() == Intent.GO_TO_BED, activity));
            case GO_TO_TAVERN -> go(level, tavern.evening(level));
            case GO_TO_APPOINTMENT -> keepAppointment(level, day, dayTime);
            case WORK -> work(level, day, dayTime);
            default -> throw new IllegalStateException("Not a decision of Schedule.next: " + decision);
        }
    }

    /**
     * A hurt settler goes to an Infirmary instead of its work, a work break, its rest or the Tavern
     * ({@link SettlerPatient#visit}).
     *
     * @return whether it does
     */
    private boolean visitInfirmary(ServerLevel level, Intent intent, long dayTime) {
        Optional<BodyStep> visit = patient.visit(level, intent, dayTime);
        visit.ifPresent(step -> {
            // A settler that leaves its break does not sit down again.
            breakApplied = false;
            loops.guards().visitsDoctor(level);
            dropOtherPlans(level);
            go(level, step);
        });
        return visit.isPresent();
    }

    /**
     * Applies what a meal or rest intent wants next: the one place where a {@link BodyStep} moves the settler and changes
     * its activity.
     *
     * @param level the level
     * @param step  what the meal or rest module wants
     */
    private void go(ServerLevel level, BodyStep step) {
        switch (step) {
            case BodyStep.Stay _ -> {
            }
            case BodyStep.Stop _ -> stop();
            case BodyStep.Eat _ -> {
                stop();
                activity = Activity.EATING;
            }
            case BodyStep.Work _ -> {
                Schedule.Moment moment = moment(level.getOverworldClockTime());
                work(level, moment.day(), moment.dayTime());
            }
            case BodyStep.Done done -> {
                activity = Activity.IDLE;
                if (done.decideAgain()) {
                    decide(level);
                }
            }
            case BodyStep.Walk walk -> {
                if (activity != walk.activity() || !walk.target().equals(movement.target())) {
                    stop();
                    moveTo(level, walk.activity(), walk.target(), walk.reach());
                }
            }
        }
    }

    /**
     * The evening appointment (vault {@code Systems/Entertainment.md}, Decisions of 2026-11-09): the seat booked at the
     * Tavern is given up and the first job that plays Service acts works its open act (the Bard walks to its Stage).
     * Other jobs stay idle: work is over.
     */
    private void keepAppointment(ServerLevel level, long day, long dayTime) {
        tavern.leave();
        for (SettlerJob job : settler.getWorkingJobs()) {
            if (loop(job) == loops.services() && job.openAt(dayTime) && !workplace(job.jobBlock()).isBlocked(level.getGameTime())
                    && plan(level, job, day, dayTime)) {
                return;
            }
        }
        stop();
    }

    /**
     * @param level the level
     * @return whether the settler heads for its evening appointment or plays it now (a Bard on its way to the Stage or on
     *         it); before that it is an ordinary settler of the evening
     */
    public boolean atAppointment(ServerLevel level) {
        if (!atWork()) {
            return false;
        }
        Schedule.Moment now = moment(level.getOverworldClockTime());
        return dayTimes(now.day()).appointment().isOpen(now.dayTime());
    }

    /** Works the first job of the priority list that can work; lower jobs are told they were outranked. */
    private void work(ServerLevel level, long day, long dayTime) {
        if (school.attends(level, day, dayTime)) {
            // A child holds no Job: school is its work.
            go(level, school.lesson(level));
            return;
        }
        settler.getJobs().stream().filter(SettlerJob::apprentice)
                .forEach(job -> setStatus(job.jobBlock(), JobStatus.APPRENTICE));
        List<SettlerJob> jobs = settler.getWorkingJobs();
        if (hours.finishStep(level, jobs, day, dayTime)) {
            laborer.interrupt(level);
            return;
        }
        Optional<SettlerJob> leftover = hours.close(level, jobs, day, dayTime);
        if (leftover.isPresent()) {
            // A job whose window closed delivers what is left before the next one works.
            laborer.interrupt(level);
            startDelivery(level, leftover.get());
            return;
        }
        Optional<SettlerJob> desk = books.desk(dayTime);
        if (desk.isPresent()) {
            // A Book of Knowledge is written or read instead of the job work, at the JobBlock of the first Job.
            study(level, desk.get(), day, dayTime);
            return;
        }
        for (int i = 0; i < jobs.size(); i++) {
            SettlerJob job = jobs.get(i);
            if (!job.openAt(dayTime) || workplace(job.jobBlock()).isBlocked(level.getGameTime())) {
                continue;
            }
            if (plan(level, job, day, dayTime)) {
                // A Job of the list works: the Laborer steps back.
                laborer.interrupt(level);
                for (SettlerJob lower : jobs.subList(i + 1, jobs.size())) {
                    CategoryLoop loop = loop(lower);
                    if (loop != null) {
                        loop.outranked(level, lower, day, dayTime);
                    }
                }
                return;
            }
        }
        // No job can work: the Laborer fallback helps at a Resource Collection JobBlock, else the settler idles. Somebody who is
        // nothing but an apprentice does no work.
        if (jobs.isEmpty() && !settler.getJobs().isEmpty() || !laborer.plan(level, day, dayTime)) {
            stop();
        }
    }

    private void study(ServerLevel level, SettlerJob desk, long day, long dayTime) {
        laborer.interrupt(level);
        for (SettlerJob job : settler.getWorkingJobs()) {
            CategoryLoop loop = loop(job);
            if (loop != null) {
                loop.outranked(level, job, day, dayTime);
            }
        }
        go(level, books.walk(desk));
        // The Job it studies at is the active one, also while it walks there.
        activeJob = desk;
        setStatus(desk.jobBlock(), books.status());
    }

    /**
     * Plans the next step of a job through its category loop.
     *
     * @return whether the job can work (the settler is busy with it)
     */
    boolean plan(ServerLevel level, SettlerJob job, long day, long dayTime) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        CategoryLoop loop = loop(job);
        if (site.isEmpty() || loop == null) {
            return false;
        }
        if (!site.get().block().connected()) {
            // Keeps the job, but does not work there until the block connects again.
            return apply(level, job, new JobStep.Skip(Optional.of(JobStatus.UNCONNECTED), Optional.empty()));
        }
        return apply(level, job, loop.plan(level, job, site.get(), day, dayTime));
    }

    /**
     * Applies what a job wants next: the one place where a job step changes the settler's activity, walking target,
     * active job and the job's status. A step that ends ({@link JobStep.Done}) decides again only here, after the loop
     * returned.
     *
     * @param level the level
     * @param job   the job
     * @param step  what the job wants
     * @return whether the job keeps the settler busy (an answer of {@link CategoryLoop#plan}) or holds the decision (an
     *         answer of {@link CategoryLoop#holdsDecision})
     */
    boolean apply(ServerLevel level, SettlerJob job, JobStep step) {
        BlockPos jobBlock = job.jobBlock();
        breakApplied = step instanceof JobStep.Pause pause && pause.status() == JobStatus.PAUSING;
        return switch (step) {
            case JobStep.Walk walk -> {
                activeJob = job;
                if (activity != Activity.JOB || !walk.target().equals(movement.target())) {
                    moveTo(level, Activity.JOB, walk.target(), walk.reach());
                }
                movement.setReach(walk.reach());
                walk.subject().ifPresentOrElse(subject -> setStatus(jobBlock, walk.status(), subject),
                        () -> setStatus(jobBlock, walk.status()));
                yield true;
            }
            case JobStep.Deliver deliver -> startDelivery(level, job);
            case JobStep.Wait wait -> {
                // Busy without a target: a mission waits for its departure or is under way.
                settler.showJob(job);
                stop();
                activeJob = job;
                setStatus(jobBlock, wait.status());
                yield true;
            }
            case JobStep.Blocked blocked -> {
                blocked.reason().ifPresentOrElse(reason -> block(level, jobBlock, reason), () -> block(level, jobBlock, blocked.status()));
                yield false;
            }
            case JobStep.Skip skip -> {
                skip.status().ifPresent(status -> setStatus(jobBlock, status, skip.subject()));
                yield false;
            }
            case JobStep.Pause pause -> {
                setStatus(jobBlock, pause.status());
                settler.getNavigation().stop();
                yield true;
            }
            case JobStep.Hold hold -> {
                settler.showJob(job);
                setStatus(jobBlock, hold.status(), hold.subject());
                yield true;
            }
            case JobStep.AtTarget at -> {
                if (at.stands()) {
                    settler.getNavigation().stop();
                }
                if (at.worked()) {
                    countWorkTick(job);
                }
                yield true;
            }
            case JobStep.Done done -> {
                if (done.stands()) {
                    settler.getNavigation().stop();
                }
                if (done.worked()) {
                    countWorkTick(job);
                }
                activity = Activity.IDLE;
                decide(level);
                yield false;
            }
        };
    }

    // ---------------------------------------------------------------- shared parts used by the category loops

    /**
     * Sets a job's status: the one way to do it. Job steps set it through {@link #apply}; a loop calls this only for
     * what happens outside a decision (a mission reserved or given back, a settler back from its mission, catch-up).
     *
     * @param jobBlock the job's JobBlock
     * @param status   the new status
     */
    void setStatus(BlockPos jobBlock, JobStatus status) {
        workplace(jobBlock).setStatus(status);
    }

    /** Sets a job's status naming what it is about ({@link #setStatus(BlockPos, JobStatus)}). */
    void setStatus(BlockPos jobBlock, JobStatus status, Component subject) {
        workplace(jobBlock).setStatus(status, subject);
    }

    /** Sets a job's status, naming what it is about if there is a subject. */
    void setStatus(BlockPos jobBlock, JobStatus status, Optional<Component> subject) {
        subject.ifPresentOrElse(found -> setStatus(jobBlock, status, found), () -> setStatus(jobBlock, status));
    }

    /** @return the Workplace of that job (created if missing) */
    Workplace workplace(BlockPos jobBlock) {
        return workplaces.of(jobBlock);
    }

    /** @return delivering a job's buffer to its drop-off */
    SettlerDelivery delivery() {
        return delivery;
    }

    /** @return the Workplaces of the settler, one per JobBlock */
    Workplaces workplaces() {
        return workplaces;
    }

    /** @return the Schedule snapshot builder */
    SettlerSnapshots snapshots() {
        return snapshots;
    }

    /** @return what this settler can reach of the Clerk counters and Pantries */
    CounterAccess counters() {
        return counters;
    }

    /** @return the Tavern evenings of the settler */
    SettlerTavern tavern() {
        return tavern;
    }

    /** @return the Guard loop */
    GuardLoop guards() {
        return loops.guards();
    }

    /** @return the needs of the settler */
    SettlerNeeds needs() {
        return needs;
    }

    /** @return the natural healing of the settler */
    SettlerHealing healing() {
        return healing;
    }

    /** @return the time windows of the settler's jobs */
    JobHours hours() {
        return hours;
    }

    /** Marks the jobs outside their hours at once (a changed window). */
    public void markHours(ServerLevel level) {
        hours.mark(jobs(), moment(level.getOverworldClockTime()).dayTime());
    }

    /** @return the job of the highest priority that is inside its hours and not blocked now */
    Optional<SettlerJob> firstOpenJob(ServerLevel level) {
        return firstOpenJob(level, moment(level.getOverworldClockTime()).dayTime());
    }

    /** {@link #firstOpenJob(ServerLevel)} at a day time (catch-up simulates one). */
    Optional<SettlerJob> firstOpenJob(ServerLevel level, long dayTime) {
        return jobs().stream()
                .filter(job -> job.openAt(dayTime))
                .filter(job -> workplaces.existing(job.jobBlock()).filter(workplace -> workplace.isBlocked(level.getGameTime())).isEmpty())
                .findFirst();
    }

    /** @return the settler's jobs in priority order */
    List<SettlerJob> jobs() {
        return settler.getWorkingJobs();
    }

    /**
     * Shows an item in the settler's hand (a display copy, never an inventory item).
     *
     * @param stack the item
     */
    void hold(ItemStack stack) {
        if (!ItemStack.matches(stack, settler.getItemBySlot(EquipmentSlot.MAINHAND))) {
            settler.setItemSlot(EquipmentSlot.MAINHAND, stack);
        }
    }

    /** @param away whether the settler is away outside the settlement (invisible) or back */
    void setAway(boolean away) {
        settler.setInvisible(away);
    }

    /** Counts one tick of work of a job for hunger. */
    private void countWorkTick(SettlerJob job) {
        meals.countWorkTick(job);
    }

    /** Starts delivering the buffer of a job to its drop-off (or JobBlock); true (the settler is busy with it). */
    private boolean startDelivery(ServerLevel level, SettlerJob job) {
        activeJob = job;
        ClerkStorage.Visit visit = delivery.start(level, job);
        if (activity != Activity.DELIVER || !visit.target().equals(movement.target())) {
            moveTo(level, Activity.DELIVER, visit.target(), visit.reach());
        }
        return true;
    }

    /** Blocks a job for a while with a status (the settler stops if it works that job). */
    void block(ServerLevel level, BlockPos jobBlock, JobStatus status) {
        workplace(jobBlock).block(status, level.getGameTime());
        stopIfActive(jobBlock);
    }

    /** Blocks a job for a while with its profile's reason (status {@link JobStatus#BLOCKED}). */
    private void block(ServerLevel level, BlockPos jobBlock, BlockingReason reason) {
        workplace(jobBlock).block(reason, level.getGameTime());
        stopIfActive(jobBlock);
    }

    private void stopIfActive(BlockPos jobBlock) {
        if (activeJob != null && activeJob.jobBlock().equals(jobBlock)) {
            stop();
        }
    }

    /** At the rest place, or at its Infirmary bed: the settler lies down there. */
    private void sleep(ServerLevel level) {
        settler.getNavigation().stop();
        activity = Activity.SLEEP;
        if (!bedRest.lieDown(level, movement.target())) {
            resting.lieDown(level);
        }
    }

    /** Up after the night: idle with nothing to walk to. */
    private void wake() {
        resting.wake();
        activity = Activity.IDLE;
        movement.clear();
    }

    /** @return the area to stroll in during the evening (bed / straw bed spot), if any */
    public Optional<BlockPos> restArea() {
        return resting.restArea();
    }

    /** @return the stroll radius around the rest area */
    public static int restRadius() {
        return SettlerRest.REST_RADIUS;
    }

    void stop() {
        // A job step ended outside a decision (job removed, JobBlock broken): up at once.
        endBreak();
        activity = Activity.IDLE;
        activeJob = null;
        movement.clear();
        settler.getNavigation().stop();
        settler.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    private void moveTo(ServerLevel level, Activity next, BlockPos pos, double reach) {
        activity = next;
        movement.walkTo(level, pos, reach);
    }

    /** Keeps a walk going ({@link SettlerMovement#checkStuck}); an idle settler walks nowhere. */
    private void checkStuck(ServerLevel level) {
        if (activity != Activity.IDLE) {
            movement.checkStuck(level, this::teleportsWhenStuck);
        }
    }

    /** @return the Undertaker loop of the settler, which also holds a carry whose job is gone (for GameTests) */
    UndertakerLoop undertakerLoop() {
        return loops.undertakers();
    }

    /** Whether the loop of the job the settler walks for lets the shell teleport it when stuck ({@link CategoryLoop#teleportsWhenStuck}). */
    boolean teleportsWhenStuck() {
        SettlerJob job = activeJob;
        CategoryLoop loop = job == null || activity != Activity.JOB ? null : loop(job);
        return loop == null || loop.teleportsWhenStuck(job);
    }

    // ---------------------------------------------------------------- catch-up

    /** @return whether missed time is waiting to be caught up */
    public boolean hasPendingCatchUp() {
        return catchUp.pending();
    }

    /** Sets missed time to catch up, from the clock at unloading to the clock at loading again (tests). */
    public void setCatchUp(long from, long to) {
        catchUp.set(from, to);
    }

    /** @return start of the missed time (capped to the maximum number of days) */
    public long catchUpFrom() {
        return catchUp.from();
    }

    /** @return end of the missed time */
    public long catchUpTo() {
        return catchUp.to();
    }

    /**
     * Whether the catch-up can run: every block the settler needs is loaded and scanned. It starts missing scans, so tests
     * call it until it holds before they run a catch-up.
     */
    public boolean startCatchUpScan(ServerLevel level) {
        return catchUp.scanReady(level);
    }

    /** Prepares a catch-up run (tests). */
    void startCatchUp() {
        catchUp.start();
    }

    /** The day of what happens to the settler now, which its diary dates by: the missed day while it is caught up, else today. */
    public long eventDay(ServerLevel level) {
        return eventDay.of(level);
    }

    /**
     * @param level the level
     * @return the day an item that comes into a luxury slot now has its days from: the missed day while it is caught up, else
     *         the settler's day ({@link #moment})
     */
    public long slotDay(ServerLevel level) {
        return eventDay.or(moment(level.getOverworldClockTime()).day());
    }

    /**
     * Dates what happens to the settler with a given day, for what is worked out for it by somebody else, such as the arrival of
     * the settler that a Priest's prayer of a missed day brings.
     */
    public void onDay(long day, Runnable events) {
        eventDay.run(day, events);
    }

    /** Like {@link #onDay(long, Runnable)} for events that return a result. */
    <T> T onDayResult(long day, Supplier<T> events) {
        return eventDay.during(day, events);
    }

    /** @return the settler's Entertainment value, the input of the work speed ({@link SettlerSpeed}) */
    double entertainmentValue() {
        return needs.entertainment().value();
    }

    /** Gives the settler a work speed boost ({@link SpeedBoost#start}). */
    public void startSpeedBoost(double percent, long from, long end) {
        speedBoost = speedBoost.start(percent, from, end);
    }

    /** @return the settler's work speed boost (saved with it) */
    public SpeedBoost speedBoost() {
        return speedBoost;
    }

    /** @param boost the boost to keep: loaded from a save */
    public void setSpeedBoost(SpeedBoost boost) {
        speedBoost = boost;
    }

    /** @return the settler's Control (saved with it) */
    public Control control() {
        return control;
    }

    /** @param control the Control to keep */
    public void setControl(Control control) {
        this.control = control;
    }

    // ---------------------------------------------------------------- food (carried out by SettlerMeals)

    /** @return a food-related status that replaces the job status, if any */
    public Optional<Component> foodStatus() {
        return meals.foodStatus(activity);
    }

    /** @return the key of the seat this child has booked in class that day ({@link com.gilfort.civmod.entertainment.TavernSeats}) */
    public Optional<String> schoolSeat(long day) {
        return school.bookedSeat(day);
    }

    /**
     * A player hands the settler a Book of Knowledge ({@link SettlerBookStudy#offer}).
     *
     * @param book the player's stack, which is not changed
     * @return whether the settler took a copy of one, else why not
     */
    public BookOffer offerBook(ItemStack book) {
        return books.offer(book);
    }

    /** @return the writing or reading in progress, to be saved */
    public Optional<BookTask> bookTask() {
        return books.task();
    }

    /** @param saved the saved task */
    public void setBookTask(Optional<BookTask> saved) {
        books.restore(saved);
    }

    /** @return the writing and reading of the settler */
    SettlerBookStudy books() {
        return books;
    }

    /** @return the school days of a child */
    SettlerSchool school() {
        return school;
    }

    /**
     * Judges the school day of a child now, as its evening does: it counts if the child sat in class with its Teacher for at
     * least half of the Teacher's work day and misses nothing. A day is judged once.
     */
    public boolean endSchoolDay(ServerLevel level, RandomSource random) {
        return school.endDay(level, moment(level.getOverworldClockTime()).day(), random);
    }

    /** @return what to save of school */
    public SchoolRecord schoolRecord() {
        return school.record();
    }

    /** @param saved the saved school record */
    public void setSchoolRecord(SchoolRecord saved) {
        school.restore(saved);
    }

    /**
     * The level this settler teaches at now, empty while it does not teach there: it is at work as the Teacher of that desk and
     * has reached it.
     */
    Optional<Integer> teachingLevel(BlockPos desk) {
        SettlerJob job = activeJob;
        boolean teaching = activity == Activity.JOB && job != null && job.jobType() == ModJobs.TEACHER.get() && job.jobBlock().equals(desk)
                && movement.isAtTarget();
        return teaching ? Optional.of(effectiveLevel(job)) : Optional.empty();
    }

    /** {@link SettlerSchool#pay} */
    public void payForTeaching(ServerLevel level, BlockPos desk, long day) {
        eventDay.run(day, () -> school.pay(level, desk, day));
    }

    /** @return the key of the Tavern seat this settler has booked that evening ({@link com.gilfort.civmod.entertainment.TavernSeats}) */
    public Optional<String> tavernSeat(long day) {
        return tavern.bookedSeat(day);
    }

    /** @return whether this settler has booked a seat at that Pantry for that evening: only such guests are paid by its Tavern */
    public boolean holdsTavernSeat(BlockPos pantry, long day) {
        return tavern.bookedAt(pantry, day);
    }

    /** @return whether this settler sits in the Tavern of that Pantry as a guest and its record bubble of that evening is due */
    public boolean recordBubbleDue(BlockPos pantry, long day, long gameTime) {
        return tavern.recordDue(pantry, day, gameTime);
    }

    /**
     * The drinks of a missed Tavern evening whose condition holds (vault {@code Systems/Entertainment.md}): from the stock of the
     * Pantry, if it is loaded; the points are written.
     */
    public void drinkInCatchUp(ServerLevel level, BlockPos pantry, long day) {
        drinks.catchUp(level, pantry, day);
    }

    /**
     * Settles the record bubble of an evening: marks it (saved with the settler's Entertainment) and, if there is no music,
     * shows it. Nothing is sent while caught up.
     */
    public void settleRecordBubble(long day, boolean show) {
        needs.markRecord(day);
        if (show) {
            thoughts.record(!quiet());
        }
    }

    /**
     * @return the end of this settler's shift if it has a counter job (Clerk or Tavern Host): it wakes early and works
     *         until the end of the shift, the later one with both jobs ({@link ClerkStorage#shiftEnd}); empty without
     */
    private OptionalLong shiftEnd() {
        return settler.getWorkingJobs().stream().map(SettlerJob::jobType).flatMapToLong(type -> ClerkStorage.shiftEnd(type).stream()).max();
    }

    /** Feeds the settler one item by a player: eaten if allowed, otherwise stored as provisions. */
    public ItemStack feed(ServerLevel level, ItemStack item) {
        return meals.feed(level, item);
    }

    /**
     * Foraging ({@link Intent#FORAGE}): walks towards the border and vanishes when {@link SettlerMeals#vanishes} says
     * so. When it is over the Schedule says {@link Intent#END_FORAGING}: see {@link #returnFromForaging}.
     */
    private void forage(ServerLevel level) {
        if (settler.getFood().isAway()) {
            return;
        }
        if (activity != Activity.FORAGE || movement.target() == null) {
            // The walk out starts again (e.g. after loading) without ending what came before.
            BodyStep.Walk walk = meals.walkOut(level);
            moveTo(level, walk.activity(), walk.target(), walk.reach());
        }
        checkStuck(level);
        if (meals.vanishes(level, movement.isAtTarget())) {
            settler.getNavigation().stop();
            setAway(true);
            movement.clear();
        }
    }

    /**
     * Back from foraging ({@link Intent#END_FORAGING}, live and catch-up): reappears where it vanished, with the day's
     * food.
     */
    void returnFromForaging() {
        if (meals.endForaging()) {
            setAway(false);
        }
    }

    // ---------------------------------------------------------------- jobs and EXP

    /** @return the latest scan of that job, empty before the first scan is ready (or without that job) */
    public Optional<ScanResult> scan(BlockPos jobBlock) {
        return workplaces.scan(jobBlock);
    }

    /** @return the settler as the Found tab of that JobBlock sees it (best tool, effective skill level), empty without that job */
    public Optional<ResourceCollectionProfile.Worker> worker(BlockPos jobBlock) {
        return settler.getJobs().stream().filter(job -> job.jobBlock().equals(jobBlock)).findFirst()
                .flatMap(job -> job.jobType().profile(ResourceCollectionProfile.class).map(profile -> new ResourceCollectionProfile.Worker(
                        tool(job, ToolKind.of(profile)).map(ItemStack::copy).orElse(ItemStack.EMPTY), effectiveLevel(job))));
    }

    /** A found resource of a JobBlock was included again: a paused job checks again at the next decision ({@link Workplaces#recheckExcluded}). */
    public void recheckExcluded(BlockPos jobBlock) {
        workplaces.recheckExcluded(jobBlock);
    }

    /**
     * "Try again" of the settler window (vault {@code Systems/GUI.md}): a job that waits on something ({@link
     * JobStatus#isWaiting}) forgets its block timer, the requests and patterns it skips and the wait after a fruitless
     * tool search, so the next decision checks it again.
     */
    public boolean tryAgain(BlockPos jobBlock) {
        if (!status(jobBlock).isWaiting()) {
            return false;
        }
        workplaces.existing(jobBlock).ifPresent(Workplace::forgetWaits);
        needs.tools().forgetSearch(jobBlock);
        loops.missions().forgetSearch();
        loops.doctors().forgetShortage(jobBlock);
        return true;
    }

    /** @return the level of the JobBlock of that job (1 if unknown) */
    public int jobBlockLevel(SettlerJob job) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return SettlementRules.MIN_LEVEL;
        }
        return JobBlockSite.levelAt(level, job.jobBlock());
    }

    /** @return the level the settler works at in that job (its skill, at most the JobBlock cap and what its needs allow) */
    public int effectiveLevel(SettlerJob job) {
        return needs.limit(job, cappedLevel(job));
    }

    /**
     * @return the level the settler's tool allows it to work at in that job: its capped level, lower while the tool need
     *         of that job is unmet (the other needs are not part of it)
     */
    public int toolLevel(SettlerJob job) {
        return needs.tools().limit(job, cappedLevel(job));
    }

    /**
     * @return what the settler's skill in that job allows and requires of its tool ({@link ToolStaircase.Rule#NONE} for a
     *         job outside the staircase)
     */
    ToolStaircase.Rule toolRule(SettlerJob job, ToolKind kind) {
        return kind.ruleOf().apply(cappedLevel(job));
    }

    /** @return the best tool on the belt that the settler's skill in that job allows, empty if the job has no profile or no such tool */
    public Optional<ItemStack> tool(SettlerJob job) {
        return ToolKind.of(job).flatMap(kind -> tool(job, kind));
    }

    /** @return the best tool on the belt that the settler's skill in that job allows */
    Optional<ItemStack> tool(SettlerJob job, ToolKind kind) {
        return kind.best(SettlerTools.belt(settler), toolRule(job, kind), () -> effectiveLevel(job));
    }

    /** @return the tool band (1-5) of the settler's skill in that job if it follows the tool staircase, else 0 */
    public int toolBand(SettlerJob job) {
        return needs.tools().band(job);
    }

    /** @return the tool need rows of the Needs tab, one per tool job */
    public List<NeedsReport.Row> toolRows() {
        return needs.tools().rows();
    }

    /** @return the tool needs of the settler's tool jobs */
    ToolNeeds toolNeeds() {
        return needs.tools();
    }

    /** @return the tool need states to save, one per tool job */
    public List<ToolNeeds.Saved> toolNeedStates() {
        return needs.tools().snapshot();
    }

    /** @param saved the saved tool need states */
    public void restoreToolNeeds(List<ToolNeeds.Saved> saved) {
        needs.tools().restore(saved);
    }

    /** @return the capped target level of that job: its skill, at most the JobBlock cap */
    int cappedLevel(SettlerJob job) {
        return settler.getSkills().effectiveLevel(job.jobType(), SettlementRules.skillCap(jobBlockLevel(job)));
    }

    /** @return whether unmet needs keep the settler below its capped target level in that job */
    public boolean limitedByNeeds(SettlerJob job) {
        return effectiveLevel(job) < cappedLevel(job);
    }

    /** @return the settler's need tier, from its current jobs */
    public int needTier() {
        return needs.tier();
    }

    /** @return the tier the settler works in: its need tier, lower after a downgrade */
    public int workingTier() {
        return needs.workingTier();
    }

    /** @return where the settler stands on the need tiers (saved with it) */
    public NeedState needState() {
        return needs.state();
    }

    /** @param saved the saved state */
    public void restoreNeeds(NeedState saved) {
        needs.restore(saved);
    }

    /** @return the settler's Entertainment (saved with it) */
    public Entertainment entertainment() {
        return needs.entertainment();
    }

    /** @param entertainment the Entertainment to keep: loaded from a save, or set by a source of Entertainment */
    public void setEntertainment(Entertainment entertainment) {
        needs.setEntertainment(entertainment);
    }

    /** @return the settler's luxury, the two parts of its score (saved with it) */
    public Luxury luxury() {
        return needs.luxury();
    }

    /** @param luxury the luxury to keep: loaded from a save, or set by a change of the settler's possessions */
    public void setLuxury(Luxury luxury) {
        needs.setLuxury(luxury);
    }

    /** Adds points of Entertainment from a Service act, once per day and kind of act ({@link Entertainment#addCapped}). */
    public void entertain(double points, Entertain.Cap cap, long day) {
        needs.entertain(points, cap, day);
    }

    /** @return how many of the needs that count for the reputation of the settlement are met now */
    public NeedTally needTally(ServerLevel level) {
        return needs.tally(level);
    }

    /** @return the needs as the Needs tab shows them now */
    public NeedsReport needsReport(ServerLevel level) {
        return needs.report(level);
    }

    /** @return the names of the needs the Roster lists as missing now: those of the settler's tier and below, and its tool needs */
    public List<Component> missingNeeds(ServerLevel level) {
        return needs.missing(level);
    }

    /** @return whether a need of the settler's tier or below is unmet now, tool needs aside */
    public boolean missesNeed(ServerLevel level) {
        return needs.missesNeed(level);
    }

    /** @return whether the settler sleeps in its own real bed, not at the camp */
    public boolean sleepsInOwnBed(ServerLevel level) {
        return resting.sleepsInOwnBed(level);
    }

    /** Goes to bed now, as at the start of the going-to-bed window (for tests; live the Schedule asks for it). */
    public void goToBedNow(ServerLevel level) {
        go(level, resting.evening(level, moment(level.getOverworldClockTime()).day(), true, activity));
    }

    /** Runs the need check of a decision on a given day (for tests; live it runs in every decision). */
    public void checkNeedsNow(ServerLevel level, long day) {
        needs.checkNow(level, day);
    }

    /** @return the meals of this settler */
    SettlerMeals meals() {
        return meals;
    }

    /** @return the rest of this settler */
    SettlerRest rest() {
        return resting;
    }

    /** {@link SettlerExp#gain} (the loops and GameTests in job/ call it on the shell) */
    void gainExp(ServerLevel level, SettlerJob job, int amount, int cap) {
        exp.gain(level, job, amount, cap);
    }

    /** {@link SettlerExp#gainAsApprentice} */
    void gainApprenticeExp(ServerLevel level, SettlerJob job, int amount, int cap) {
        exp.gainAsApprentice(level, job, amount, cap);
    }

    /** {@link SettlerExp#collectXp} */
    void collectXp(ServerLevel level, SettlerJob job, List<XpGain> gains, ItemStack used, SimulatedSpan span) {
        exp.collectXp(level, job, gains, used, span);
    }

    /** {@link SettlerExp#storeXp} */
    void storeXp(ServerLevel level, SettlerJob job, XpGain gain, OptionalLong catchUpDayTime) {
        exp.storeXp(level, job, gain, catchUpDayTime);
    }

    /** {@link SettlerExp#earnXp}: the entry point for every source of XP points (kills feed it too) */
    void earnXp(ServerLevel level, SettlerJob job, int points, ItemStack used, OptionalLong catchUpDayTime) {
        exp.earnXp(level, job, points, used, catchUpDayTime);
    }

    /** @return EXP per job and the XP counter of the settler */
    SettlerExp exp() {
        return exp;
    }

    /** Shows the thought bubble of the first favourite meal. */
    void showFavouriteMeal(Item meal) {
        thoughts.favouriteMeal(meal, !quiet());
    }

    /** Sends a chat message to the players near the settler (not during catch-up). */
    void announce(ServerLevel level, Component message, double range) {
        if (quiet()) {
            return;
        }
        for (net.minecraft.server.level.ServerPlayer player : level.players()) {
            if (player.distanceToSqr(settler) <= range * range) {
                player.sendSystemMessage(message);
            }
        }
    }

    // ---------------------------------------------------------------- per-tick work

    private void workTick(ServerLevel level) {
        if (activity == Activity.TALK) {
            // The conversation moves and turns the settler (SettlerSocial.tick); no work meanwhile.
            return;
        }
        if (activity == Activity.EATING) {
            settler.getNavigation().stop();
            go(level, meals.eatTick(level));
            return;
        }
        if (activity == Activity.SLEEP) {
            bedRest.waitForDoctor(level);
            return;
        }
        BlockPos target = movement.target();
        if (activity == Activity.IDLE || target == null) {
            return;
        }
        if (!movement.isAtTarget()) {
            return;
        }
        switch (activity) {
            case GO_TO_BED -> sleep(level);
            case FETCH_FOOD -> go(level, meals.atFoodPoint(level));
            case TAVERN -> go(level, tavern.arrived(level));
            case SCHOOL -> go(level, school.arrived(level));
            case STUDY -> {
                settler.getNavigation().stop();
                if (activeJob != null) {
                    countWorkTick(activeJob);
                }
            }
            case ORDER_DRINK -> {
                BodyStep step = tavern.atCounter(level);
                go(level, step);
                if (step instanceof BodyStep.Walk) {
                    // On the way back to the seat with the drink: it shows in the hand at once, not at the next decision.
                    observe();
                }
            }
            case FORAGE -> {
            }
            case PATIENT -> patient.waitAt(level, target);
            case WAIT_FOR_FOOD -> {
                // In the queue: stand and face the counter until food arrives or the wait is over (Schedule).
                settler.getNavigation().stop();
                settler.getLookControl().setLookAt(Vec3.atCenterOf(target));
            }
            default -> workAtTarget(level, target);
        }
    }

    /** At the target of a delivery or a job step. */
    private void workAtTarget(ServerLevel level, BlockPos target) {
        if (activeJob == null) {
            return;
        }
        if (activity == Activity.DELIVER) {
            delivery.arrive(level, activeJob);
            activity = Activity.IDLE;
            decide(level);
        } else if (activity == Activity.JOB) {
            SettlerJob job = activeJob;
            CategoryLoop loop = loop(job);
            if (loop != null) {
                settler.showJob(job);
                // At the target of a job step the loop works there; the step says whether the settler stands still.
                apply(level, job, loop.tickAtTarget(level, job, target));
            }
        }
    }

    /**
     * Drives movement and work while the settler is busy; blocks idle strolling.
     */
    private final class WorkGoal extends Goal {

        WorkGoal() {
            setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return activity != Activity.IDLE || settler.isSleeping();
        }

        /**
         * Starting this goal stops the idle stroll, and the stroll's stop clears the navigation: the path the decision
         * just requested is gone. It is requested again here.
         */
        @Override
        public void start() {
            if (activity != Activity.SLEEP && settler.getNavigation().isDone()) {
                movement.walkBackIfAway();
            }
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            if (settler.level() instanceof ServerLevel level) {
                long profile = com.gilfort.civmod.debug.CivProfiler.start();
                workTick(level);
                com.gilfort.civmod.debug.CivProfiler.stop(com.gilfort.civmod.debug.CivProfiler.Section.WORK, profile);
            }
        }
    }
}
