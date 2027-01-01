package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.BlockingReason;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.StockRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Work loop of the Resource Collection Job Category (vault {@code Systems/Resource Collection Jobs.md}); its contract
 * with the Job is the {@link ResourceCollectionProfile}. Per job: fetch the tool (and the inputs of its innate recipes,
 * {@link CollectionRecipes}), take the work place of the day and the scan from the
 * job's {@link Workplace}, walk there (a {@link Roaming} job walks on around it) and produce into its buffer, which the
 * shell delivers at ~80 % or at the end of the day. Production (live in a {@link WorkBatch}, catch-up per simulated hour) goes through the {@link WorkRules}; this
 * loop only adds the live effects (swing, hit sound, fishing line, level-up) and chooses where output goes.
 */
final class ResourceCollectionLoop implements CategoryLoop {

    private static final int SWING_INTERVAL = 10;

    /** The step of the loop the settler is in. */
    private enum Step { FETCH_TOOL, FETCH_POTIONS, WORK }

    private final SettlerWork shell;
    private final Settler settler;
    private final NetherTrips trips;
    private final Fatigue fatigue = new Fatigue();
    private final WorkBatch batch = new WorkBatch();

    private Step step = Step.WORK;
    private int swingTimer;
    /** Counts work ticks to the next check that the work place still stands. */
    private int placeTimer;
    /** Whether the last batch ended the job (no tool, buffer full): the fishing line stays in. */
    private boolean jobEnded;
    /** Where the settler fetches its tool (a Clerk serves at its counter). */
    private ClerkStorage.@Nullable Visit toolVisit;

    /**
     * Output of the {@link WorkRules} while the job's buffer has room; the sink takes the items of a roll (live: into
     * the buffer; catch-up: the drop-off first) and says whether more fits.
     */
    private record BufferOutput(JobBuffer buffer, Predicate<List<ItemStack>> sink) implements WorkRules.Output {

        @Override
        public boolean hasRoom() {
            return !buffer.isFull();
        }

        @Override
        public boolean accept(List<ItemStack> stacks) {
            return sink.test(stacks);
        }
    }

    /**
     * @param shell the Settler Shell driving this loop
     * @param trips the Netherminer's time behind the portal
     */
    ResourceCollectionLoop(SettlerWork shell, NetherTrips trips) {
        this.shell = shell;
        this.trips = trips;
        this.settler = shell.settler();
    }

    // ---------------------------------------------------------------- decisions

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        Workplace workplace = shell.workplace(job.jobBlock());

