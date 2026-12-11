package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.BiomeBonus;
import com.gilfort.civmod.api.BlockingReason;
import com.gilfort.civmod.api.Entertain;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.api.ServiceProfile;
import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.Entertainment;
import com.gilfort.civmod.entertainment.Stage;
import com.gilfort.civmod.entertainment.Tavern;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.guard.Control;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.job.Schedule.Decision;
import com.gilfort.civmod.job.Schedule.Intent;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.social.SocialRules;
import com.google.common.base.Suppliers;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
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
    /** Players within this distance get the level-up message. */
    private static final double LEVEL_UP_RANGE = 32.0;
    /** Particles when the XP counter passes a hundred. */
    private static final int XP_BURST = 12;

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

    /** Save codec of the per-job buffers. */
    private static final Codec<List<BufferEntry>> BUFFERS_CODEC = RecordCodecBuilder.<BufferEntry>create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("job_block").forGetter(BufferEntry::jobBlock),
            JobBuffer.CODEC.fieldOf("items").forGetter(BufferEntry::buffer)
    ).apply(instance, BufferEntry::new)).listOf();

    /**
     * A saved buffer.
     *
     * @param jobBlock the JobBlock of the job
     * @param buffer   the buffer
     */
    public record BufferEntry(BlockPos jobBlock, JobBuffer buffer) {
    }

    private final Settler settler;
    /** One Workplace per JobBlock the settler works for. */
    private final Map<BlockPos, Workplace> jobWorkplaces = new HashMap<>();
    /** The work loop of each implemented Job Category. */
    private final Map<JobCategory, CategoryLoop> loops = new EnumMap<>(JobCategory.class);
    private final MissionLoop missions;
    private final ClerkLoop clerks;
    private final GuardLoop guards;
    private final ProducingLoop producing;
    /** The Deliveryman's loop: a second Logistics loop beside the Clerk's. */
    private final DeliverymanLoop deliverymen;
    private final PriestLoop priests;
    private final EventDay eventDay = new EventDay();
    private final TeacherLoop teachers;
    private final DoctorLoop doctors;
    private final UndertakerLoop undertakers;
    /** The visit of a hurt settler to an Infirmary. */
    private final SettlerPatient patient;
    private final ServiceLoop services;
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
    private @Nullable BlockPos target;
    private double bestDistance = Double.MAX_VALUE;
    private long lastProgressTick;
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
    /** Needs: the need tier and the limit it puts on the level the settler works at. */
    private final SettlerNeeds needs;
    /** Social life: the meeting check, the greetings and the conversations it leads to. */
    private final SettlerSocial social;
    /** Natural healing: one health an hour while not hungry, none when severely injured. */
    private final SettlerHealing healing;
    /** Where the settler delivers to (a Clerk drop-off takes at its counter). */
    private ClerkStorage.@Nullable Visit deliveryVisit;
    /** Clerk JobBlocks whose counter this settler found unreachable, with the day (a Clerk gives nothing out to it that day). */
    private final Map<BlockPos, Long> unreachableCounters = new HashMap<>();
    /** Reach of the current walking target (for a job step: the reach of its {@link JobStep.Walk}). */
    private double targetReach = REACH;
    /** Thought bubbles: sent when what the settler does changes. */
    private final SettlerThoughts thoughts;
    /** What the held item was last chosen for: it changes with the activity (vault Systems/Thought Bubbles.md). */
    private @Nullable HandKey handKey;

    // Catch-up (vault Systems/Settlement.md): missed time while unloaded.
    /** Minimum missed time that is caught up (2 real minutes). */
    public static final long CATCH_UP_MIN_GAP = 2400;
    /** The missed time waiting to be caught up. */
    private final CatchUpWindow window = new CatchUpWindow();
    private boolean quiet;
    /** What the running catch-up produced. */
    private CatchUpCounters counters = CatchUpCounters.NONE;
    /** Schedule decisions per catch-up step at most (meals in a row; guards against a meal that never ends). */
    private static final int CATCH_UP_DECISIONS = 64;

    /**
     * @param settler the settler
     */
    public SettlerWork(Settler settler) {
        this.settler = settler;
        loops.put(JobCategory.RESOURCE_COLLECTION, new ResourceCollectionLoop(this));
        missions = new MissionLoop(this);
        loops.put(JobCategory.MISSION, missions);
        clerks = new ClerkLoop(this);
        loops.put(JobCategory.LOGISTICS, clerks);
        // All Producing Jobs work through this one loop.
        producing = new ProducingLoop(this);
        loops.put(JobCategory.PRODUCING, producing);
        deliverymen = new DeliverymanLoop(this);
        priests = new PriestLoop(this);
        teachers = new TeacherLoop(this);
        doctors = new DoctorLoop(this);
        undertakers = new UndertakerLoop(this);
        services = new ServiceLoop(this);
        loops.put(JobCategory.SERVICE, services);
        guards = new GuardLoop(this);
        loops.put(JobCategory.GUARD, guards);
        patient = new SettlerPatient(this, guards);
        laborer = new Laborer(this);
        thoughts = new SettlerThoughts(settler);
        meals = new SettlerMeals(this);
        resting = new SettlerRest(settler);
        bedRest = new InfirmaryBedRest(this);
        drinks = new SettlerDrinks(this);
        tavern = new SettlerTavern(this, drinks);
        school = new SettlerSchool(this);
        needs = new SettlerNeeds(this);
        social = new SettlerSocial(settler);
        healing = new SettlerHealing(settler, meals, resting, bedRest);
        controlTrades = new ControlTrades(settler);
    }

    /**
     * @return every work loop of this settler (the category loops and the Deliveryman's)
     */
    private List<CategoryLoop> allLoops() {
        List<CategoryLoop> all = new ArrayList<>(loops.values());
        all.add(deliverymen);
        all.add(priests);
        all.add(teachers);
        all.add(doctors);
        all.add(undertakers);
        return all;
    }

    /**
     * Runs one decision now (for tests; live decisions run every {@value #DECISION_INTERVAL} ticks).
     *
     * @param level the level
     */
    public void decideNow(ServerLevel level) {
        decide(level);
    }

    /**
     * Decides once as while catching up: effects, messages and thought bubbles are held back (tests).
     *
     * @param level the level
     */
    public void decideQuietly(ServerLevel level) {
        boolean was = quiet;
        quiet = true;
        try {
            decide(level);
        } finally {
            quiet = was;
        }
    }

    /**
     * @return whether the settler is caught up (no effects, messages or sounds)
     */
    boolean quiet() {
        return quiet;
    }

    /** Tells every loop that the settler's work day is over. */
    private void endDay(ServerLevel level) {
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

    /**
     * @return the Laborer fallback of the settler
     */
    Laborer laborer() {
        return laborer;
    }

    /**
     * @return the block and Job the settler helps as a Laborer now, empty while it does not
     */
    public Optional<SettlerJob> helping() {
        return laborer.helping();
    }

    /**
     * @return the JobBlocks the settler has a Workplace for (its jobs, and the blocks it helped)
     */
    List<BlockPos> workplaceBlocks() {
        return List.copyOf(jobWorkplaces.keySet());
    }

    /**
     * @param day the day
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
        times = ServiceActs.dayTimes(settler.getJobs().stream().map(SettlerJob::jobType).toList(), times);
        OptionalLong returned = missions.returnedOn(day);
        if (returned.isPresent() && returned.getAsLong() < times.workEnd()) {
            times = times.withWorkEnd(returned.getAsLong());
        }
        // Last, so nothing above ends the day of a Guard: it is on duty around the clock.
        return GuardDuty.dayTimes(settler, times);
    }

    /**
     * @return whether this settler is a Clerk on a fatigue break (its counter starts no new service)
     */
    boolean clerkOnBreak() {
        return clerks.onBreak();
    }

    /**
     * A hand-out at the counter of this settler's Clerk JobBlock: EXP (base EXP × JobBlock level), in live play with an
     * arm swing and a sound.
     *
     * @param level   the level
     * @param clerk   the Clerk JobBlock
     * @param effects whether to show the swing and sound
     */
    void handedOut(ServerLevel level, BlockPos clerk, boolean effects) {
        Optional<SettlerJob> job = settler.getJobs().stream().filter(found -> found.jobBlock().equals(clerk)).findFirst();
        if (job.isEmpty()) {
            return;
        }
        int jobBlockLevel = jobBlockLevel(job.get());
        gainExp(level, job.get(), job.get().jobType().baseExp() * jobBlockLevel, SettlementRules.skillCap(jobBlockLevel));
        if (effects && !quiet) {
            settler.swing(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, false);
            level.playSound(null, settler.getX(), settler.getY(), settler.getZ(), net.minecraft.sounds.SoundEvents.ITEM_PICKUP,
                    net.minecraft.sounds.SoundSource.NEUTRAL, 0.4F, 1.0F);
        }
    }

    /**
     * @return the Mission loop (reserved or current mission)
     */
    MissionLoop missions() {
        return missions;
    }

    /**
     * @return the Priest's loop
     */
    PriestLoop priests() {
        return priests;
    }

    /**
     * @return the Doctor loop (shift and patient of a Doctor)
     */
    DoctorLoop doctors() {
        return doctors;
    }

    /**
     * @return the settler as a patient in bed
     */
    InfirmaryBedRest bedRest() {
        return bedRest;
    }

    /**
     * @return the settler as a patient of an Infirmary
     */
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
                && (status(job.jobBlock()) == JobStatus.DELIVERING || loop(job) == deliverymen && deliverable(job));
    }

    /**
     * @return the settler
     */
    Settler settler() {
        return settler;
    }

    /**
     * @param job a job
     * @return the work loop of the job's category (null if the category is not implemented)
     */
    @Nullable CategoryLoop loop(SettlerJob job) {
        if (job.jobType() == ModJobs.DELIVERYMAN.get()) {
            return deliverymen;
        }
        if (job.jobType().category() == JobCategory.SERVICE) {
            // The Tavern Host holds its counter like a Clerk; the Priest prays; the Teacher stays at its desk; the Doctor stays at its
            // Infirmary; the Undertaker fetches and buries the dead; any other Service Job plays the acts of its profile; the
            // Administrator has none and no work.
            if (ClerkStorage.shiftEnd(job.jobType()).isPresent()) {
                return clerks;
            }
            if (job.jobType() == ModJobs.PRIEST.get()) {
                return priests;
            }
            if (job.jobType() == ModJobs.TEACHER.get()) {
                return teachers;
            }
            if (job.jobType() == ModJobs.DOCTOR.get()) {
                return doctors;
            }
            if (job.jobType() == ModJobs.UNDERTAKER.get()) {
                return undertakers;
            }
            return job.jobType().profile(ServiceProfile.class).isPresent() ? services : null;
        }
        CategoryLoop loop = loops.get(job.jobType().category());
        // The Logistics category has two loops: the Clerk's (here) and the Deliveryman's (above).
        return loop == clerks && job.jobType() != ModJobs.CLERK.get() ? null : loop;
    }

    /**
     * @return the goal that drives movement and work while the settler has something to do
     */
    public Goal goal() {
        return new WorkGoal();
    }

    /**
     * @return the goal that fights the enemies of a Guard; it outranks {@link #goal()} while a fight lasts
     */
    public Goal guardGoal() {
        return guards.fightGoal();
    }

    /**
     * @return the retreat and the help call of a Guard: its goal walks it to the post or to a call, and it tells the status
     */
    public GuardRetreat guardRetreat() {
        return guards.retreat();
    }

    /**
     * @return what the settler window says while the settler is a patient, empty while it is none
     */
    public Optional<net.minecraft.network.chat.Component> patientStatus() {
        return patient.statusText();
    }

    /** A Guard that is called away or withdraws leaves a meal or a delivery; a job step goes on, the Guard's own walk moves it. */
    void leaveActivity() {
        // A Guard that is called from its bed stands up first.
        getOutOfBed();
        if (activity != Activity.JOB && activity != Activity.IDLE && activity != Activity.TALK) {
            stop();
            deliveryVisit = null;
        }
    }

    /**
     * @param jobBlock the Guard Post of a Guard job
     * @return the mode the Guard acts on: the one of its last decision outside a fight
     */
    public Optional<GuardMode> appliedGuardMode(BlockPos jobBlock) {
        return guards.appliedMode(jobBlock);
    }

    /**
     * @param jobBlock the Guard Post of a Guard job
     * @return where the Guard's route in Patrol or Roam mode leads now (a guard point or a JobBlock), empty in Guard mode
     */
    public Optional<BlockPos> guardStop(BlockPos jobBlock) {
        return guards.stopOf(jobBlock);
    }

    /**
     * @return whether the settler is a Guard that stands at a stop right now ({@link GuardDuty#standsAtStop})
     */
    public boolean standsAtGuardStop() {
        return guards.standsAtStop();
    }

    /**
     * @return the Control trades the settler makes as a Guard
     */
    public ControlTrades controlTrades() {
        return controlTrades;
    }

    /**
     * @param job a job
     * @return whether the settler is on a job step of that job, walking to its work or working
     */
    boolean isWorking(SettlerJob job) {
        return activity == Activity.JOB && job.equals(activeJob);
    }

    // ---------------------------------------------------------------- persistence

    /**
     * @return the codec value of the buffers
     */
    public BuffersSnapshot snapshot() {
        List<BufferEntry> buffers = new ArrayList<>();
        List<WorkPlaceEntry> workPlaces = new ArrayList<>();
        List<SavedScan> saved = new ArrayList<>();
        jobWorkplaces.forEach((jobBlock, workplace) -> {
            if (!workplace.buffer().isEmpty()) {
                buffers.add(new BufferEntry(jobBlock, workplace.buffer()));
            }
            workplace.savedWorkPlace().ifPresent(workPlaces::add);
            workplace.savedScan().ifPresent(saved::add);
        });
        long clock = settler.level() instanceof ServerLevel level ? level.getOverworldClockTime() : -1L;
        return new BuffersSnapshot(buffers, workPlaces, saved, window.save(clock), missions.trip(), undertakers.carried());
    }

    /**
     * Catch-up bookkeeping saved with the settler.
     *
     * @param activeClock the clock at saving (the settler was active until then)
     * @param from        start of missed time not caught up yet, -1 if none
     * @param to          end of that missed time
     */
    public record CatchUpState(long activeClock, long from, long to) {
        /** Save codec. */
        public static final Codec<CatchUpState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.fieldOf("active_clock").forGetter(CatchUpState::activeClock),
                Codec.LONG.optionalFieldOf("from", -1L).forGetter(CatchUpState::from),
                Codec.LONG.optionalFieldOf("to", -1L).forGetter(CatchUpState::to)
        ).apply(instance, CatchUpState::new));

        /** No catch-up information (older saves). */
        public static final CatchUpState NONE = new CatchUpState(-1L, -1L, -1L);
    }

    /**
     * The work place of the day of a job.
     *
     * @param jobBlock the JobBlock of the job
     * @param poi      the work place
     * @param day      the day it was chosen for
     * @param biome    the biome its biome bonuses were read at that day, empty if they were not read yet
     */
    public record WorkPlaceEntry(BlockPos jobBlock, BlockPos poi, long day, Optional<ResourceKey<Biome>> biome) {
        /** Save codec. */
        public static final Codec<WorkPlaceEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BlockPos.CODEC.fieldOf("job_block").forGetter(WorkPlaceEntry::jobBlock),
                BlockPos.CODEC.fieldOf("poi").forGetter(WorkPlaceEntry::poi),
                Codec.LONG.fieldOf("day").forGetter(WorkPlaceEntry::day),
                ResourceKey.codec(Registries.BIOME).optionalFieldOf("biome").forGetter(WorkPlaceEntry::biome)
        ).apply(instance, WorkPlaceEntry::new));

        /**
         * A work place whose biome was not read yet.
         *
         * @param jobBlock the JobBlock of the job
         * @param poi      the work place
         * @param day      the day it was chosen for
         */
        public WorkPlaceEntry(BlockPos jobBlock, BlockPos poi, long day) {
            this(jobBlock, poi, day, Optional.empty());
        }
    }

    /**
     * Saved work state: buffers, the work places of the day, scans, catch-up and the reserved or current mission.
     *
     * @param entries    the buffers
     * @param workPlaces the work places of the day
     * @param scans      the scans
     * @param catchUp    the catch-up bookkeeping
     * @param trip       the reserved or current mission
     * @param carried    the dead settler an Undertaker carries
     */
    public record BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp,
            Optional<MissionTrip> trip, Optional<CarriedDead> carried) {

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         * @param scans      the scans
         * @param catchUp    the catch-up bookkeeping
         * @param trip       the reserved or current mission
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp,
                Optional<MissionTrip> trip) {
            this(entries, workPlaces, scans, catchUp, trip, Optional.empty());
        }

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces) {
            this(entries, workPlaces, List.of(), CatchUpState.NONE);
        }

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         * @param scans      the scans
         * @param catchUp    the catch-up bookkeeping
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp) {
            this(entries, workPlaces, scans, catchUp, Optional.empty());
        }

        private static final Codec<BuffersSnapshot> CURRENT = RecordCodecBuilder.create(instance -> instance.group(
                BUFFERS_CODEC.optionalFieldOf("buffers", List.of()).forGetter(BuffersSnapshot::entries),
                WorkPlaceEntry.CODEC.listOf().optionalFieldOf("work_places", List.of()).forGetter(BuffersSnapshot::workPlaces),
                SavedScan.CODEC.listOf().optionalFieldOf("scans", List.of()).forGetter(BuffersSnapshot::scans),
                CatchUpState.CODEC.optionalFieldOf("catch_up", CatchUpState.NONE).forGetter(BuffersSnapshot::catchUp),
                MissionTrip.CODEC.optionalFieldOf("mission").forGetter(BuffersSnapshot::trip),
                CarriedDead.CODEC.optionalFieldOf("carried").forGetter(BuffersSnapshot::carried)
        ).apply(instance, BuffersSnapshot::new));

        /** Save codec; also reads the earlier format (a plain list of buffers). */
        public static final Codec<BuffersSnapshot> CODEC = Codec.withAlternative(CURRENT,
                BUFFERS_CODEC.xmap(entries -> new BuffersSnapshot(entries, List.of()), BuffersSnapshot::entries));
    }

    /**
     * Restores the saved work state into the Workplaces (status and blocked time are not saved and stay).
     *
     * @param snapshot the saved work state
     */
    public void restore(BuffersSnapshot snapshot) {
        if (settler.level() instanceof ServerLevel level) {
            // The dropped work places of the day are free again until the next decision occupies the restored ones.
            SettlementData data = SettlementData.get(level);
            jobWorkplaces.keySet().forEach(jobBlock -> OccupiedPlaces.releaseJob(data, settler.getUUID(), jobBlock));
        }
        jobWorkplaces.values().forEach(Workplace::clearSaved);
        snapshot.entries().forEach(entry -> workplace(entry.jobBlock()).restoreBuffer(entry.buffer()));
        snapshot.workPlaces().forEach(entry -> workplace(entry.jobBlock()).restoreWorkPlace(entry));
        snapshot.scans().forEach(scan -> workplace(scan.jobBlock()).restoreScan(scan));
        allLoops().forEach(loop -> loop.restore(snapshot));
        window.restore(snapshot.catchUp());
    }

    // ---------------------------------------------------------------- queries for the GUI

    /**
     * @param jobBlock a JobBlock position
     * @return the status of that job
     */
    public JobStatus status(BlockPos jobBlock) {
        return existingWorkplace(jobBlock).map(Workplace::status).orElse(JobStatus.IDLE);
    }

    /**
     * The biome bonuses acting on the settler's job at a JobBlock today (vault {@code Systems/JobBlock.md}): read at
     * the Job's biome position once per day and place.
     *
     * @param level    the level
     * @param jobBlock a JobBlock position
     * @return the bonuses, {@link BiomeBonus#NONE} if the settler holds no job there or has no work place yet
     */
    public BiomeBonus biomeBonus(ServerLevel level, BlockPos jobBlock) {
        Optional<SettlerJob> job = settler.jobAt(jobBlock);
        if (job.isEmpty()) {
            return BiomeBonus.NONE;
        }
        Job type = job.get().jobType();
        return existingWorkplace(jobBlock).map(workplace -> workplace.biomeBonus(level, type))
                .orElseGet(() -> BiomeBonuses.today(level, type, jobBlock, null));
    }

    /**
     * The base job factor acting on the settler's job at a JobBlock today ({@link StationExtras}): the highest matching
     * station extra at the station of the day, read once per day and station, else the Job's job factor.
     *
     * @param level    the level
     * @param jobBlock a JobBlock position
     * @return the base job factor (the Job's own if the settler has no work place there yet; 1 without a job there)
     */
    public double jobFactor(ServerLevel level, BlockPos jobBlock) {
        return settler.jobAt(jobBlock).map(job -> existingWorkplace(jobBlock).map(workplace -> workplace.jobFactor(level, job.jobType()))
                .orElseGet(() -> job.jobType().jobFactor())).orElse(1.0);
    }

    /**
     * @param jobBlock a JobBlock position
     * @return the status of that job as text, naming what it is about (e.g. "Collecting – Lumberjack")
     */
    public net.minecraft.network.chat.Component statusText(BlockPos jobBlock) {
        return existingWorkplace(jobBlock).map(workplace -> workplace.status().displayName(workplace.statusSubject()))
                .orElseGet(JobStatus.IDLE::displayName);
    }

    /**
     * @param job a job
     * @return a Deliveryman's carry capacity in stacks (9 at skill level 1 to 27 at 100), 0 for other jobs
     */
    public int carryStacks(SettlerJob job) {
        return loop(job) == deliverymen ? DeliverymanLoop.carryStacks(effectiveLevel(job)) : 0;
    }

    /**
     * @param jobBlock a JobBlock position
     * @return the buffer of that job (empty if none)
     */
    public JobBuffer buffer(BlockPos jobBlock) {
        return existingWorkplace(jobBlock).map(Workplace::buffer).orElseGet(JobBuffer::new);
    }

    /**
     * @return whether the settler is away on a mission (invisible, no AI, no hunger)
     */
    public boolean isAway() {
        return missions.isAway();
    }

    /**
     * @return whether the settler is on a job step, walking to its work or working (the Bard's round looks for such settlers)
     */
    public boolean atWork() {
        return activity == Activity.JOB && activeJob != null;
    }

    /**
     * @return the mission the settler is away on or waits to leave for, for the GUI
     */
    public Optional<net.minecraft.network.chat.Component> missionStatus() {
        return settler.level() instanceof ServerLevel level ? missions.status(level) : Optional.empty();
    }

    /**
     * @return the reserved or current mission
     */
    public Optional<MissionTrip> missionTrip() {
        return missions.trip();
    }

    /**
     * Ends the mission if its return time has passed (called at every decision; public for tests).
     *
     * @param level the level
     * @param clock the world time
     * @return whether the settler returned
     */
    public boolean returnFromMission(ServerLevel level, long clock) {
        return missions.returnIfDue(level, clock);
    }

    /**
     * Fixes the outcome of every following mission instead of rolling it (for tests).
     *
     * @param outcome the outcome
     */
    public void forceMissionOutcome(com.gilfort.civmod.mission.MissionRules.Outcome outcome) {
        missions.forceOutcome(outcome);
    }

    /**
     * @return the job the settler works at now, on a job step or while it delivers the result of one; empty while it rests, eats or
     *         walks elsewhere, although {@link #activeJob()} still names the last job then
     */
    Optional<SettlerJob> jobInProgress() {
        return activity == Activity.JOB || activity == Activity.DELIVER ? activeJob() : Optional.empty();
    }

    /**
     * @return the job the settler currently works on
     */
    public Optional<SettlerJob> activeJob() {
        return Optional.ofNullable(activeJob);
    }

    /**
     * @param pos a block
     * @return whether the settler works the block now and players must not open it (it stands at its target and its job
     *         uses the block: the target, see {@link CategoryLoop#usesTarget}, or a further one, see
     *         {@link CategoryLoop#usesPlace})
     */
    public boolean worksAt(BlockPos pos) {
        SettlerJob job = activeJob;
        CategoryLoop loop = job == null ? null : loop(job);
        return activity == Activity.JOB && loop != null && target != null && isAtTarget() && loop.usesTarget(job)
                && (pos.equals(target) || loop.usesPlace(job, pos));
    }

    /**
     * A JobBlock the settler works at is about to leave its settlement. It is still on record, which it is not any more
     * when {@link #forget} follows.
     *
     * @param level the level
     * @param site  the JobBlock
     */
    public void jobBlockClosing(ServerLevel level, JobBlockSite site) {
        doctors.closing(level, site);
    }

    /**
     * The settler dies or is removed for good: an Undertaker puts down the dead settler it carries where it stands and frees the
     * corpse it was on its way to. Call before the settler is saved for its own corpse.
     *
     * @param level the level
     */
    public void settlerGone(ServerLevel level) {
        undertakers.settlerGone(level);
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
        Workplace workplace = jobWorkplaces.remove(jobBlock);
        if (settler.level() instanceof ServerLevel level) {
            // Its work places are free for the other settlers again.
            OccupiedPlaces.releaseJob(SettlementData.get(level), settler.getUUID(), jobBlock);
            if (workplace != null) {
                workplace.buffer().stacks().forEach(stack -> settler.spawnAtLocation(level, stack.copy()));
            }
        }
        if (activeJob != null && activeJob.jobBlock().equals(jobBlock)) {
            stop();
        }
    }

    /**
     * Empties the buffers of every job without dropping or delivering them: a settler that perished loses what it
     * carried. Call before its jobs are forgotten.
     */
    public void loseBuffers() {
        jobWorkplaces.values().forEach(workplace -> workplace.buffer().takeAll(stack -> true));
    }

    // ---------------------------------------------------------------- decisions

    /**
     * Called every tick from the settler's AI step; settles hunger and decides every {@value #DECISION_INTERVAL} ticks.
     *
     * @param level the level
     */
    public void aiStep(ServerLevel level) {
        // First tick after loading: remember missed time for the catch-up simulation.
        window.resolveSaved(level.getOverworldClockTime(), CATCH_UP_MIN_GAP, settler.isHomeless());
        if ((settler.tickCount + settler.getId()) % DECISION_INTERVAL == 0) {
            long profile = com.gilfort.civmod.debug.CivProfiler.start();
            meals.accountHunger(level);
            if (window.pending() && !window.registered()) {
                if (!settlementExists(level)) {
                    window.drop();
                } else if (startCatchUpScan(level)) {
                    window.register();
                    CatchUp.register(level, settler);
                }
            }
            decide(level);
            com.gilfort.civmod.debug.CivProfiler.stop(com.gilfort.civmod.debug.CivProfiler.Section.DECISIONS, profile);
        }
        controlTrades.step(level);
    }

    /**
     * @return where the settler spends (or spent) the night, if already decided
     */
    public Optional<RestPlace> restPlace() {
        return resting.restPlace();
    }

    /** Decides the next step, then shows what changed (pose, thought bubble, held item). */
    private void decide(ServerLevel level) {
        // A settler loaded without the job it carried a dead settler for puts it down first.
        undertakers.putDownWithoutJob(level);
        startDecision();
        decideStep(level);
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
        if (missions.departed() && (window.pending() || !missions.returnIfDue(level, clock))) {
            if (missions.isAway()) {
                // Away: nothing to decide until the return (missed time is caught up first).
                return;
            }
            if (activity != Activity.JOB) {
                // Walking out was interrupted (loaded again, or not started): it goes on before anything else.
                missions.resumeLeaving().ifPresent(job -> apply(level, job, missions.leave(level)));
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
            Optional<SettlerJob> leading = missions.leadingJob(level);
            if (leading.isPresent() && apply(level, leading.get(), missions.lead(level))) {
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
        if (guards.retreat().takesOverDecision(level)) {
            // A Guard on its way to its post, or to a help call: its goal walks it, nothing is decided meanwhile.
            return;
        }
        if (guards.fighting() && (activity == Activity.PATIENT || bedRest.holdsInfirmaryBed())) {
            // A Guard that hits back on its visit to a Doctor, or from its bed there, goes on once the fight is over.
            return;
        }
        if (restsAsPatient(level, day, dayTime)) {
            // Before the Schedule, which would wake a patient in the morning or send it to its own bed.
            return;
        }
        // The body first: stay asleep, wake, return to the rest place after a skipped night, keep foraging.
        boolean woke = false;
        Optional<Intent> body = Schedule.wakeUp(snapshot(level, day, dayTime, meals.lookup(level, dayTime),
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
            body = Schedule.wakeUp(snapshot(level, day, dayTime, meals.lookup(level, dayTime), liveFacts(level, false, woke)));
        }
        meals.checkHunger();
        checkStuck(level);

        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
        checkNeeds(level, day, dayTime, foodLookup);
        if (CivModConfig.SOCIAL_LIFE.get() && !social.holdsDecision() && !window.pending() && !quiet) {
            // Live only: greetings and conversations are not simulated in catch-up. A seated Tavern guest never starts one.
            social.meet(level, interruptible(level), !tavern.sitsAtSeat(activity));
        }
        if (social.holdsDecision()) {
            // In a conversation (also one that just began): nothing is decided until it ends, and then the settler goes
            // back to its step.
            return;
        }
        Decision decision = Schedule.next(snapshot(level, day, dayTime, foodLookup, liveFacts(level, false, woke)));
        act(level, decision, foodLookup, day, dayTime);
    }

    private void checkNeeds(ServerLevel level, long day, long dayTime, SettlerMeals.FoodLookup foodLookup) {
        if (!window.pending() && dayTime >= dayTimes(day).wake()) {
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
        guards.visitsDoctor(level);
        go(level, step.get());
        return true;
    }

    /**
     * Whether the Schedule would send the settler, up and with nothing else to do, to a meal now: to a food point, to wait
     * for food or out foraging. A settler that finds none complains as usual.
     */
    boolean mealDue(ServerLevel level, long day, long dayTime) {
        // The facts of a catch-up decision say just that: awake, idle, nothing to deliver, no job step that holds it.
        Decision decision = Schedule.next(snapshot(level, day, dayTime, meals.lookup(level, dayTime), SnapshotFacts.catchUp(false)));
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
        doctors.goOffShift();
        laborer.interrupt(level);
        tavern.leave();
        SettlerJob job = activeJob;
        if (job != null && !status(job.jobBlock()).waitsForRoom() && !doctors.lacksMaterial(job.jobBlock())) {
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
        if (bed.equals(target) && (activity == Activity.SLEEP || activity == Activity.GO_TO_BED)) {
            wake();
            settler.getNavigation().stop();
        }
    }

    /**
     * Whether the settler may be interrupted by company (vault {@code Systems/Entertainment.md}): awake and visible, and
     * not away on a Mission, leading Villagers, serving a customer, treating a patient or waiting at an Infirmary, eating,
     * playing as a Bard or {@link #threatened}.
     * Walking, working (a Bard on its round included), a work break and sitting (also a seated Tavern guest) can be
     * interrupted. A new state that must not be interrupted is one more component of {@link SocialRules.Situation}.
     *
     * @param level the level
     * @return whether the meeting check may run for this settler
     */
    boolean interruptible(ServerLevel level) {
        // A conversation would break off a treatment, a waiting patient would lose its place and a pupil would leave its class.
        boolean serving = settler.getJobs().stream().anyMatch(job -> loop(job) == clerks && ClerkCounter.busy(level, job.jobBlock()))
                || doctors.treating(level.getGameTime()) || undertakers.busy() || activity == Activity.PATIENT && isAtTarget()
                || school.sitsAtSeat(activity);
        return SocialRules.interruptible(new SocialRules.Situation(asleep(), unseen(), missions.departed(), missions.leading(), serving,
                activity == Activity.EATING, playing(), social.inConversation(), threatened()));
    }

    /**
     * @return whether the settler is awake and not on a mission, as the meeting check reads it: what a Guard's Control trade asks
     */
    boolean awakeAndNotOnMission() {
        return !(asleep() || unseen() || missions.departed() || missions.leading());
    }

    private boolean asleep() {
        return settler.isSleeping() || activity == Activity.SLEEP;
    }

    /** Invisible: away on a Mission, or foraging. */
    private boolean unseen() {
        return settler.isAway() || settler.isInvisible();
    }

    /**
     * Whether a threat has the settler (vault {@code Systems/Health.md}): it flees from a mob, or it is a Guard that
     * fights, retreats, recovers or answers a help call. A threatened settler neither talks nor greets. Reads the state of
     * the flight and of the Guard, nothing is scanned.
     */
    boolean threatened() {
        long now = settler.level().getGameTime();
        return settler.getFlight().holdsSettler(now) || guards.threatened(now);
    }

    /**
     * A threat reaches the settler (a mob goes for it or hurts it, a help call): a running conversation ends at once,
     * without points and without a cooldown. Does nothing for a settler that talks to nobody.
     */
    public void breakOffTalk() {
        social.breakOff();
    }

    /** Whether the settler is a Bard whose status says it plays now (at a stop of its round, or on its Stage). */
    private boolean playing() {
        SettlerJob job = activeJob;
        return job != null && activity == Activity.JOB && status(job.jobBlock()) == JobStatus.PLAYING;
    }

    /**
     * @return the social life of this settler
     */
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

    /**
     * @return whether a conversation holds the settler's decisions: it stands still or walks to its partner
     */
    public boolean talkHoldsDecision() {
        return social.holdsDecision();
    }

    /**
     * The meeting check of a visitor, with the rules of a settler's (vault {@code Systems/Entertainment.md}). A visitor has no work
     * decision, so its own decision step runs the check. Nothing happens while it is in a conversation or the config
     * {@code socialLife} is off.
     *
     * @param level the level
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
        Resume before = new Resume(activity, target, targetReach);
        endBreak();
        settler.getNavigation().stop();
        if (walkTo == null) {
            activity = Activity.TALK;
            target = null;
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
        target = before.target();
        targetReach = before.reach();
        bestDistance = Double.MAX_VALUE;
        lastProgressTick = level.getGameTime();
        settler.getNavigation().stop();
        BlockPos back = target;
        if (back != null && activity != Activity.SLEEP && !isAtTarget()) {
            settler.getNavigation().moveTo(back.getX() + 0.5, back.getY(), back.getZ() + 0.5, 0.6);
        }
        observe();
    }

    /**
     * Replaces the random rolls of the meeting check (tests).
     *
     * @param rolls the numbers to roll, null for random ones
     */
    public void scriptSocialRolls(@Nullable DoubleSupplier rolls) {
        social.script(rolls);
    }

    /**
     * Replaces the random source of the Mastery rolls of the Producing Jobs (tests).
     *
     * @param random the source to roll with, null for the settler's own
     */
    public void scriptMasteryRandom(@Nullable RandomSource random) {
        producing.scriptMastery(random);
    }

    /**
     * @return what the settler is doing now
     */
    Activity activity() {
        return activity;
    }

    /**
     * @return whether the settler is in the activity of a conversation (stopped, or walking to its partner)
     */
    boolean talking() {
        return activity == Activity.TALK;
    }

    /**
     * @return whether the settler sits at its Tavern seat
     */
    boolean seatedGuest() {
        return tavern.sitsAtSeat(activity);
    }

    /** Shows the speech bubble of a conversation above the settler. */
    void conversationBubble() {
        thoughts.conversation(!quiet);
    }

    /**
     * @param clock a clock value
     * @return this settler's day and day time then: a Clerk's day begins at its early waking time before 06:00
     */
    Schedule.Moment moment(long clock) {
        return Schedule.moment(clock, dayTimes(DayClock.day(clock) + 1));
    }

    /**
     * The facts of a Schedule snapshot in which a live decision and a simulated catch-up hour differ; everything else
     * is read from the settler the same way for both ({@link #snapshot}).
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
    private record SnapshotFacts(boolean nightSkipped, boolean sleeping, Activity activity, BooleanSupplier jobStepHolds,
            BooleanSupplier deliveryPending, boolean noFood, BooleanSupplier tavern) {

        /**
         * Catch-up: awake, no skipped night (catch-up runs whole hours of the day), idle, no job step holding the
         * decision (work is simulated per hour), nothing left to deliver (output goes straight to the drop-off), no walk
         * to the Tavern (a missed Tavern evening is simulated apart, {@link Tavern#catchUp}).
         *
         * @param noFood whether a meal just found nothing to take
         */
        static SnapshotFacts catchUp(boolean noFood) {
            boolean nightSkipped = false;
            boolean sleeping = false;
            Activity activity = Activity.IDLE;
            BooleanSupplier jobStepHolds = () -> false;
            BooleanSupplier deliveryPending = () -> false;
            return new SnapshotFacts(nightSkipped, sleeping, activity, jobStepHolds, deliveryPending, noFood, () -> false);
        }
    }

    /**
     * The snapshot facts of a live decision: the settler as it is now.
     *
     * @param nightSkipped whether the night was skipped since the last decision
     * @param woke         whether the settler was just woken in this decision (it counts as awake)
     */
    private SnapshotFacts liveFacts(ServerLevel level, boolean nightSkipped, boolean woke) {
        boolean sleeping = settler.isSleeping() && !woke;
        BooleanSupplier jobStepHolds = () -> jobStepHolds(level);
        Schedule.Moment now = moment(level.getOverworldClockTime());
        long day = now.day();
        Supplier<Boolean> deliveryPending = Suppliers.memoize(() -> workJobs(level).stream().anyMatch(job -> deliveryDue(job, day)));
        boolean noFood = false;
        return new SnapshotFacts(nightSkipped, sleeping, activity, jobStepHolds, deliveryPending::get, noFood,
                () -> tavern.attends(level, day, now.dayTime()));
    }

    /**
     * @param job a job
     * @return whether its buffer holds something that goes to the drop-off (not only what its loop keeps)
     */
    boolean deliverable(SettlerJob job) {
        return buffer(job.jobBlock()).stacks().stream().anyMatch(stack -> !kept(job, stack));
    }

    /** Whether an item stays in the job's buffer when it is delivered ({@link CategoryLoop#keeps}). */
    private boolean kept(SettlerJob job, ItemStack stack) {
        CategoryLoop loop = loop(job);
        return loop != null && loop.keeps(job, stack);
    }

    /**
     * Whether a job has something to deliver after work: each drop-off is tried once, a full one waits for the next day.
     *
     * @param day the day
     */
    private boolean deliveryDue(SettlerJob job, long day) {
        return deliverable(job) && existingWorkplace(job.jobBlock()).filter(workplace -> workplace.fullAfterWork(day)).isEmpty();
    }

    /**
     * Builds the Schedule snapshot, for live play and catch-up alike. Food points are looked up (once) only if a rule
     * asks; the job step is asked only during a job step.
     *
     * @param facts what differs between a live decision ({@link #liveFacts}) and catch-up ({@link SnapshotFacts#catchUp})
     */
    private Schedule.Snapshot snapshot(ServerLevel level, long day, long dayTime, SettlerMeals.FoodLookup foodLookup, SnapshotFacts facts) {
        SettlerFood food = settler.getFood();
        boolean noFood = facts.noFood();
        return new Schedule.Snapshot(day, dayTime, food.level(), meals.provisions(),
                CivModConfig.PROVISION_NUTRITION.get(), !noFood && meals.hasPocketMeal(),
                () -> !noFood && foodLookup.get().isPresent(), () -> meals.pantryToWaitAt(level).isPresent(), settler.isHomeless(),
                facts.sleeping(), food.forageDay(), facts.nightSkipped(), facts.activity(), facts.jobStepHolds(),
                food.morningDay() == day, food.eatenDay() == day, meals.waitStart(day), facts.deliveryPending(), facts.tavern(),
                dayTimes(day), settler.getFlight().recentlyThreatened(level.getGameTime()),
                Participation.FORAGING.includes(settler));
    }

    private boolean jobStepHolds(ServerLevel level) {
        SettlerJob job = activeJob;
        CategoryLoop loop = job == null ? null : loop(job);
        return activity == Activity.JOB && loop != null && connected(level, job) && apply(level, job, loop.holdsDecision(level, job));
    }

    private static boolean connected(ServerLevel level, SettlerJob job) {
        return JobBlockSite.blockAt(level, job.jobBlock()).filter(SettlementBlock::connected).isPresent();
    }

    // ---------------------------------------------------------------- thought bubbles and held item

    /** What the held item depends on (the food while eating: a meal of several items shows each in turn; the drink of a Tavern guest). */
    private record HandKey(Activity activity, @Nullable SettlerJob job, JobStatus status, Item carried) {
    }

    /**
     * @return the last thought bubbles this settler sent (bubbles and problem on / off), oldest first
     */
    public List<ThoughtBubble.Show> recentThoughts() {
        return thoughts.recent();
    }

    /**
     * Shows the Job's thought bubble after an automatic assignment.
     *
     * @param job the job the settler was automatically assigned to
     */
    public void assigned(SettlerJob job) {
        thoughts.assigned(job, !quiet);
    }

    /**
     * Sends the problems that are on to a player that starts seeing the settler.
     *
     * @param player the player
     */
    public void showProblemsTo(net.minecraft.server.level.ServerPlayer player) {
        thoughts.showProblemsTo(player);
    }

    /** Sends the thought bubbles of what changed and lets the held item follow the activity. */
    void observe() {
        JobStatus status = activeJob == null ? JobStatus.IDLE : status(activeJob.jobBlock());
        thoughts.update(new SettlerThoughts.Now(activeJob, activityBubble(status), problems()), !quiet);
        HandKey key = new HandKey(activity, activeJob, status,
                activity == Activity.EATING ? meals.eatingItem().getItem() : tavern.drinkInHand(activity).getItem());
        if (!key.equals(handKey)) {
            handKey = key;
            ItemStack held = heldItem(status);
            if (!ItemStack.matches(held, settler.getItemBySlot(EquipmentSlot.MAINHAND))) {
                settler.setItemSlot(EquipmentSlot.MAINHAND, held);
            }
        }
    }

    private @Nullable ThoughtBubble activityBubble(JobStatus status) {
        return switch (activity) {
            case DELIVER -> ThoughtBubble.DROP_OFF;
            case GO_TO_BED -> ThoughtBubble.BED;
            case FETCH_FOOD, WAIT_FOR_FOOD, EATING -> ThoughtBubble.EATING;
            case JOB -> switch (status) {
                case FETCHING_TOOL, FETCHING_INPUTS, COLLECTING -> ThoughtBubble.COLLECT;
                case CRAFTING -> ThoughtBubble.CRAFTING;
                case DELIVERING, UNLOADING -> ThoughtBubble.DROP_OFF;
                case ON_MISSION -> ThoughtBubble.MISSION;
                case PLAYING -> ThoughtBubble.PLAYING;
                case CARRYING_THE_DEAD, BURYING -> ThoughtBubble.CARRYING;
                default -> null;
            };
            default -> null;
        };
    }

    /**
     * Uses up the settler's chance to share a story aspect on today's day: it told one, or it was hired as a visitor today. The story
     * bubble goes at the next look.
     *
     * @param level the level
     */
    public void spendStoryToday(ServerLevel level) {
        long day = moment(level.getOverworldClockTime()).day();
        settler.getPast().updateChronicle(chronicle -> chronicle.withStorySpent(day));
    }

    /**
     * @param level the level
     * @return whether the settler has a story aspect to tell now (see {@link StoryShare}): it shows the story bubble, and a talk tells one
     */
    boolean sharesStory(ServerLevel level) {
        Schedule.Moment moment = moment(level.getOverworldClockTime());
        return StoryShare.shares(settler, moment, dayTimes(moment.day()), missions.isAway());
    }

    /** The bubbles that stay on while they last: the problems now (one per kind; the first job with it gives the icon) and the story bubble. */
    private Map<ThoughtBubble, Item> problems() {
        Map<ThoughtBubble, Item> on = new EnumMap<>(ThoughtBubble.class);
        for (SettlerJob job : settler.getJobs()) {
            Job type = job.jobType();
            switch (status(job.jobBlock())) {
                case NO_TOOL -> on.putIfAbsent(ThoughtBubble.NO_TOOL,
                        ToolKind.of(job).map(kind -> kind.icon().get()).orElseGet(() -> type.bubbleIcon().getItem()));
                case NO_FOOD -> on.putIfAbsent(ThoughtBubble.NO_FOOD, SettlerThoughts.problemIcon(ThoughtBubble.NO_FOOD));
                case DROP_OFF_FULL, STORAGE_FULL -> on.putIfAbsent(ThoughtBubble.DROP_OFF_FULL,
                        SettlerThoughts.problemIcon(ThoughtBubble.DROP_OFF_FULL));
                case NO_WORK_PLACE, NO_FREE_WORK_PLACE -> on.putIfAbsent(ThoughtBubble.NO_WORK_PLACE, type.icon().getItem());
                case MISSING_INPUTS, MISSING_FUEL -> on.putIfAbsent(ThoughtBubble.MISSING_INPUTS,
                        SettlerThoughts.problemIcon(ThoughtBubble.MISSING_INPUTS));
                case BLOCKED -> on.putIfAbsent(ThoughtBubble.BLOCKED,
                        existingWorkplace(job.jobBlock()).flatMap(Workplace::statusIcon).orElse(Items.BARRIER));
                default -> {
                }
            }
            GuardOffhand.addBubble(settler, job, on);
        }
        if (meals.hungryNoFood()) {
            on.put(ThoughtBubble.HUNGRY_NO_FOOD,
                    SettlerThoughts.problemIcon(ThoughtBubble.HUNGRY_NO_FOOD));
        }
        if (SettlerHealing.isSevere(settler)) {
            on.put(ThoughtBubble.SEVERELY_INJURED, SettlerThoughts.problemIcon(ThoughtBubble.SEVERELY_INJURED));
        }
        if (settler.level() instanceof ServerLevel level && sharesStory(level)) {
            on.put(ThoughtBubble.STORY, SettlerThoughts.problemIcon(ThoughtBubble.STORY));
        }
        needs.missingIcon().ifPresent(icon -> on.put(ThoughtBubble.NEED_UNMET, icon));
        if (activeJob != null && needs.tools().view(activeJob) == ToolNeeds.View.WEAK) {
            // The tool need of the worked Job: its tool, while the need is unmet.
            ToolKind.of(activeJob).ifPresent(kind -> on.put(ThoughtBubble.NEED_UNMET, kind.icon().get()));
        }
        return on;
    }

    /**
     * The item in the hand for what the settler does: working, the job's real tool or its display item (a Craftsperson
     * carrying its result shows the result, a Deliveryman its bundle on the whole tour); eating, the food in the mouth;
     * anything else (bed, drop-off, fetching) an empty hand. Always a display copy, never an inventory item.
     */
    private ItemStack heldItem(JobStatus status) {
        if (activity == Activity.EATING) {
            return meals.eatingItem();
        }
        ItemStack drink = tavern.drinkInHand(activity);
        if (!drink.isEmpty()) {
            return drink;
        }
        Optional<ItemStack> fighting = guards.fightingHand();
        if (fighting.isPresent()) {
            return fighting.get();
        }
        SettlerJob job = activeJob;
        if (job == null) {
            return ItemStack.EMPTY;
        }
        Job type = job.jobType();
        boolean carriesResult = type.category() == JobCategory.PRODUCING
                && (activity == Activity.DELIVER || (activity == Activity.JOB && status == JobStatus.DELIVERING));
        if (carriesResult) {
            return buffer(job.jobBlock()).stacks().stream().filter(stack -> !stack.isEmpty()).findFirst()
                    .map(stack -> stack.copyWithCount(1)).orElse(ItemStack.EMPTY);
        }
        if (loop(job) == deliverymen && (activity == Activity.DELIVER || activity == Activity.JOB)) {
            return type.displayItem().map(ItemStack::new).orElse(ItemStack.EMPTY);
        }
        if (activity != Activity.JOB || status == JobStatus.FETCHING_TOOL || status == JobStatus.FETCHING_INPUTS
                || status == JobStatus.DELIVERING) {
            return ItemStack.EMPTY;
        }
        Optional<ToolKind> kind = ToolKind.of(job);
        if (kind.isPresent()) {
            return tool(job, kind.get()).map(ItemStack::copy).orElse(ItemStack.EMPTY);
        }
        if (type.category() == JobCategory.SERVICE && status != JobStatus.PLAYING && !UndertakerLoop.holdsItem(status)) {
            // A performer holds its instrument only while it plays; an Undertaker holds its bone while it carries.
            return ItemStack.EMPTY;
        }
        return type.displayItem().map(ItemStack::new).orElse(ItemStack.EMPTY);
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
        SettlerJob delivery = null;
        if (decision.afterWork()) {
            endDay(level);
            // Jobs show idle after work, except the first one with something to deliver and any with a full drop-off.
            for (SettlerJob job : workJobs(level)) {
                if (deliveryDue(job, day)) {
                    delivery = job;
                    break;
                }
                if (!status(job.jobBlock()).waitsForRoom()) {
                    setStatus(job.jobBlock(), JobStatus.IDLE);
                }
            }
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
            case DELIVER -> startDelivery(level, Objects.requireNonNull(delivery));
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
            guards.visitsDoctor(level);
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
                if (activity != walk.activity() || !walk.target().equals(target)) {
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
        for (SettlerJob job : settler.getJobs()) {
            if (loop(job) == services && !workplace(job.jobBlock()).isBlocked(level.getGameTime()) && plan(level, job, day, dayTime)) {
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
        if (school.attends(level, day)) {
            // A child holds no Job: school is its work.
            go(level, school.lesson(level));
            return;
        }
        List<SettlerJob> jobs = settler.getJobs();
        for (int i = 0; i < jobs.size(); i++) {
            SettlerJob job = jobs.get(i);
            if (workplace(job.jobBlock()).isBlocked(level.getGameTime())) {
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
        // No job can work: the Laborer fallback helps at a Resource Collection JobBlock, else the settler idles.
        if (!laborer.plan(level, day, dayTime)) {
            stop();
        }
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
                if (activity != Activity.JOB || !walk.target().equals(target)) {
                    moveTo(level, Activity.JOB, walk.target(), walk.reach());
                }
                targetReach = walk.reach();
                walk.subject().ifPresentOrElse(subject -> setStatus(jobBlock, walk.status(), subject),
                        () -> setStatus(jobBlock, walk.status()));
                yield true;
            }
            case JobStep.Deliver deliver -> startDelivery(level, job);
            case JobStep.Wait wait -> {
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

    /**
     * Sets a job's status naming what it is about ({@link #setStatus(BlockPos, JobStatus)}).
     *
     * @param jobBlock the job's JobBlock
     * @param status   the new status
     * @param subject  what the status is about
     */
    void setStatus(BlockPos jobBlock, JobStatus status, net.minecraft.network.chat.Component subject) {
        workplace(jobBlock).setStatus(status, subject);
    }

    /**
     * Sets a job's status, naming what it is about if there is a subject.
     *
     * @param jobBlock the job's JobBlock
     * @param status   the new status
     * @param subject  what the status is about, if it names something
     */
    void setStatus(BlockPos jobBlock, JobStatus status, Optional<net.minecraft.network.chat.Component> subject) {
        subject.ifPresentOrElse(found -> setStatus(jobBlock, status, found), () -> setStatus(jobBlock, status));
    }

    /**
     * @param jobBlock a JobBlock position
     * @return the Workplace of that job (created if missing)
     */
    Workplace workplace(BlockPos jobBlock) {
        return jobWorkplaces.computeIfAbsent(jobBlock, Workplace::new);
    }

    /**
     * @param jobBlock a JobBlock position
     * @return the Workplace of that job, empty if it has none (for queries that must not create one)
     */
    Optional<Workplace> existingWorkplace(BlockPos jobBlock) {
        return Optional.ofNullable(jobWorkplaces.get(jobBlock));
    }

    /**
     * @param level the level
     * @return the job of the highest priority that is not blocked now
     */
    Optional<SettlerJob> firstOpenJob(ServerLevel level) {
        return jobs().stream()
                .filter(job -> existingWorkplace(job.jobBlock()).filter(workplace -> workplace.isBlocked(level.getGameTime())).isEmpty())
                .findFirst();
    }

    /**
     * @return the settler's jobs in priority order
     */
    List<SettlerJob> jobs() {
        return settler.getJobs();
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

    /**
     * @param away whether the settler is away outside the settlement (invisible) or back
     */
    void setAway(boolean away) {
        settler.setInvisible(away);
    }

    /** Counts one tick of work of a job for hunger. */
    private void countWorkTick(SettlerJob job) {
        meals.countWorkTick(job);
    }

    /**
     * Starts delivering the buffer of a job to its drop-off (or JobBlock).
     *
     * @param level the level
     * @param job   the job
     * @return true (the settler is busy with it)
     */
    private boolean startDelivery(ServerLevel level, SettlerJob job) {
        ClerkStorage.Visit visit;
        activeJob = job;
        if (loop(job) == deliverymen) {
            // A Deliveryman unloads into its store as staff: at the block, no counter.
            visit = ClerkStorage.blockVisit(deliverymen.unloadTarget(level, job));
            setStatus(job.jobBlock(), JobStatus.UNLOADING, deliverymen.unloadName(level, job));
        } else {
            BlockPos dropOff = JobBlockSite.at(level, job.jobBlock()).map(JobBlockSite::dropOff).orElse(job.jobBlock());
            visit = reachableVisit(level, dropOff, ClerkStorage.visit(level, dropOff, DayClock.dayTime(level)));
            setStatus(job.jobBlock(), JobStatus.DELIVERING);
        }
        if (activity != Activity.DELIVER || !visit.target().equals(target)) {
            deliveryVisit = visit;
            moveTo(level, Activity.DELIVER, visit.target(), visit.reach());
        }
        return true;
    }

    /**
     * Blocks a job for a while with a status.
     *
     * @param level    the level
     * @param jobBlock the JobBlock position
     * @param status   the status explaining why
     */
    private void block(ServerLevel level, BlockPos jobBlock, JobStatus status) {
        workplace(jobBlock).block(status, level.getGameTime());
        if (activeJob != null && activeJob.jobBlock().equals(jobBlock)) {
            stop();
        }
    }

    /**
     * Blocks a job for a while with its profile's reason (status {@link JobStatus#BLOCKED}).
     *
     * @param level    the level
     * @param jobBlock the JobBlock position
     * @param reason   the reason
     */
    private void block(ServerLevel level, BlockPos jobBlock, BlockingReason reason) {
        workplace(jobBlock).block(reason, level.getGameTime());
        if (activeJob != null && activeJob.jobBlock().equals(jobBlock)) {
            stop();
        }
    }

    /** At the rest place, or at its Infirmary bed: the settler lies down there. */
    private void sleep(ServerLevel level) {
        settler.getNavigation().stop();
        activity = Activity.SLEEP;
        if (!bedRest.lieDown(level, target)) {
            resting.lieDown(level);
        }
    }

    /** Up after the night: idle with nothing to walk to. */
    private void wake() {
        resting.wake();
        activity = Activity.IDLE;
        target = null;
    }

    /**
     * @return the area to stroll in during the evening (bed / straw bed spot), if any
     */
    public Optional<BlockPos> restArea() {
        return resting.restArea();
    }

    /**
     * @return the stroll radius around the rest area
     */
    public static int restRadius() {
        return SettlerRest.REST_RADIUS;
    }

    private void stop() {
        // A job step ended outside a decision (job removed, JobBlock broken): up at once.
        endBreak();
        activity = Activity.IDLE;
        activeJob = null;
        target = null;
        settler.getNavigation().stop();
        settler.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
    }

    private void moveTo(ServerLevel level, Activity next, BlockPos pos) {
        moveTo(level, next, pos, REACH);
    }

    private void moveTo(ServerLevel level, Activity next, BlockPos pos, double reach) {
        targetReach = reach;
        stepOffBed(level);
        activity = next;
        target = pos.immutable();
        bestDistance = Double.MAX_VALUE;
        lastProgressTick = level.getGameTime();
        settler.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.6);
    }

    private void checkStuck(ServerLevel level) {
        if (activity == Activity.IDLE || target == null) {
            return;
        }
        double distance = settler.position().distanceTo(Vec3.atCenterOf(target));
        if (isAtTarget()) {
            // Being there is progress: a settler that stood at its target for long (a Clerk at its counter, a customer
            // in the queue) and is pushed away walks back instead of being teleported at once.
            bestDistance = distance;
            lastProgressTick = level.getGameTime();
            return;
        }
        if (distance < bestDistance - 1.0) {
            bestDistance = distance;
            lastProgressTick = level.getGameTime();
        } else if (level.getGameTime() - lastProgressTick > CivModConfig.antiStuckTicks() && teleportsWhenStuck()) {
            Vec3 spot = StandingSpots.standingSpot(level, target, reach());
            settler.teleportTo(spot.x, spot.y, spot.z);
            settler.getNavigation().stop();
            lastProgressTick = level.getGameTime();
        } else if (settler.getNavigation().isDone()) {
            stepOffBed(level);
            settler.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 0.6);
        }
    }

    /** @return the Undertaker loop of the settler, which also holds a carry whose job is gone (for GameTests) */
    UndertakerLoop undertakerLoop() {
        return undertakers;
    }

    /** Whether the loop of the job the settler walks for lets the shell teleport it when stuck ({@link CategoryLoop#teleportsWhenStuck}). */
    boolean teleportsWhenStuck() {
        SettlerJob job = activeJob;
        CategoryLoop loop = job == null || activity != Activity.JOB ? null : loop(job);
        return loop == null || loop.teleportsWhenStuck(job);
    }

    /** Gets down from a bed the settler stands on before it walks ({@link SettlerRest#offBedSpot}). */
    private void stepOffBed(ServerLevel level) {
        resting.offBedSpot(level).ifPresent(spot -> settler.teleportTo(spot.x, spot.y, spot.z));
    }

    private boolean isAtTarget() {
        if (target == null) {
            return false;
        }
        double reach = reach();
        Vec3 center = Vec3.atCenterOf(target);
        double dx = settler.getX() - center.x;
        double dz = settler.getZ() - center.z;
        return dx * dx + dz * dz <= reach * reach && Math.abs(settler.getY() - target.getY()) <= 3.0;
    }

    /**
     * @return the reach for the current target (a job step's walk brings its own)
     */
    private double reach() {
        return targetReach;
    }

    // ---------------------------------------------------------------- catch-up

    /**
     * @return whether missed time is waiting to be caught up
     */
    public boolean hasPendingCatchUp() {
        return window.pending();
    }

    /**
     * Sets missed time to catch up (tests).
     *
     * @param from clock at which the settler was unloaded
     * @param to   clock at which it was loaded again
     */
    public void setCatchUp(long from, long to) {
        window.set(from, to);
    }

    /**
     * @return start of the missed time (capped to the maximum number of days)
     */
    public long catchUpFrom() {
        return window.cappedFrom(CivModConfig.CATCH_UP_MAX_DAYS.get());
    }

    /**
     * @return end of the missed time
     */
    public long catchUpTo() {
        return window.to();
    }

    /**
     * @param level the level
     * @return whether the settler's settlement still exists
     */
    private boolean settlementExists(ServerLevel level) {
        return SettlementData.get(level).settlement(settler.getSettlementId()).isPresent();
    }

    /**
     * Whether all blocks the settler needs are loaded and a scan result exists. It also starts the scan of every block that
     * has none yet, so the answer changes on a later call: the caller asks again until it holds. Public for tests, which
     * call it until it holds before they run a catch-up.
     *
     * @param level the level
     * @return whether the catch-up can run (false as well when the settlement is gone)
     */
    public boolean startCatchUpScan(ServerLevel level) {
        SettlementData data = SettlementData.get(level);
        Optional<com.gilfort.civmod.settlement.Settlement> settlement = data.settlement(settler.getSettlementId());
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
        for (SettlerJob job : settler.getJobs()) {
            Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock()).filter(found -> found.settlement() == settlement.get());
            CategoryLoop loop = loop(job);
            if (site.isEmpty() || loop == null || !site.get().block().connected()) {
                continue;
            }
            if (!loop.catchUpReady(level, job, site.get(), DayClock.day(clock), DayClock.dayTime(clock))) {
                return false;
            }
        }
        // A settler without a Job helps at a block: its scan must be ready as well.
        return laborer.catchUpReady(level, DayClock.day(clock), DayClock.dayTime(clock));
    }

    /**
     * Prepares a catch-up run.
     */
    void startCatchUp() {
        counters = CatchUpCounters.start(Math.max(0, window.to() - catchUpFrom()) / (double) DayClock.DAY_TICKS);
        quiet = true;
        allLoops().forEach(CategoryLoop::startCatchUp);
        jobWorkplaces.values().forEach(workplace -> workplace.setCatchUpEnded(false));
    }

    /**
     * Ends a catch-up run and logs what happened.
     *
     * @param level the level
     */
    void finishCatchUp(ServerLevel level) {
        CivMod.LOGGER.info("Catch-up {}: {} day(s), {} item(s), {} meal(s), skills {}", settler.getName().getString(),
                String.format(java.util.Locale.ROOT, "%.1f", counters.days()), counters.items(), counters.meals(),
                settler.getSkills().snapshot());
        allLoops().forEach(loop -> loop.catchUpFinished(level));
        // Foraging that is over came back during the run (Schedule); one still going on continues live.
        window.clear();
        quiet = false;
        // Live play chooses anew.
        laborer.interrupt(level);
        jobWorkplaces.values().stream().filter(Workplace::catchUpEnded).forEach(workplace -> {
            workplace.setStatus(JobStatus.DROP_OFF_FULL);
            workplace.setCatchUpEnded(false);
        });
    }

    /**
     * The day of what happens to the settler now, which its diary dates by: the missed day while it is caught up, else today.
     *
     * @param level the level
     * @return the day of the overworld clock
     */
    public long eventDay(ServerLevel level) {
        return eventDay.of(level);
    }

    /**
     * Dates what happens to the settler with a given day, for what is worked out for it by somebody else, such as the arrival of
     * the settler that a Priest's prayer of a missed day brings.
     *
     * @param day    the day of the overworld clock on which it happens
     * @param events what happens
     */
    public void onDay(long day, Runnable events) {
        eventDay.run(day, events);
    }

    /**
     * Like {@link #onDay(long, Runnable)} for events that return a result.
     *
     * @param day    the day of the overworld clock on which it happens
     * @param events what happens
     * @param <T>    the result type
     * @return what {@code events} returns
     */
    <T> T onDayResult(long day, Supplier<T> events) {
        return eventDay.during(day, events);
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
        return eventDay.during(day, () -> simulateHourOf(level, day, hour));
    }

    private int simulateHourOf(ServerLevel level, long day, int hour) {
        long hourStart = day * DayClock.DAY_TICKS + hour * DayClock.HOUR_TICKS;
        long from = Math.max(hourStart, catchUpFrom());
        long to = Math.min(hourStart + DayClock.HOUR_TICKS, window.to());
        if (to <= from || settler.isHomeless()) {
            return 0;
        }
        // Progress is saved: a settler unloaded during the run continues later instead of repeating hours.
        window.advanceTo(to);
        if ((missions.departed() && !missions.returnInCatchUp(level, from, to)) || settler.isRemoved()) {
            // On the mission all hour (no hunger, no work), or died on it.
            return 0;
        }
        // The same daily offset as in live play; the hourly segments only approximate it (accepted).
        Schedule.DayTimes times = dayTimes(day);
        long workEndDayTime = times.workEnd();
        long workEndTick = day * DayClock.DAY_TICKS + workEndDayTime;
        // Not up before its waking time (Schedule): the day starts then. A Clerk's early start before 06:00 is not
        // simulated (hour 0 begins at 06:00; accepted).
        from = Math.max(from, day * DayClock.DAY_TICKS + times.wake());
        if (to <= from) {
            return 0;
        }
        long dayTime = from - day * DayClock.DAY_TICKS;
        long hourDayTime = dayTime;
        // A patient does no work and goes nowhere in the evening.
        bedRest.releaseIfFull(level);
        boolean abed = bedRest.keptInBed(level);
        if (abed) {
            guards.restedInCatchUp(to);
        }

        // The same need rules as live: the first hour of a day is its wake-up.
        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
        needs.step(level, day, dayTime, foodLookup::hasFood);

        // Start of the hour: back from foraging, the morning plan, a meal if hungry.
        if (decideCatchUp(level, day, dayTime) == Intent.FORAGE) {
            // Away while foraging (no hunger, no work).
            if (to <= workEndTick) {
                return 0;
            }
            // Back at the end of work (the Schedule hands out the food): the rest of the hour is an ordinary evening.
            from = workEndTick;
            dayTime = workEndDayTime;
            decideCatchUp(level, day, dayTime);
        }
        long awake = to - from;
        long work = Math.max(0, Math.min(to, workEndTick) - from);

        double share = Fatigue.expectedWorkShare();
        double factor = settler.getJobs().stream().filter(job -> !catchUpEnded(job.jobBlock()) && connected(level, job)).findFirst()
                .map(job -> job.jobType().hungerFactor()).orElse(0.0);
        meals.exhaust(level, awake, abed ? 0.0 : work * share * factor);

        // After the hour's hunger: a meal if hungry; starving stops the work.
        int rolls = 0;
        if (decideCatchUp(level, day, dayTime) == Intent.WORK && work > 0 && !abed) {
            // The blessing counts where it falls into the simulated work time.
            SimulatedSpan span = new SimulatedSpan(hourDayTime, from, from + work);
            rolls = simulateWork(level, day, work * share * CivModConfig.CATCH_UP_MULTIPLIER.get(), span);
        }
        healing.catchUpHour(level, dayTime);
        bedRest.releaseIfFull(level);
        if (to >= workEndTick) {
            endDay(level);
            // Work is over: the evening meal.
            decideCatchUp(level, day, Math.max(dayTime, workEndDayTime));
        }
        if (to >= day * DayClock.DAY_TICKS + ClerkStorage.TAVERN_SHIFT_END && !GuardDuty.holdsGuardJob(settler) && !abed) {
            // The whole Tavern evening was missed (one that is still going on is lived and counted live).
            Tavern.catchUp(level, settler, day);
            // The Bard's missed day: a flat point, nothing played.
            Stage.catchUp(level, settler, day);
        }
        return rolls;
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
    private Intent decideCatchUp(ServerLevel level, long day, long dayTime) {
        SettlerFood food = settler.getFood();
        int levelBefore = food.level();
        boolean noFood = false;
        try {
            for (int step = 0; step < CATCH_UP_DECISIONS; step++) {
                SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
                Schedule.Snapshot snapshot = snapshot(level, day, dayTime, foodLookup, SnapshotFacts.catchUp(noFood));
                Optional<Intent> body = Schedule.wakeUp(snapshot);
                if (body.isPresent()) {
                    // Only foraging settles the body in catch-up (awake, no skipped night).
                    if (body.get() == Intent.FORAGE) {
                        return Intent.FORAGE;
                    }
                    // END_FORAGING: back with the day's food, which is not a meal.
                    int beforeReturn = food.level();
                    returnFromForaging();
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
                        return ownPantry().isPresent() ? Intent.WORK : Intent.IDLE;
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
        for (SettlerJob job : settler.getJobs()) {
            if (catchUpEnded(job.jobBlock()) || remaining <= 0.0 || !connected(level, job)) {
                continue;
            }
            CategoryLoop loop = loop(job);
            if (loop == null) {
                endCatchUpJob(job.jobBlock());
                continue;
            }
            CategoryLoop.SimulatedWork simulated = loop.simulateWork(level, job, day, remaining, span);
            rolls += simulated.rolls();
            remaining = simulated.remaining();
        }
        if (remaining > 0.0) {
            // No Job of the list can use the time left: the Laborer helps, at a fraction of the speed.
            rolls += laborer.simulate(level, day, remaining, span);
        }
        return rolls;
    }

    /**
     * @return the settler's Entertainment value, the input of the work speed ({@link SettlerSpeed})
     */
    double entertainmentValue() {
        return needs.entertainment().value();
    }

    /**
     * Gives the settler a work speed boost ({@link SpeedBoost#start}).
     *
     * @param percent how much faster it works, in percent
     * @param from    the clock value at which the boost begins
     * @param end     the clock value at which it ends
     */
    public void startSpeedBoost(double percent, long from, long end) {
        speedBoost = speedBoost.start(percent, from, end);
    }

    /**
     * @return the settler's work speed boost (saved with it)
     */
    public SpeedBoost speedBoost() {
        return speedBoost;
    }

    /**
     * @param boost the boost to keep: loaded from a save
     */
    public void setSpeedBoost(SpeedBoost boost) {
        speedBoost = boost;
    }

    /**
     * @return the settler's Control (saved with it)
     */
    public Control control() {
        return control;
    }

    /**
     * @param control the Control to keep
     */
    public void setControl(Control control) {
        this.control = control;
    }

    /**
     * Ends a job for the rest of the catch-up run (it shows "Drop-off full" afterwards).
     *
     * @param jobBlock the JobBlock position
     */
    void endCatchUpJob(BlockPos jobBlock) {
        workplace(jobBlock).setCatchUpEnded(true);
    }

    private boolean catchUpEnded(BlockPos jobBlock) {
        return existingWorkplace(jobBlock).map(Workplace::catchUpEnded).orElse(false);
    }

    /**
     * Delivers output straight into the drop-off; what does not fit goes into the buffer.
     *
     * @param level  the level
     * @param site   the JobBlock site
     * @param stacks the output
     * @param dayTime the simulated day time, at which Clerk access is checked
     * @return false when the buffer is full as well (the job ends)
     */
    boolean deliverDirect(ServerLevel level, JobBlockSite site, List<ItemStack> stacks, long dayTime) {
        // No walking in catch-up; a Clerk drop-off takes into its linked storage at any time.
        Stock dropOff = ClerkStorage.dropOff(level, site.dropOff());
        JobBuffer buffer = workplace(site.pos()).buffer();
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

    // ---------------------------------------------------------------- food (carried out by SettlerMeals)

    /**
     * @return a food-related status that replaces the job status, if any
     */
    public Optional<net.minecraft.network.chat.Component> foodStatus() {
        return meals.foodStatus(activity);
    }

    /**
     * Counters further away than this are assumed reachable: a path search only ends conclusively well within the
     * follow range (32). Further away it is cut off (search range, node budget) and would make a reachable counter
     * unreachable for the whole day, leaving a Clerk giving nothing out. Loops that decide again on the way check
     * once the settler comes this close.
     */
    private static final double COUNTER_PATH_CHECK = 16.0;

    /**
     * A visit as this settler can make it: a counter it cannot walk to offers nothing of a Clerk (checked
     * with one path search when the walk starts, remembered for the day).
     *
     * @param level the level
     * @param pos   the Clerk JobBlock or container visited
     * @param visit the visit by the access rule
     * @return the visit the settler makes
     */
    ClerkStorage.Visit reachableVisit(ServerLevel level, BlockPos pos, ClerkStorage.Visit visit) {
        if (!visit.counter() || ownPantry().filter(pos::equals).isPresent()) {
            return visit;
        }
        if (counterUnreachable(level, pos)) {
            return ClerkStorage.blockVisit(pos);
        }
        // Only a searched path that ends short of the counter makes it unreachable for the day.
        if (settler.position().distanceTo(Vec3.atCenterOf(visit.target())) <= COUNTER_PATH_CHECK
                && pathEndsShort(visit.target(), visit.reach())) {
            unreachableCounters.put(pos.immutable(), DayClock.day(level));
            return ClerkStorage.blockVisit(pos);
        }
        return visit;
    }

    /**
     * One path search from the settler to a target. A path search is costly: call it once per walk, not per tick.
     *
     * @param target the target
     * @param reach  how close the settler has to come
     * @return whether a searched path ends short of the target; false when none was searched, which says nothing
     *         (vanilla searches none while the settler is in the air, e.g. a jump on its walk)
     */
    boolean pathEndsShort(BlockPos target, double reach) {
        net.minecraft.world.level.pathfinder.Path path = settler.getNavigation().createPath(target, (int) reach);
        return path != null && !path.canReach();
    }

    /**
     * @param level the level
     * @param clerk a Clerk JobBlock
     * @return whether this settler found its counter unreachable today
     */
    boolean counterUnreachable(ServerLevel level, BlockPos clerk) {
        Long day = unreachableCounters.get(clerk);
        return day != null && day == DayClock.day(level);
    }

    /**
     * @param day a day
     * @return the key of the seat this child has booked in class that day ({@link com.gilfort.civmod.entertainment.TavernSeats})
     */
    public Optional<String> schoolSeat(long day) {
        return school.bookedSeat(day);
    }

    /** The Teacher's Desk of the class this child has a seat in that day. */
    Optional<BlockPos> schoolDesk(long day) {
        return school.bookedDesk(day);
    }

    /**
     * Judges the school day of a child now, as its evening does: it counts if the child sat in class with its Teacher for at
     * least half of the Teacher's work day and misses nothing. A day is judged once.
     *
     * @param level  the level
     * @param random the random source of what a counted day gives
     * @return whether the day counts now
     */
    public boolean endSchoolDay(ServerLevel level, RandomSource random) {
        return school.endDay(level, moment(level.getOverworldClockTime()).day(), random);
    }

    /**
     * @return what to save of school
     */
    public SchoolRecord schoolRecord() {
        return school.record();
    }

    /**
     * @param saved the saved school record
     */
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
                && isAtTarget();
        return teaching ? Optional.of(effectiveLevel(job)) : Optional.empty();
    }

    /** {@link SettlerSchool#pay} */
    public void payForTeaching(ServerLevel level, BlockPos desk, long day) {
        eventDay.run(day, () -> school.pay(level, desk, day));
    }

    /**
     * @param day the day of an evening
     * @return the key of the Tavern seat this settler has booked that evening ({@link com.gilfort.civmod.entertainment.TavernSeats})
     */
    public Optional<String> tavernSeat(long day) {
        return tavern.bookedSeat(day);
    }

    /**
     * @param pantry the Pantry
     * @param day    the day of an evening
     * @return whether this settler has booked a seat at that Pantry for that evening: only such guests are paid by its Tavern
     */
    public boolean holdsTavernSeat(BlockPos pantry, long day) {
        return tavern.bookedAt(pantry, day);
    }

    /**
     * @param pantry   the Pantry whose count asks
     * @param day      the day of an evening
     * @param gameTime the game time
     * @return whether this settler sits in the Tavern of that Pantry as a guest and its record bubble of that evening is due
     */
    public boolean recordBubbleDue(BlockPos pantry, long day, long gameTime) {
        return tavern.recordDue(pantry, day, gameTime);
    }

    /**
     * The drinks of a missed Tavern evening whose condition holds (vault {@code Systems/Entertainment.md}): from the stock of the
     * Pantry, if it is loaded; the points are written.
     *
     * @param level  the level
     * @param pantry the Pantry
     * @param day    the day of the missed evening
     */
    public void drinkInCatchUp(ServerLevel level, BlockPos pantry, long day) {
        drinks.catchUp(level, pantry, day);
    }

    /**
     * Settles the record bubble of an evening: marks it (saved with the settler's Entertainment) and, if there is no music,
     * shows it. Nothing is sent while caught up.
     *
     * @param day  the day of the evening
     * @param show whether the guest misses music and the bubble shows
     */
    public void settleRecordBubble(long day, boolean show) {
        setEntertainment(entertainment().markRecord(day));
        if (show) {
            thoughts.record(!quiet);
        }
    }

    /**
     * @return the Pantry this settler works as Tavern Host, if any (a Tavern Host eats from its Pantry without queueing)
     */
    Optional<BlockPos> ownPantry() {
        return settler.getJobs().stream().filter(job -> job.jobType() == ModJobs.TAVERN_HOST.get()).map(SettlerJob::jobBlock)
                .findFirst();
    }

    /**
     * @return the end of this settler's shift if it has a counter job (Clerk or Tavern Host): it wakes early and works
     *         until the end of the shift, the later one with both jobs ({@link ClerkStorage#shiftEnd}); empty without
     */
    private OptionalLong shiftEnd() {
        return settler.getJobs().stream().map(SettlerJob::jobType).flatMapToLong(type -> ClerkStorage.shiftEnd(type).stream()).max();
    }

    /**
     * Waits at the counter of a working Clerk until it is this settler's turn and the service time is over.
     *
     * @param level the level
     * @param clerk the Clerk JobBlock
     * @return whether the settler is served now
     */
    boolean waitAtCounter(ServerLevel level, BlockPos clerk) {
        settler.getNavigation().stop();
        settler.getLookControl().setLookAt(Vec3.atCenterOf(clerk));
        return ClerkCounter.serve(level, clerk, settler.getUUID());
    }

    /**
     * Feeds the settler one item by a player: eaten if allowed, otherwise stored as provisions.
     *
     * @param level the level
     * @param item  one food item
     * @return what is left of the item (not eaten and not stored), plus any leftover container
     */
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
        if (activity != Activity.FORAGE || target == null) {
            // The walk out starts again (e.g. after loading) without ending what came before.
            BodyStep.Walk walk = meals.walkOut(level);
            moveTo(level, walk.activity(), walk.target(), walk.reach());
        }
        checkStuck(level);
        if (meals.vanishes(level, isAtTarget())) {
            settler.getNavigation().stop();
            setAway(true);
            target = null;
        }
    }

    /**
     * Back from foraging ({@link Intent#END_FORAGING}, live and catch-up): reappears where it vanished, with the day's
     * food.
     */
    private void returnFromForaging() {
        if (meals.endForaging()) {
            setAway(false);
        }
    }

    /**
     * @param level the level
     * @return a spot just outside the settlement, away from its anchor (foraging, leaving for a mission)
     */
    BlockPos outsideTarget(ServerLevel level) {
        Optional<SettlementBlock> anchor = SettlementData.get(level).settlement(settler.getSettlementId()).flatMap(s -> s.anchor());
        if (anchor.isEmpty()) {
            return settler.blockPosition();
        }
        Vec3 center = Vec3.atCenterOf(anchor.get().pos());
        Vec3 direction = settler.position().subtract(center).multiply(1.0, 0.0, 1.0);
        if (direction.lengthSqr() < 1.0) {
            double angle = level.getRandom().nextDouble() * Math.PI * 2.0;
            direction = new Vec3(Math.cos(angle), 0.0, Math.sin(angle));
        }
        direction = direction.normalize().scale(SettlementRules.joinRadius(anchor.get()) + 4.0);
        BlockPos column = BlockPos.containing(center.x + direction.x, center.y, center.z + direction.z);
        if (!level.isLoaded(column)) {
            return settler.blockPosition();
        }
        return level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
    }

    // ---------------------------------------------------------------- jobs and EXP

    /**
     * @param jobBlock a JobBlock of one of the settler's jobs
     * @return the latest scan of that job, empty before the first scan is ready (or without that job)
     */
    public Optional<ScanResult> scan(BlockPos jobBlock) {
        return existingWorkplace(jobBlock).map(Workplace::scan);
    }

    /**
     * @param jobBlock a JobBlock of one of the settler's Resource Collection jobs
     * @return the settler as the Found tab of that JobBlock sees it (best tool, effective skill level), empty without
     *         that job
     */
    public Optional<ResourceCollectionProfile.Worker> worker(BlockPos jobBlock) {
        return settler.getJobs().stream().filter(job -> job.jobBlock().equals(jobBlock)).findFirst()
                .flatMap(job -> job.jobType().profile(ResourceCollectionProfile.class).map(profile -> new ResourceCollectionProfile.Worker(
                        tool(job, ToolKind.of(profile)).map(ItemStack::copy).orElse(ItemStack.EMPTY), effectiveLevel(job))));
    }

    /**
     * A found resource of a JobBlock was included again: a job paused with "All resources excluded" or "Nothing to
     * produce" checks again at the next decision instead of after its 30 s.
     *
     * @param jobBlock the JobBlock
     */
    public void recheckExcluded(BlockPos jobBlock) {
        existingWorkplace(jobBlock).filter(workplace -> workplace.status() == JobStatus.ALL_EXCLUDED
                || workplace.status() == JobStatus.NOTHING_TO_PRODUCE).ifPresent(Workplace::unblock);
    }

    /**
     * "Try again" of the settler window (vault {@code Systems/GUI.md}): a job that waits on something ({@link
     * JobStatus#isWaiting}) forgets its block timer, the requests and patterns it skips and the wait after a fruitless
     * tool search, so the next decision checks it again.
     *
     * @param jobBlock the JobBlock of the job
     * @return whether the job waited and was cleared; false (and nothing changed) for a job with another status
     */
    public boolean tryAgain(BlockPos jobBlock) {
        if (!status(jobBlock).isWaiting()) {
            return false;
        }
        existingWorkplace(jobBlock).ifPresent(Workplace::forgetWaits);
        needs.tools().forgetSearch(jobBlock);
        doctors.forgetShortage(jobBlock);
        return true;
    }

    /**
     * @param job a job
     * @return the level of the JobBlock of that job (1 if unknown)
     */
    public int jobBlockLevel(SettlerJob job) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return SettlementRules.MIN_LEVEL;
        }
        return JobBlockSite.levelAt(level, job.jobBlock());
    }

    /**
     * @param job a job
     * @return the level the settler works at in that job (its skill, at most the JobBlock cap and what its needs allow)
     */
    public int effectiveLevel(SettlerJob job) {
        return needs.limit(job, cappedLevel(job));
    }

    /**
     * @param job a job
     * @return the level the settler's tool allows it to work at in that job: its capped level, lower while the tool need
     *         of that job is unmet (the other needs are not part of it)
     */
    public int toolLevel(SettlerJob job) {
        return needs.tools().limit(job, cappedLevel(job));
    }

    /**
     * @param job  a job
     * @param kind the kind of the job's tool
     * @return what the settler's skill in that job allows and requires of its tool ({@link ToolStaircase.Rule#NONE} for a
     *         job outside the staircase)
     */
    ToolStaircase.Rule toolRule(SettlerJob job, ToolKind kind) {
        return kind.ruleOf().apply(cappedLevel(job));
    }

    /**
     * @param job a job
     * @return the best tool on the belt that the settler's skill in that job allows, empty if the job has no profile or
     *         no such tool
     */
    public Optional<ItemStack> tool(SettlerJob job) {
        return ToolKind.of(job).flatMap(kind -> tool(job, kind));
    }

    /**
     * @param job  a job
     * @param kind the kind of the job's tool
     * @return the best tool on the belt that the settler's skill in that job allows
     */
    Optional<ItemStack> tool(SettlerJob job, ToolKind kind) {
        return kind.best(SettlerTools.belt(settler), toolRule(job, kind), () -> effectiveLevel(job));
    }

    /**
     * @param job a job
     * @return the tool band (1-5) of the settler's skill in that job if it follows the tool staircase, else 0
     */
    public int toolBand(SettlerJob job) {
        return needs.tools().band(job);
    }

    /**
     * @return the tool need rows of the Needs tab, one per tool job
     */
    public List<NeedsReport.Row> toolRows() {
        return needs.tools().rows();
    }

    /**
     * @return the tool needs of the settler's tool jobs
     */
    ToolNeeds toolNeeds() {
        return needs.tools();
    }

    /**
     * @return the tool need states to save, one per tool job
     */
    public List<ToolNeeds.Saved> toolNeedStates() {
        return needs.tools().snapshot();
    }

    /**
     * @param saved the saved tool need states
     */
    public void restoreToolNeeds(List<ToolNeeds.Saved> saved) {
        needs.tools().restore(saved);
    }

    /**
     * @param job a job
     * @return the capped target level of that job: its skill, at most the JobBlock cap
     */
    int cappedLevel(SettlerJob job) {
        return settler.getSkills().effectiveLevel(job.jobType(), SettlementRules.skillCap(jobBlockLevel(job)));
    }

    /**
     * @param job a job
     * @return whether unmet needs keep the settler below its capped target level in that job
     */
    public boolean limitedByNeeds(SettlerJob job) {
        return effectiveLevel(job) < cappedLevel(job);
    }

    /**
     * @return the settler's need tier, from its current jobs
     */
    public int needTier() {
        return needs.tier();
    }

    /**
     * @return where the settler stands on the need tiers (saved with it)
     */
    public NeedState needState() {
        return needs.state();
    }

    /**
     * @param saved the saved state
     */
    public void restoreNeeds(NeedState saved) {
        needs.restore(saved);
    }

    /**
     * @return the settler's Entertainment (saved with it)
     */
    public Entertainment entertainment() {
        return needs.entertainment();
    }

    /**
     * @param entertainment the Entertainment to keep: loaded from a save, or set by a source of Entertainment
     */
    public void setEntertainment(Entertainment entertainment) {
        needs.setEntertainment(entertainment);
    }

    /**
     * @param day the settler day of an evening
     * @return how many drinks the settler took at the Tavern that evening
     */
    int drinksOn(long day) {
        return entertainment().drinks().on(day);
    }

    /**
     * @param day the settler day of the evening: counts a drink taken at the counter
     */
    void countDrinkTaken(long day) {
        setEntertainment(entertainment().tookDrink(day));
    }

    /**
     * @param points the Entertainment the finished drink gives
     * @param day    the settler day of the evening
     */
    void countDrinkDrunk(double points, long day) {
        setEntertainment(entertainment().drankDrink(points, day));
    }

    /**
     * Adds points of Entertainment from a Service act, once per day and kind of act ({@link Entertainment#addCapped}).
     *
     * @param points the points to add
     * @param cap    the daily cap of the act's kind
     * @param day    the settler day of the act
     */
    public void entertain(double points, Entertain.Cap cap, long day) {
        setEntertainment(entertainment().addCapped(points, cap, day));
    }

    /**
     * @param level the level
     * @return how many of the needs that count for the reputation of the settlement are met now
     */
    public NeedTally needTally(ServerLevel level) {
        return needs.tally(level, moment(level.getOverworldClockTime()).day());
    }

    /**
     * @param level the level
     * @return the needs as the Needs tab shows them now
     */
    public NeedsReport needsReport(ServerLevel level) {
        Schedule.Moment moment = moment(level.getOverworldClockTime());
        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, moment.dayTime());
        return needs.report(level, moment.day(), foodLookup::hasFood);
    }

    /**
     * @param level the level
     * @return the names of the needs the Roster lists as missing now: those of the settler's tier and below, and its tool needs
     */
    public List<Component> missingNeeds(ServerLevel level) {
        Schedule.Moment moment = moment(level.getOverworldClockTime());
        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, moment.dayTime());
        return needs.missing(level, moment.day(), foodLookup::hasFood);
    }

    /**
     * @param level the level
     * @return whether a need of the settler's tier or below is unmet now, tool needs aside
     */
    public boolean missesNeed(ServerLevel level) {
        Schedule.Moment moment = moment(level.getOverworldClockTime());
        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, moment.dayTime());
        return needs.missesNeed(level, moment.day(), foodLookup::hasFood);
    }

    /**
     * @param level the level
     * @return whether the settler sleeps in its own real bed, not at the camp
     */
    public boolean sleepsInOwnBed(ServerLevel level) {
        return resting.sleepsInOwnBed(level);
    }

    /**
     * Goes to bed now, as at the start of the going-to-bed window (for tests; live the Schedule asks for it).
     *
     * @param level the level
     */
    public void goToBedNow(ServerLevel level) {
        go(level, resting.evening(level, moment(level.getOverworldClockTime()).day(), true, activity));
    }

    /**
     * Runs the need check of a decision on a given day (for tests; live it runs in every decision).
     *
     * @param level the level
     * @param day   the day
     */
    public void checkNeedsNow(ServerLevel level, long day) {
        long dayTime = moment(level.getOverworldClockTime()).dayTime();
        SettlerMeals.FoodLookup foodLookup = meals.lookup(level, dayTime);
        needs.step(level, day, dayTime, foodLookup::hasFood);
    }

    /**
     * @return the meals of this settler
     */
    SettlerMeals meals() {
        return meals;
    }

    /**
     * @return the rest of this settler
     */
    SettlerRest rest() {
        return resting;
    }

    /**
     * Grants EXP in a job, with the talent bonus of a favoured job; a level-up is shown to nearby players.
     *
     * @param level  the level
     * @param job    the job
     * @param amount the EXP
     * @param cap    the skill cap of the job's JobBlock
     */
    void gainExp(ServerLevel level, SettlerJob job, int amount, int cap) {
        Talent.Gain gain = Talent.gainExp(settler, job.jobType(), amount, cap);
        if (gain.levels() > 0 && !quiet) {
            showLevelUp(level, job, gain.confirmed());
        }
    }

    /**
     * Collects new XP from an action (vault {@code Systems/Settler XP.md}): it repairs Mending tools, the rest goes into
     * the counter. Catch-up adds the expected XP instead of rolling.
     *
     * @param level the level
     * @param gains the gains of the action
     * @param used  the tool the action used (empty: none)
     */
    void collectXp(ServerLevel level, List<XpGain> gains, ItemStack used) {
        addXp(level, SettlerTools.mend(settler, used, settler.getXp().take(gains, level.getRandom(), quiet)));
    }

    /**
     * Collects XP that repairs nothing: a mission's, no tool is used on a mission.
     *
     * @param level the level
     * @param gain  the gain
     */
    void storeXp(ServerLevel level, XpGain gain) {
        addXp(level, settler.getXp().take(List.of(gain), level.getRandom(), quiet));
    }

    private void addXp(ServerLevel level, int points) {
        if (settler.getXp().store(points) && !quiet) {
            level.sendParticles(net.minecraft.core.particles.ParticleTypes.COMPOSTER, settler.getX(), settler.getY() + 1.0, settler.getZ(),
                    XP_BURST, 0.4, 0.5, 0.4, 0.0);
        }
    }

    /**
     * Shows the thought bubble of the first favourite meal.
     *
     * @param meal the favourite meal
     */
    void showFavouriteMeal(Item meal) {
        thoughts.favouriteMeal(meal, !quiet);
    }

    /**
     * Shows a level-up to nearby players (particles, sound, message); a talent it confirms also shows its bubble.
     *
     * @param level           the level
     * @param job             the job
     * @param talentConfirmed whether this level-up confirmed the talent
     */
    void showLevelUp(ServerLevel level, SettlerJob job, boolean talentConfirmed) {
        int newLevel = settler.getSkills().get(job.jobType()).level();
        level.sendParticles(net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER, settler.getX(), settler.getY() + 2.0, settler.getZ(),
                8, 0.4, 0.3, 0.4, 0.0);
        level.playSound(null, settler.getX(), settler.getY(), settler.getZ(), net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP,
                net.minecraft.sounds.SoundSource.NEUTRAL, 0.3F, 1.2F);
        net.minecraft.network.chat.Component message = net.minecraft.network.chat.Component.translatable("civmod.settler.level_up",
                settler.getName(), job.jobType().displayName(), newLevel);
        for (net.minecraft.server.level.ServerPlayer player : level.players()) {
            if (player.distanceToSqr(settler) <= LEVEL_UP_RANGE * LEVEL_UP_RANGE) {
                player.sendOverlayMessage(message);
            }
        }
        if (talentConfirmed) {
            thoughts.talent(job, true);
        }
    }

    /**
     * Sends a chat message to the players near the settler (not during catch-up).
     *
     * @param level   the level
     * @param message the message
     * @param range   the distance
     */
    void announce(ServerLevel level, net.minecraft.network.chat.Component message, double range) {
        if (quiet) {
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
        if (activity == Activity.IDLE || target == null) {
            return;
        }
        if (!isAtTarget()) {
            return;
        }
        if (activity == Activity.GO_TO_BED) {
            sleep(level);
            return;
        }
        if (activity == Activity.FETCH_FOOD) {
            go(level, meals.atFoodPoint(level));
            return;
        }
        if (activity == Activity.TAVERN) {
            go(level, tavern.arrived(level));
            return;
        }
        if (activity == Activity.SCHOOL) {
            go(level, school.arrived(level));
            return;
        }
        if (activity == Activity.ORDER_DRINK) {
            BodyStep step = tavern.atCounter(level);
            go(level, step);
            if (step instanceof BodyStep.Walk) {
                // On the way back to the seat with the drink: it shows in the hand at once, not at the next decision.
                observe();
            }
            return;
        }
        if (activity == Activity.FORAGE) {
            return;
        }
        if (activity == Activity.PATIENT) {
            patient.waitAt(level, target);
            return;
        }
        if (activity == Activity.WAIT_FOR_FOOD) {
            // In the queue: stand and face the counter until food arrives or the wait is over (Schedule).
            settler.getNavigation().stop();
            settler.getLookControl().setLookAt(Vec3.atCenterOf(target));
            return;
        }
        if (activeJob == null) {
            return;
        }
        if (activity == Activity.DELIVER) {
            SettlerJob job = activeJob;
            if (loop(job) == deliverymen) {
                if (!deliverymen.unload(level, job)) {
                    block(level, job.jobBlock(), JobStatus.STORAGE_FULL);
                }
            } else {
                deliver(level, job);
            }
            if (status(job.jobBlock()).waitsForRoom()) {
                markFullAfterWork(level, job);
            }
            activity = Activity.IDLE;
            deliveryVisit = null;
            decide(level);
        } else if (activity == Activity.JOB) {
            SettlerJob job = activeJob;
            CategoryLoop loop = loop(job);
            if (loop != null) {
                // At the target of a job step the loop works there; the step says whether the settler stands still.
                apply(level, job, loop.tickAtTarget(level, job, target));
            }
        }
    }

    /** A delivery after work that found the drop-off full is not tried again that evening. */
    private void markFullAfterWork(ServerLevel level, SettlerJob job) {
        Schedule.Moment now = moment(level.getOverworldClockTime());
        if (now.dayTime() >= dayTimes(now.day()).workEnd()) {
            workplace(job.jobBlock()).setFullAfterWork(now.day());
        }
    }

    /**
     * Delivers the buffer of a job into its drop-off (a Clerk takes it into its linked containers at any time).
     *
     * @param job       the job (what its loop keeps stays in the buffer)
     */
    private void deliver(ServerLevel level, SettlerJob job) {
        BlockPos jobBlock = job.jobBlock();
        JobBuffer buffer = buffer(jobBlock);
        Optional<JobBlockSite> site = JobBlockSite.at(level, jobBlock);
        BlockPos dropOff = site.map(JobBlockSite::dropOff).orElse(jobBlock);
        Stock stock = ClerkStorage.dropOff(level, dropOff);
        boolean all = !stock.isEmpty() && buffer.deliver(stack -> stack.getCount() - stock.insert(stack).getCount(),
                stack -> kept(job, stack));
        if (!all) {
            block(level, jobBlock, JobStatus.DROP_OFF_FULL);
        }
        // A harvest in a drop-off: a pickup for the Deliverymen if it is full enough.
        site.ifPresent(found -> Pickups.delivered(level, found, !all && !stock.isEmpty()));
        // A delivery into a Clerk: its stock rules are checked right away.
        StockRules.check(level, dropOff, DayClock.dayTime(level));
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
            BlockPos current = target;
            if (current != null && activity != Activity.SLEEP && settler.getNavigation().isDone() && !isAtTarget()) {
                settler.getNavigation().moveTo(current.getX() + 0.5, current.getY(), current.getZ() + 0.5, 0.6);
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