        if (workplace.buffer().shouldDeliver()) {
            return JobStep.DELIVER;
        }
        Optional<ResourceCollectionProfile> found = job.jobType().profile(ResourceCollectionProfile.class);
        if (found.isEmpty()) {
            return JobStep.skip();
        }
        ResourceCollectionProfile profile = found.get();
        // A trip started before the missed days are simulated would take their place.
        if (profile instanceof NetherminerProfile && (trips.departedOn(day) || !trips.fitToLeave() || shell.catchUp().pending())) {
            // One trip a day, and none hurt or hungry: what it brought is delivered, the next job gets the time.
            return shell.delivery().deliverable(job) ? JobStep.DELIVER : JobStep.skip();
        }
        Stock collect = ClerkStorage.stock(level, site.collect(), dayTime, !shell.counters().counterUnreachable(level, site.collect()));
        Optional<WorkRules.MissingTool> missing = WorkRules.missingTool(level, settler, job, profile, site, collect);
        if (missing.isPresent() && SettlerTools.takeFromBuffer(settler, workplace.buffer(), missing.get().kind(), settler.getWork().toolRule(job, ToolKind.of(profile)))) {
            // A tool the job collected itself goes straight onto the belt.
            missing = WorkRules.missingTool(level, settler, job, profile, site, collect);
        }
        if (missing.isPresent()) {
            // Delivered first: nothing else would deliver a small harvest.
            return shell.delivery().deliverable(job) ? JobStep.DELIVER : fetchTool(level, site, missing.get(), dayTime, JobStatus.FETCHING_TOOL);
        }
        BlockPos poi = placeOfDay(level, job, profile, site, workplace, day);
        if (poi == null) {
            if (workplace.noFreeWorkPlace()) {
                return JobStep.blocked(JobStatus.NO_FREE_WORK_PLACE);
            }
            return profile.blockingReason(null).map(JobStep::blocked).orElseGet(() -> JobStep.blocked(JobStatus.NO_WORK_PLACE));
        }
        workplace.ensureScan(level, job.jobType(), profile, site, poi, day, dayTime);
        Optional<BlockingReason> reason = workplace.scan() == null ? Optional.empty() : profile.blockingReason(workplace.scan());
        if (reason.isPresent()) {
            return JobStep.blocked(reason.get());
        }
        if (profile.needsResources() && workplace.noResources(profile)) {
            return JobStep.blocked(JobStatus.NO_RESOURCES);
        }
        ItemStack tool = shell.tool(job, ToolKind.of(profile)).orElse(ItemStack.EMPTY);
        Set<Item> atMax = StockRules.atMax(level, site);
        List<CollectionRecipes.Offer> offered = CollectionRecipes.offered(level, job.jobType(), profile, workplace.scan());
        Optional<JobStatus> paused = WorkRules.pause(level, job.jobType(), profile, workplace, site, tool, atMax, offered).pauseStatus();
        if (paused.isPresent()) {
            return JobStep.blocked(paused.get());
        }
        List<CollectionRecipes.Offer> allowed = CollectionRecipes.allowed(offered, site.block().excluded(job.jobType()), atMax);
        if (!CollectionRecipes.anyPossible(settler, allowed, collect)
                && lacksFood(level, job, profile, site, new Place(workplace, poi, tool, atMax))) {
            return JobStep.blocked(JobStatus.NO_FOOD);
        }
        // The inputs of the innate recipes are fetched like a tool; without them the recipes just leave the roll.
        Optional<Predicate<ItemStack>> input = CollectionRecipes.missingInput(settler, allowed, collect);
        if (input.isPresent()) {
            return fetchTool(level, site, new WorkRules.MissingTool(input.get(), true), dayTime, JobStatus.FETCHING_INPUTS);
        }
        if (profile instanceof NetherminerProfile) {
            NetherminerSupply.order(new ConsumableOrders.Worker(level, settler, job, site));
            // Read again: the order may have moved potions in.
            if (NetherminerSupply.canTake(settler, ClerkStorage.stock(level, site.collect(), dayTime,
                    !shell.counters().counterUnreachable(level, site.collect())))) {
                return walkToCollect(level, site, Step.FETCH_POTIONS, dayTime, JobStatus.FETCHING_INPUTS);
            }
        }
        step = Step.WORK;
        jobEnded = false;
        showTool(job, profile);
        return JobStep.walk(standTarget(level, profile, site, workplace, poi, day), profile.reach(), JobStatus.WORKING);
    }

    /** Where the roll happens: the facts of the decision that the food check needs. */
    private record Place(Workplace workplace, BlockPos poi, ItemStack tool, Set<Item> atMax) {
    }

    /**
     * Whether a job whose rolls cost food has none for any type it could roll. Food a type lacks is asked for at the Home
     * Clerk on the way ({@link ConsumableOrders}).
     */
    private boolean lacksFood(ServerLevel level, SettlerJob job, ResourceCollectionProfile profile, JobBlockSite site, Place place) {
        if (!(profile instanceof ConsumablesProfile fed) || place.workplace().scan() == null) {
            return false;
        }
        ResourceCollectionProfile.Context context = new ResourceCollectionProfile.Context(level, settler, place.workplace().scan(), place.poi(),
                place.tool(), site.block().excluded(job.jobType()), settler.getWork().effectiveLevel(job), place.atMax(),
                type -> place.workplace().dropped(level, profile, place.poi(), type, place.tool()), 1.0, site.level());
        CollectTools tools = CollectTools.of(level, settler, job, () -> ClerkStorage.stock(level, site.collect(), DayClock.dayTime(level), true));
        return ConsumableOrders.orderMissing(new ConsumableOrders.Worker(level, settler, job, site), fed, context, tools).stuck();
    }

    /**
     * Where the settler stands to work: the work place of the day, or for a {@link RoamingProfile} where its
     * {@link Roaming} has it now. The scan anchor and the {@link WorkRules} roll keep their own places.
     */
    private BlockPos standTarget(ServerLevel level, ResourceCollectionProfile profile, JobBlockSite site, Workplace workplace, BlockPos poi, long day) {
        Supplier<Roaming> roaming = profile instanceof RoamingProfile roamingProfile
                ? () -> roamingProfile.roaming(level, site, poi, level.getGameTime()) : () -> Roaming.standingAt(poi);
        return workplace.roamingAt(poi, day, roaming).stand();
    }

    /**
     * The work place of the day: an employee chooses one and occupies it, a Laborer helping at the block shares the one
     * its employee (or the first Laborer) chose ({@link Laborer#place}).
     */
    private @Nullable BlockPos placeOfDay(ServerLevel level, SettlerJob job, ResourceCollectionProfile profile, JobBlockSite site, Workplace workplace, long day) {
        if (profile instanceof NetherminerProfile) {
            return workplace.sharedPlaceOfDay(level, profile, site, day);
        }
        return shell.laborer().isHelper(job) ? shell.laborer().place(level, job, profile, site, workplace, day)
                : workplace.workPlaceOfDay(level, settler, profile, site, day);
    }

    private JobStep fetchTool(ServerLevel level, JobBlockSite site, WorkRules.MissingTool tool, long dayTime, JobStatus status) {
        if (!tool.inCollect()) {
            return JobStep.blocked(JobStatus.NO_TOOL);
        }
        return walkToCollect(level, site, Step.FETCH_TOOL, dayTime, status);
    }

    /** Walks to the collect inventory to take something there: the next step. */
    private JobStep walkToCollect(ServerLevel level, JobBlockSite site, Step next, long dayTime, JobStatus status) {
        ClerkStorage.Visit visit = shell.counters().reachableVisit(level, site.collect(), ClerkStorage.visit(level, site.collect(), dayTime));
        // Walking on to the same place keeps how it is reached.
        if (step != next || toolVisit == null || !toolVisit.target().equals(visit.target())) {
            step = next;
            toolVisit = visit;
        }
        return JobStep.walk(toolVisit.target(), toolVisit.reach(), status);
    }

    /** End-of-work sweep: a drop-off with anything left gets a pickup for the Deliverymen. */
    @Override
    public void dayEnded(ServerLevel level, SettlerJob job) {
        JobBlockSite.at(level, job.jobBlock()).ifPresent(site -> Pickups.sweep(level, site));
    }

    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        if (step == Step.WORK && fatigue.advance(SettlerWork.DECISION_INTERVAL, level.getRandom())) {
            return new JobStep.Pause(JobStatus.PAUSING);
        }
        return JobStep.skip();
    }

    // ---------------------------------------------------------------- per-tick work

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        return switch (step) {
            case FETCH_TOOL -> fetchToolAt(level, job);
            case FETCH_POTIONS -> fetchPotionsAt(level, job);
            case WORK -> job.jobType().profile(ResourceCollectionProfile.class)
                    .map(profile -> profile instanceof NetherminerProfile ? trips.leave(level, job, target) : workAt(level, job, profile, target))
                    .orElse(JobStep.DONE);
        };
    }

    /** One tick at the work place: what the world shows happens now, the production waits for its batch. */
    private JobStep workAt(ServerLevel level, SettlerJob job, ResourceCollectionProfile profile, BlockPos target) {
        Roaming roaming = shell.workplace(job.jobBlock()).roamingOrStanding(target);
        if (++placeTimer >= SWING_INTERVAL) {
            placeTimer = 0;
            if (!profile.isWorkPlace(level, roaming.anchor())) {
                // Broken: the next decision picks a new free work place at once; the buffer stays.
                return JobStep.DONE;
            }
        }
        if (fatigue.onBreak()) {
            return JobStep.STAY;
        }
        if (roaming.isDue(level, level.getGameTime())) {
            // The walk to the next place would start the batch over: its ticks are applied here first.
            produce(level, job, profile, roaming.rollPlace(), batch.drain());
            Optional<JobStep> moved = moveOn(level, job, profile, roaming);
            if (moved.isPresent()) {
                return moved.get();
            }
        }
        swingAt(level, profile, target);
        produce(level, job, profile, roaming.rollPlace(), batch.add(level.getGameTime()));
        if (profile instanceof FishingProfile && !jobEnded) {
            settler.cast(target);
        }
        return JobStep.WORK;
    }

    /** Asks the roaming whether the settler moves on now; if so, the step walks to the new stand target. */
    private Optional<JobStep> moveOn(ServerLevel level, SettlerJob job, ResourceCollectionProfile profile, Roaming roaming) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isEmpty()) {
            return Optional.empty();
        }
        long day = DayClock.day(level);
        RoamingContext context = new RoamingContext(level, site.get(), settler.blockPosition(), level.getGameTime(),
                pos -> OccupiedPlaces.isFreeFor(site.get().settlement(), pos, settler.getUUID(), day));
        return roaming.moveOn(context).map(stand -> JobStep.walk(stand, profile.reach(), JobStatus.WORKING));
    }

    /**
     * At the collect inventory: takes the tool and the inputs of the innate recipes (at a working Clerk's counter after
     * waiting for its turn).
     */
    private JobStep fetchToolAt(ServerLevel level, SettlerJob job) {
        Optional<ResourceCollectionProfile> profile = job.jobType().profile(ResourceCollectionProfile.class);
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (profile.isPresent() && site.isPresent()) {
            BlockPos collect = site.get().collect();
            Optional<Stock> reached = stockAt(level, collect);
            if (reached.isEmpty()) {
                return JobStep.STAY;
            }
            Stock stock = reached.get();
            boolean taken = WorkRules.refill(settler, job, profile.get(), site.get(), stock);
            if (!taken) {
                // Nothing better after all: the next search waits an hour.
                shell.toolNeeds().searched(job, level.getGameTime());
            } else {
                ToolOrders.settled(level, settler, job, ToolKind.of(profile.get()));
            }
            List<CollectionRecipes.Offer> offered = CollectionRecipes.offered(level, job.jobType(), profile.get(), shell.workplace(job.jobBlock()).scan());
            taken |= CollectionRecipes.refill(settler, CollectionRecipes.allowed(offered, site.get().block().excluded(job.jobType()),
                    StockRules.atMax(level, site.get())), stock);
            if (taken && stock.counter()) {
                ClerkCounter.handOut(level, collect, true);
            }
        }
        toolVisit = null;
        return JobStep.DONE;
    }

    private JobStep fetchPotionsAt(ServerLevel level, SettlerJob job) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isPresent()) {
            BlockPos collect = site.get().collect();
            Optional<Stock> stock = stockAt(level, collect);
            if (stock.isEmpty()) {
                return JobStep.STAY;
            }
            if (NetherminerSupply.take(settler, stock.get()) && stock.get().counter()) {
                ClerkCounter.handOut(level, collect, true);
            }
        }
        toolVisit = null;
        return JobStep.DONE;
    }

    /** What the settler standing at the collect inventory reaches there; empty while it waits at the counter for the Clerk. */
    private Optional<Stock> stockAt(ServerLevel level, BlockPos collect) {
        boolean counter = toolVisit != null && toolVisit.counter();
        if (counter && !shell.counters().waitAtCounter(level, collect)) {
            return Optional.empty();
        }
        return Optional.of(ClerkStorage.stock(level, collect, DayClock.dayTime(level), counter));
    }

    /** Shows the best tool of the job in the hand. */
    private void showTool(SettlerJob job, ResourceCollectionProfile profile) {
        shell.hold(shell.tool(job, ToolKind.of(profile)).map(ItemStack::copy).orElse(ItemStack.EMPTY));
    }

    /** The settler looks at where it stands and hits it in the rhythm of the swing. */
    private void swingAt(ServerLevel level, ResourceCollectionProfile profile, BlockPos stand) {
        settler.getLookControl().setLookAt(Vec3.atCenterOf(stand));
        if (++swingTimer >= SWING_INTERVAL && profile.swings()) {
            swingTimer = 0;
            settler.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            BlockState state = level.getBlockState(stand);
            level.playSound(null, stand, state.getSoundType().getHitSound(), net.minecraft.sounds.SoundSource.NEUTRAL, 0.5F, 1.0F);
        }
    }

    /**
     * Produces what some work ticks give.
     *
     * @param rollPlace the place the roll names ({@link Roaming#rollPlace})
     * @param ticks     the work ticks, 0 while the batch is not full
     */
    private void produce(ServerLevel level, SettlerJob job, ResourceCollectionProfile profile, BlockPos rollPlace, int ticks) {
        if (ticks == 0) {
            return;
        }
        BlockPos jobBlock = job.jobBlock();
        Optional<JobBlockSite> site = JobBlockSite.at(level, jobBlock);
        if (site.isEmpty()) {
            return;
        }
        JobBuffer buffer = shell.workplace(jobBlock).buffer();
        // A Laborer works a fraction of the tick: the rolls come slower, the rules stay the same.
        WorkRules.Result result = WorkRules.work(new WorkRules.Setup(level, settler, job, profile, site.get(), shell.workplace(jobBlock), WorkRules.ToolSupply.BELT),
                rollPlace, ticks * shell.laborer().speed(job), SimulatedSpan.LIVE, new BufferOutput(buffer, stacks -> {
                    stacks.forEach(buffer::add);
                    return !buffer.isFull();
                }));
        if (result.levelUp()) {
            shell.exp().showLevelUp(level, job, result.talentConfirmed());
        }
        // A job that ended (no tool, buffer full, no resources) is re-planned at the next decision.
        jobEnded = result.end() != WorkRules.End.NONE;
        showTool(job, profile);
    }

    @Override
    public void forget(BlockPos jobBlock) {
        trips.forget(jobBlock);
    }

    @Override
    public void restore(WorkSave.BuffersSnapshot snapshot) {
        trips.restore(snapshot.nether());
    }

    // ---------------------------------------------------------------- catch-up

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        Optional<ResourceCollectionProfile> profile = job.jobType().profile(ResourceCollectionProfile.class);
        if (profile.isEmpty()) {
            return true;
        }
        if (!level.isLoaded(site.pos()) || !level.isLoaded(site.collect()) || !level.isLoaded(site.dropOff())) {
            return false;
        }
        Workplace workplace = shell.workplace(job.jobBlock());
        if (workplace.scan() == null) {
            BlockPos poi = placeOfDay(level, job, profile.get(), site, workplace, day);
            if (poi == null) {
                return true;
            }
            workplace.ensureScan(level, job.jobType(), profile.get(), site, poi, day, dayTime);
            return false;
        }
        return true;
    }

    /** The game time of the simulated moment of catch-up (the search throttle of the tools counts in game time). */
    private long simulatedGameTime(ServerLevel level, long day, SimulatedSpan span) {
        long simulated = day * DayClock.DAY_TICKS + span.dayTime();
        return level.getGameTime() - (level.getOverworldClockTime() - simulated);
    }

    /**
     * Produces the output of some work ticks during catch-up through the {@link WorkRules}: directly into the
     * drop-off, then the buffer; missing tools are taken from the collect inventory.
     */
    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        Optional<JobBlockSite> found = JobBlockSite.at(level, job.jobBlock());
        Optional<ResourceCollectionProfile> profile = job.jobType().profile(ResourceCollectionProfile.class);
        Workplace workplace = shell.workplace(job.jobBlock());
        if (found.isPresent() && profile.isPresent() && profile.get() instanceof NetherminerProfile) {
            return simulateDeparture(new JobContext(level, job, profile.get(), found.get(), workplace), day, workTicks, span);
        }
        if (found.isPresent() && profile.isPresent() && workplace.scan() == null && shell.laborer().isHelper(job)) {
            // A Laborer takes the scan its JobBlock kept for the Job, along with the shared work place.
            placeOfDay(level, job, profile.get(), found.get(), workplace, day);
        }
        BlockPos poi = found.isEmpty() || profile.isEmpty() || workplace.scan() == null ? null
                : placeOfDay(level, job, profile.get(), found.get(), workplace, day);
        if (poi == null) {
            shell.catchUp().endJob(job.jobBlock());
            return new SimulatedWork(0, workTicks);
        }
        JobBlockSite site = found.get();
        // A Laborer works at a fraction of the speed: the same time gives fewer work ticks.
        double speed = shell.laborer().speed(job);
        WorkRules.Result result = WorkRules.work(new WorkRules.Setup(level, settler, job, profile.get(), site, workplace,
                WorkRules.ToolSupply.beltAnd(ClerkStorage.stock(level, site.collect(), span.dayTime(), true),
                        () -> ClerkCounter.handOut(level, site.collect(), false), simulatedGameTime(level, day, span))),
                poi, workTicks * speed, span, new BufferOutput(workplace.buffer(), stacks -> shell.catchUp().deliverDirect(level, site, stacks, span.dayTime())));
        if (result.end() == WorkRules.End.NONE) {
            return new SimulatedWork(result.rolls(), 0.0);
        }
        shell.catchUp().endJob(job.jobBlock());
        // The next job takes over the rest of the time.
        return new SimulatedWork(result.rolls(), result.ticksLeft() / speed);
    }

    /** One job of the settler with what its JobBlock gives it. */
    private record JobContext(ServerLevel level, SettlerJob job, ResourceCollectionProfile profile, JobBlockSite site, Workplace workplace) {
    }

    /**
     * A Netherminer in missed time leaves as live: once a day, fit, with its tool, something to bring and its potions. The
     * time left is then spent behind the portal.
     */
    private SimulatedWork simulateDeparture(JobContext context, long day, double workTicks, SimulatedSpan span) {
        ServerLevel level = context.level();
        SettlerJob job = context.job();
        JobBlockSite site = context.site();
        Workplace workplace = context.workplace();
        SimulatedWork stays = new SimulatedWork(0, workTicks);
        if (trips.departedOn(day) || !trips.fitToLeave()) {
            return stays;
        }
        BlockPos portal = workplace.scan() == null ? null : placeOfDay(level, job, context.profile(), site, workplace, day);
        if (portal != null && workplace.buffer().shouldDeliver()) {
            shell.catchUp().deliverDirect(level, site, workplace.buffer().takeAll(stack -> true), span.dayTime());
        }
        if (portal == null || workplace.buffer().shouldDeliver() || !readyTool(context, span) || pausedAtBlock(context)) {
            shell.catchUp().endJob(job.jobBlock());
            return stays;
        }
        NetherminerSupply.order(new ConsumableOrders.Worker(level, settler, job, site));
        Stock collect = ClerkStorage.stock(level, site.collect(), span.dayTime(), true);
        if (NetherminerSupply.take(settler, collect) && collect.counter()) {
            ClerkCounter.handOut(level, site.collect(), false);
        }
        return trips.catchUpLeave(level, job, new NetherTrips.Departure(portal, day, span, workTicks));
    }

    /** Takes a missing tool from the buffer or the collect inventory; whether the settler holds one then. */
    private boolean readyTool(JobContext context, SimulatedSpan span) {
        ServerLevel level = context.level();
        SettlerJob job = context.job();
        ResourceCollectionProfile profile = context.profile();
        JobBlockSite site = context.site();
        Stock collect = ClerkStorage.stock(level, site.collect(), span.dayTime(), true);
        Optional<WorkRules.MissingTool> missing = WorkRules.missingTool(level, settler, job, profile, site, collect);
        if (missing.isPresent()
                && !SettlerTools.takeFromBuffer(settler, context.workplace().buffer(), missing.get().kind(), shell.toolRule(job, ToolKind.of(profile)))
                && WorkRules.refill(settler, job, profile, site, collect) && collect.counter()) {
            ClerkCounter.handOut(level, site.collect(), false);
        }
        return shell.tool(job, ToolKind.of(profile)).isPresent();
    }

    /** Whether the job pauses for what is excluded or at its Max. */
    private boolean pausedAtBlock(JobContext context) {
        ServerLevel level = context.level();
        SettlerJob job = context.job();
        ResourceCollectionProfile profile = context.profile();
        JobBlockSite site = context.site();
        Workplace workplace = context.workplace();
        ItemStack tool = shell.tool(job, ToolKind.of(profile)).orElse(ItemStack.EMPTY);
        return WorkRules.pause(level, job.jobType(), profile, workplace, site, tool, StockRules.atMax(level, site),
                CollectionRecipes.offered(level, job.jobType(), profile, workplace.scan())) != WorkRules.End.NONE;
    }
}
