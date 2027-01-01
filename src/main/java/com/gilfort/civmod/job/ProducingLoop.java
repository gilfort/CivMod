package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.google.common.base.Suppliers;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.BlockingReason;
import com.gilfort.civmod.api.JobCraftingRecipe;
import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.api.ProducingProfile;
import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.CraftPlan;
import com.gilfort.civmod.logistics.PatternRecipes;
import com.gilfort.civmod.logistics.DeliveryTask;
import com.gilfort.civmod.logistics.InnateRecipes;
import com.gilfort.civmod.logistics.ItemCounts;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.mastery.Mastery;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.Deliveries;
import com.gilfort.civmod.settlement.Fuels;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.LibraryRestPoints;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.settlement.SubRequests;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementAchievements;
import com.gilfort.civmod.settlement.Warehouses;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Work loop of the Producing Job Category (vault {@code Systems/Producing Jobs.md}, {@code Jobs/Craftsperson.md}) for
 * every Job with a {@link ProducingProfile} (the Craftsperson is the first). A round: take the highest-priority request
 * the Job has a usable checked pattern for (up to {@value #MAX_TRIES} tries; a request it lacks inputs for is skipped for
 * 30 s), claim what it can make in one round, fetch the inputs (collect inventory first, then the posting Clerk's storage
 * under the access rule) into its buffer, work intermediates and the item at the station of each recipe type (the
 * profile's work time per recipe, its "execute recipe" hook) and deliver to the posting Clerk; what does
 * not fit goes to its own drop-off. On "Delivery: Deliveryman" the item goes into its own drop-off with a result
 * delivery for the posting Clerk ({@link Deliveries#postResult}), and it keeps working. There it also does not fetch
 * from stores itself: the inputs its collect inventory lacks are asked for as input deliveries ({@link Deliveries#postInput})
 * from its Home Clerk first, then from the other Clerks of the settlement; while Deliverymen bring them into its collect
 * inventory it works its next priority ("Waiting for inputs").
 * <p>
 * A Job whose profile has an {@link com.gilfort.civmod.api.OwnStep} runs the same round for the requests the step claims:
 * the step plans the executions and makes the item itself, the loop does everything around it ({@link OwnWork} decides how
 * many executions the stock covers).
 * <p>
 * Lowest priority, only without a request: the checked patterns set to "Always produce" take turns, each round with its
 * own amount, its output going to the Home Clerk like a request's ({@link #alwaysRound}). No claim, no reservation, no
 * error status: a pattern without inputs or at its Home Clerk's Max is skipped.
 * <p>
 * The claim is released when the settler switches job, the day ends, it leaves the JobBlock or dies; fetched inputs
 * go to its own drop-off (leaving the JobBlock: straight into it while it is loaded; death: the death path). The round
 * lives in the job's {@link Workplace}. Catch-up runs the same round without walking.
 */
public final class ProducingLoop implements CategoryLoop {

    /** Requests tried per decision. */
    static final int MAX_TRIES = 3;
    /** How long a request the producer lacks inputs for is skipped (30 s). */
    static final long SKIP_TICKS = 600L;
    /** Stations are searched within this distance of the JobBlock. */
    public static final int STATION_RADIUS = 16;
    /** ... and this many blocks up and down. */
    public static final int STATION_HEIGHT = 8;
    /** Arm swing and sound every 0.5 s. */
    private static final int SWING_INTERVAL = 10;
    /** How long a crafted item is shown in the hand. */
    private static final int HAND_TICKS = 20;

    /**
     * Result of picking a request.
     *
     * @param round  the round started, empty if none
     * @param more   whether more requests are left to try at the next decision
     * @param status  the job's status without a round ("Missing inputs", "No request"), empty with one
     * @param subject what the status names ("Missing: 1× Coal"), if anything
     */
    private record Pick(Optional<Round> round, boolean more, Optional<JobStatus> status, Optional<Component> subject) {
    }

    private final SettlerWork shell;
    private final Settler settler;
    private final Fatigue fatigue = new Fatigue();
    private final Mastery mastery;
    private final WorkBatch batch = new WorkBatch();
    /** Where the current fetch or delivery step is made. */
    private ClerkStorage.@Nullable Visit visit;
    private int swingTimer;
    private int handTimer;
    /** Claims saved before loading belong to rounds that are gone: released at the next chance. */
    private boolean releasePending;

    /**
     * @param shell the Settler Shell driving this loop
     */
    ProducingLoop(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
        this.mastery = new Mastery(settler.getRandom());
    }

    /**
     * Replaces the random source of the Mastery rolls (tests).
     *
     * @param random the source to roll with, null for the settler's own
     */
    void scriptMastery(@Nullable RandomSource random) {
        mastery.script(random);
    }

    // ---------------------------------------------------------------- decisions

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        BlockPos jobBlock = job.jobBlock();
        releaseIfRestored(level);
        Patterns.refresh(level, jobBlock, job.jobType());
        Patterns.enforceLimit(level, jobBlock, job.jobType(), settler.getUUID(), profile(job).checkLimit(shell.effectiveLevel(job)));
        Workplace workplace = shell.workplace(jobBlock);
        if (workplace.round() == null) {
            if (workplace.dropOffPending() || (workplace.buffer().shouldDeliver() && shell.delivery().deliverable(job))) {
                workplace.setDropOffPending(false);
                return JobStep.DELIVER;
            }
            BlockPos ofDay = station(level, job, site, day);
            if (ofDay == null) {
                return noStationStep(job, workplace);
            }
            Pick pick = start(level, job, site, stations(level, job, site, day, ofDay), level.getGameTime(), dayTime, false);
            if (pick.round().isEmpty()) {
                return pick.status().map(status -> status == JobStatus.BLOCKED ? JobStep.blocked(BlockingReason.of(pick.subject().orElseThrow()))
                        : JobStep.skip(status, pick.subject())).orElseGet(JobStep::skip);
            }
            workplace.setRound(pick.round().get());
        }
        Round round = Objects.requireNonNull(workplace.round());
        if (round.always() && round.phase == Round.Phase.WAIT
                && requested(level, job, site, needs(level, job, site, Patterns.usable(level, site.block(), job.jobType()), level.getGameTime(), dayTime, false).workable(),
                        specialists(level, job, site, new SpecialistPreference.Moment(day, dayTime, level.getGameTime())))) {
            // A request goes first: an always-produce round does not wait for its inputs in front of it.
            release(level, jobBlock);
            return JobStep.skip();
        }
        Optional<JobStatus> waiting = round.phase == Round.Phase.WAIT ? waitForInputs(level, site, round, dayTime, level.getGameTime())
                : Optional.empty();
        if (waiting.isPresent()) {
            // Waiting for input deliveries: the next priority works meanwhile.
            return JobStep.skip(waiting.get());
        }
        return switch (round.phase) {
            // WAIT: the inputs arrived (above), the round fetches them at the collect inventory.
            case WAIT, FETCH -> {
                BlockPos source = round.sources.getFirst();
                yield walk(shell.counters().reachableVisit(level, source, ClerkStorage.visit(level, source, dayTime)), JobStatus.FETCHING_INPUTS);
            }
            case CRAFT -> {
                BlockPos station = stepStation(level, job, site, round, day);
                if (station == null) {
                    release(level, jobBlock);
                    yield noStationStep(job, workplace);
                }
                round.chargeStations = chargeStations(level, job, site, round, station, day);
                yield walk(new ClerkStorage.Visit(station, SettlerWork.REACH, false), fatigue.onBreak() ? JobStatus.PAUSING : JobStatus.CRAFTING);
            }
            case DELIVER -> {
                BlockPos target = site.block().byDeliveryman() ? site.dropOff() : target(SettlementData.get(level), Optional.of(site), round).orElse(site.dropOff());
                yield walk(shell.counters().reachableVisit(level, target, ClerkStorage.visit(level, target, dayTime)), JobStatus.DELIVERING);
            }
        };
    }

    /** Walks to where the step is made; walking on to the same place keeps how it is reached. */
    private JobStep walk(ClerkStorage.Visit next, JobStatus status) {
        ClerkStorage.Visit current = visit;
        if (current == null || !current.target().equals(next.target())) {
            current = next;
            visit = next;
        }
        return JobStep.walk(current.target(), current.reach(), status);
    }

    /**
     * Picks the highest-priority request with a checked pattern that is not skipped, up to {@value #MAX_TRIES} tries,
     * and claims what can be made of it in one round.
     *
     * A Job burning fuel claims only what the listed fuel in its buffer and in stock covers at its stations (their
     * Remaining Heat first) and fetches that fuel with the inputs; without any, job status and request name the one
     * listed fuel ("Missing: 1× Coal"), or say "Missing: Fuel" with several or no listed fuels.
     *
     * @param stations the stations of the main recipe type worked in parallel (the station of the day first)
     * @param now      the time for skipping (live: game time, catch-up: the simulated clock)
     * @param catchUp  whether the producer reaches every Clerk's counter (catch-up)
     */
    private Pick start(ServerLevel level, SettlerJob job, JobBlockSite site, List<BlockPos> stations, long now, long dayTime, boolean catchUp) {
        BlockPos jobBlock = job.jobBlock();
        SettlementData data = SettlementData.get(level);
        Settlement settlement = site.settlement();
        Workplace workplace = shell.workplace(jobBlock);
        Map<UUID, Long> skips = workplace.skips();
        skips.values().removeIf(until -> until <= now || until - now > SKIP_TICKS);
        ProducingProfile profile = profile(job);
        List<Pattern> usable = Patterns.usable(level, site.block(), job.jobType());
        List<Request> open = Requests.claimable(settlement);
        PatternNeeds needs = needs(level, job, site, usable, now, dayTime, catchUp);
        if (supplyTools(level, job, site, needs, now)) {
            needs = needs(level, job, site, usable, now, dayTime, catchUp);
        }
        List<Pattern> checked = needs.workable();
        List<Pattern> requestable = requestable(level, checked);
        JobBuffer buffer = workplace.buffer();
        Map<ItemKey, Integer> held = buffer.counts();
        int room = Math.max(0, JobBuffer.CAPACITY - buffer.count());
        int tries = 0;
        boolean more = false;
        // A request it can make that waits out its skip still counts: "Missing inputs", not "No request".
        boolean skipped = false;
        // A request the own step claims waits for something the step may make itself (a book): its idle work still runs.
        boolean ownWaits = false;
        Optional<Request.Missing> fuelLacking = Optional.empty();
        SpecialistPreference specialists = specialists(level, job, site,
                new SpecialistPreference.Moment(catchUp ? Math.floorDiv(now, DayClock.DAY_TICKS) : DayClock.day(level), dayTime, now));
        Optional<OwnStep> own = profile.ownStep();
        Optional<OwnTurn> ownTurn = own.map(step -> new OwnTurn(level, job, site, step, held, room, now, dayTime, catchUp, stations.getFirst()));
        Optional<FuelSupply> fuel = Fuels.forJob(job.jobType(), site.block())
                .map(list -> new FuelSupply(list, new Furnaces.BurnTimes(level, stations.getFirst()), stations));
        // On "Deliveryman": every store, read once at the first try.
        Map<BlockPos, Map<ItemKey, Integer>> stores = null;
        for (Request request : open) {
            // A request the own step claims is not crafted from a pattern, whatever the library holds.
            boolean ownClaim = claimedByOwnStep(level, own, request);
            if (!ownClaim && requestable.stream().noneMatch(pattern -> request.servedByPattern(pattern.output()))
                    || specialists.holdsBack(request)) {
                continue;
            }
            if (skips.containsKey(request.id())) {
                skipped = true;
                ownWaits |= ownClaim;
                continue;
            }
            if (tries >= MAX_TRIES) {
                more = true;
                break;
            }
            tries++;
            if (!ownClaim && stores == null && site.block().byDeliveryman()) {
                stores = stores(level, site, dayTime);
            }
            ReservedFor holder = ReservedFor.request(request.id());
            // The own step reads the store of its Home Clerk only, whichever Clerk the request is for.
            Supplies supplies = (ownClaim ? ownSupplies(ownTurn.orElseThrow(), ownClerk(site, request))
                    : supplies(level, site, request.target(), stores, dayTime, catchUp)).withHeld(Holds.heldFor(settlement, holder));
            Map<ItemKey, Integer> available = supplies.available();
            if (ownClaim) {
                Optional<Round> made = ownRound(ownTurn.orElseThrow(), request, supplies);
                if (made.isPresent()) {
                    return new Pick(made, true, Optional.empty(), Optional.empty());
                }
                fuelLacking = Optional.empty();
                ownWaits = true;
                continue;
            }
            int amount = CraftPlan.most(level, profile, requestable, request.item(), request.amount(), held, available, room);
            if (amount <= 0) {
                // What the whole open request misses ("2× stone pickaxe" → "Missing: 6× Cobblestone").
                CraftPlan failed = CraftPlan.plan(level, profile, requestable, request.item(), request.amount(), held, available);
                Requests.setMissing(data, settlement, request.id(), failed.missing());
                // What it cannot make itself, it asks the settlement for; the request waits out its skip.
                SubRequests.post(level, data, settlement, request, failed.missing());
                skips.put(request.id(), now + SKIP_TICKS);
                fuelLacking = Optional.empty();
                continue;
            }
            if (fuel.isPresent()) {
                amount = fuelCovered(level, job, fuel.get(), requestable, request.item(), amount, held, available);
                if (amount <= 0) {
                    Request.Missing lacking = fuelMissing(level, job, fuel.get(), CraftPlan.plan(level, profile, requestable, request.item(), 1, held, available),
                            held, available);
                    Requests.setMissing(data, settlement, request.id(), List.of(lacking));
                    skips.put(request.id(), now + SKIP_TICKS);
                    fuelLacking = Optional.of(lacking);
                    continue;
                }
            }
            int claimed = Requests.claim(data, settlement, request.id(), settler.getUUID(), settler.getName().getString(), amount);
            if (claimed <= 0) {
                continue;
            }
            CraftPlan plan = CraftPlan.plan(level, profile, requestable, request.item(), claimed, held, available);
            // The plan uses what sub-requests made for this request; from here on it is plain stock for the fetch.
            Holds.consume(settlement, holder, plan.takes());
            return new Pick(Optional.of(round(level, job, site, Optional.of(request.id()), plan, fuel, supplies)), true, Optional.empty(), Optional.empty());
        }
        if (tries > 0) {
            workplace.setMissingFuel(fuelLacking);
        }
        if (tries == 0 && !skipped) {
            Optional<Round> always = alwaysRound(level, job, site, checked, fuel, now, dayTime, catchUp);
            if (always.isPresent()) {
                return new Pick(always, more, Optional.empty(), Optional.empty());
            }
            Optional<Pick> idle = ownTurn.flatMap(this::ownIdle);
            if (idle.isPresent()) {
                return idle.get();
            }
            // A request only a recipe without its tool or station serves names that need ("Needs Shears").
            Optional<Component> blocked = needs.blockedBy(open);
            return new Pick(Optional.empty(), more, Optional.of(blocked.isPresent() ? JobStatus.BLOCKED : JobStatus.NO_REQUEST), blocked);
        }
        if (ownWaits) {
            Optional<Pick> idle = ownTurn.flatMap(this::ownIdle);
            if (idle.isPresent() && idle.get().round().isPresent()) {
                return idle.get();
            }
        }
        workplace.setMissingItem(firstStalledItem(settlement, skips.keySet()));
        Optional<Request.Missing> missingFuel = workplace.missingFuel();
        return new Pick(Optional.empty(), more, Optional.of(missingFuel.isPresent() ? JobStatus.MISSING_FUEL : JobStatus.MISSING_INPUTS),
                missingFuel.filter(missing -> !missing.anyFuel()).map(Request.Missing::text));
    }

    /** The first missing item of the first request by priority that waits out its skip with something missing. */
    private static Optional<Item> firstStalledItem(Settlement settlement, Set<UUID> skipped) {
        return firstItem(Requests.claimable(settlement).stream().filter(request -> skipped.contains(request.id()))
                .flatMap(request -> request.missing().stream()));
    }

    /** The item of the first entry that names one ({@link Request.Missing#ANY_FUEL} names none). */
    private static Optional<Item> firstItem(Stream<Request.Missing> missing) {
        return missing.filter(entry -> !entry.anyFuel()).map(entry -> entry.item().item()).findFirst();
    }

    @Override
    public Optional<Item> missingItem(SettlerJob job) {
        return shell.workplaces().existing(job.jobBlock()).flatMap(Workplace::missingItem);
    }

    /**
     * The round of the Job's own step for a request it claims: the claim covers the executions the inputs and the buffer
     * allow. Without any, the request shows what is missing, asks the settlement for it with sub-requests and is skipped
     * a while, like a pattern's.
     *
     * @return the round, empty if none was started
     */
    private Optional<Round> ownRound(OwnTurn turn, Request request, Supplies supplies) {
        SettlementData data = SettlementData.get(turn.level());
        Settlement settlement = turn.site().settlement();
        Workplace workplace = shell.workplace(turn.job().jobBlock());
        OwnStep.Plan plan = turn.step().plan(ownContext(turn), request, reachable(turn.held(), supplies.available()));
        OwnWork.Cover cover = OwnWork.cover(plan, request.amount(), turn.held(), supplies.available(), turn.room());
        if (cover.executions() <= 0) {
            Requests.setMissing(data, settlement, request.id(), cover.missing());
            SubRequests.post(turn.level(), data, settlement, request, cover.missing(), ownClerk(turn.site(), request));
            workplace.skips().put(request.id(), turn.now() + SKIP_TICKS);
            return Optional.empty();
        }
        int claimed = Requests.claim(data, settlement, request.id(), settler.getUUID(), settler.getName().getString(), cover.executions());
        if (claimed <= 0) {
            return Optional.empty();
        }
        OwnWork.Cover claim = OwnWork.cover(plan, claimed, turn.held(), supplies.available(), turn.room());
        // What sub-requests made for this request is plain stock for the fetch from here on.
        Holds.consume(settlement, ReservedFor.request(request.id()), claim.takes());
        return Optional.of(ownRound(turn, Optional.of(request), plan, claim, supplies));
    }

    /**
     * The step's work without a request, taken up like an always-produce round: when its inputs are not in stock the status
     * is "Missing inputs" naming the first one, and the Home Clerk is asked for what a producer can make of it (a request without
     * a parent). A round that failed lately passes its turn, and with inputs missing the step is asked again only after {@link #SKIP_TICKS}.
     *
     * @return the round or the status, empty if the step has nothing to make
     */
    private Optional<Pick> ownIdle(OwnTurn turn) {
        Workplace workplace = shell.workplace(turn.job().jobBlock());
        Map<Integer, Long> skips = workplace.alwaysSkips();
        skips.values().removeIf(until -> until <= turn.now() || until - turn.now() > SKIP_TICKS);
        if (skips.containsKey(OwnWork.IDLE_SLOT)) {
            return Optional.empty();
        }
        if (skips.containsKey(OwnWork.MISSING_SLOT)) {
            // The inputs were missing a moment ago: the step is not asked again before the skip ends.
            workplace.setMissingItem(workplace.missingOwnItem());
            return Optional.of(new Pick(Optional.empty(), false, Optional.of(JobStatus.MISSING_INPUTS), Optional.empty()));
        }
        Supplies supplies = ownSupplies(turn, homeClerk(turn.site()));
        Optional<OwnStep.Plan> idle = turn.step().idle(ownContext(turn), reachable(turn.held(), supplies.available()));
        if (idle.isEmpty()) {
            return Optional.empty();
        }
        OwnStep.Plan plan = idle.get();
        OwnWork.Cover cover = OwnWork.cover(plan, plan.executions(), turn.held(), supplies.available(), turn.room());
        if (cover.executions() > 0) {
            return Optional.of(new Pick(Optional.of(ownRound(turn, Optional.empty(), plan, cover, supplies)), false, Optional.empty(), Optional.empty()));
        }
        if (cover.missing().isEmpty()) {
            return Optional.empty();
        }
        skips.put(OwnWork.MISSING_SLOT, turn.now() + SKIP_TICKS);
        workplace.setMissingOwnItem(firstItem(cover.missing().stream()));
        // What it cannot make itself, it asks the settlement for, like a request's inputs.
        homeClerk(turn.site()).ifPresent(clerk -> SubRequests.postForOwnWork(turn.level(), SettlementData.get(turn.level()), turn.site().settlement(), clerk,
                cover.missing()));
        return Optional.of(new Pick(Optional.empty(), false, Optional.of(JobStatus.MISSING_INPUTS), Optional.of(cover.missing().getFirst().text())));
    }

    /**
     * What a turn of the Job's own step works with.
     *
     * @param level    the level
     * @param job      the settler's job
     * @param site     the JobBlock and its settlement
     * @param step     the Job's own step
     * @param held     what the buffer holds
     * @param room     how many items the buffer can still take
     * @param now      the time for skipping (live: game time, catch-up: the simulated clock)
     * @param dayTime  the day time for reading the stores
     * @param catchUp  whether this is catch-up
     * @param station  the station of the day
     */
    private record OwnTurn(ServerLevel level, SettlerJob job, JobBlockSite site, OwnStep step, Map<ItemKey, Integer> held, int room, long now,
            long dayTime, boolean catchUp, BlockPos station) {
    }

    /**
     * @param request the claimed request, empty for the step's work without one
     * @return the round the plan makes, fetching what the cover takes
     */
    private Round ownRound(OwnTurn turn, Optional<Request> request, OwnStep.Plan plan, OwnWork.Cover cover, Supplies supplies) {
        Fetching fetching = fetching(turn.level(), turn.job(), turn.site(), request.map(Request::id), cover.takes(), supplies);
        return new Round(request.map(Request::id), request.map(Request::item).orElse(ItemKey.EMPTY), plan.withExecutions(cover.executions()), cover.takes(),
                fetching.sources(), fetching.inputs());
    }

    /**
     * What the own step reads: the store of one Clerk, also on "Deliveryman" (spec #503: the Enchanter takes plain pieces, books
     * and XP items from its Home Clerk store only).
     *
     * @param clerk the Clerk whose store the step reads
     */
    private Supplies ownSupplies(OwnTurn turn, Optional<BlockPos> clerk) {
        Map<BlockPos, Map<ItemKey, Integer>> stores = turn.site().block().byDeliveryman()
                ? stores(turn.level(), turn.site(), turn.dayTime(), pos -> clerk.filter(pos::equals).isPresent()) : null;
        return supplies(turn.level(), turn.site(), clerk, stores, turn.dayTime(), turn.catchUp());
    }

    /** The Clerk the own step reads and asks for its inputs at: the JobBlock's Home Clerk, the request's own Clerk without one. */
    private static Optional<BlockPos> ownClerk(JobBlockSite site, Request request) {
        return homeClerk(site).or(request::target);
    }

    private OwnStep.Context ownContext(OwnTurn turn) {
        return ownContext(turn.level(), turn.job(), turn.catchUp(), turn.station());
    }

    private OwnStep.Context ownContext(ServerLevel level, SettlerJob job, boolean catchUp, BlockPos station) {
        return new OwnStep.Context(level, shell.effectiveLevel(job), settler.getRandom(), catchUp, job.jobBlock(), station);
    }

    /** What the settler can reach: its buffer and the stock. */
    private static Map<ItemKey, Integer> reachable(Map<ItemKey, Integer> held, Map<ItemKey, Integer> stock) {
        Map<ItemKey, Integer> have = new HashMap<>(held);
        ItemCounts.addAll(have, stock);
        return have;
    }

    /**
     * What a round can draw on.
     *
     * @param collect   the collect inventory, without results waiting for a Deliveryman
     * @param clerk     the Clerk to fetch from itself, empty on "Deliveryman"
     * @param stores    on "Deliveryman": what the settlement's Clerks hold, else null
     * @param available everything together
     */
    private record Supplies(Map<ItemKey, Integer> collect, Optional<BlockPos> clerk, @Nullable Map<BlockPos, Map<ItemKey, Integer>> stores,
            Map<ItemKey, Integer> available) {

        /**
         * @param held what is held for the request being planned, by Clerk: it counts as stock where the round can fetch it
         * @return these supplies with it added
         */
        Supplies withHeld(Map<BlockPos, Map<ItemKey, Integer>> held) {
            if (held.isEmpty()) {
                return this;
            }
            Map<ItemKey, Integer> all = new HashMap<>(available);
            Map<BlockPos, Map<ItemKey, Integer>> allStores = stores == null ? null : new LinkedHashMap<>(stores);
            held.forEach((clerk, items) -> {
                if (allStores != null && allStores.containsKey(clerk)) {
                    Map<ItemKey, Integer> merged = new HashMap<>(allStores.get(clerk));
                    ItemCounts.addAll(merged, items);
                    allStores.put(clerk, merged);
                    ItemCounts.addAll(all, items);
                } else if (clerk().filter(clerk::equals).isPresent()) {
                    ItemCounts.addAll(all, items);
                }
            });
            return new Supplies(collect, clerk, allStores, all);
        }
    }

    /**
     * @param target the Clerk the round's item goes to
     * @param stores on "Deliveryman": what the settlement's Clerks hold, else null
     */
    private Supplies supplies(ServerLevel level, JobBlockSite site, Optional<BlockPos> target, @Nullable Map<BlockPos, Map<ItemKey, Integer>> stores,
            long dayTime, boolean catchUp) {
        Map<ItemKey, Integer> collect = new HashMap<>(stock(level, site.collect(), dayTime, catchUp).counts());
        // Results waiting there for a Deliveryman (drop-off = collect inventory) are no inputs.
        Deliveries.waitingAt(site.settlement(), site.collect()).forEach((item, count) -> collect.computeIfPresent(item,
                (key, there) -> there > count ? there - count : null));
        Optional<BlockPos> clerk = stores != null ? Optional.empty() : target.filter(found -> !found.equals(site.collect()));
        Map<ItemKey, Integer> available = new HashMap<>(collect);
        clerk.ifPresent(found -> ItemCounts.addAll(available, stock(level, found, dayTime, catchUp).counts()));
        if (stores != null) {
            stores.values().forEach(counts -> ItemCounts.addAll(available, counts));
        }
        return new Supplies(collect, clerk, stores, available);
    }

    /**
     * A new round making a plan: what it takes (fuel included) and from where; on "Deliveryman" the input deliveries are
     * posted, reserving nothing for an always-produce round.
     *
     * @param request the claimed request, empty for an always-produce pattern
     */
    private Round round(ServerLevel level, SettlerJob job, JobBlockSite site, Optional<UUID> request, CraftPlan plan, Optional<FuelSupply> fuel,
            Supplies supplies) {
        Workplace workplace = shell.workplace(job.jobBlock());
        Map<ItemKey, Integer> takes = new LinkedHashMap<>(plan.takes());
        fuel.ifPresent(supply -> fuelNeed(level, job, supply, plan, workplace.buffer().counts(), supplies.available()).takes()
                .forEach((item, count) -> ItemCounts.add(takes, item, count)));
        workplace.setMissingFuel(Optional.empty());
        Fetching fetching = fetching(level, job, site, request, takes, supplies);
        List<BlockPos> sources = fetching.sources();
        List<UUID> inputs = fetching.inputs();
        // Tools of innate recipes not on the belt are fetched at the collect inventory first.
        List<Ingredient> tools = plan.steps().stream().map(step -> InnateRecipes.tool(level, step.pattern()))
                .flatMap(Optional::stream).filter(tool -> SettlerTools.best(settler, tool).isEmpty()).distinct().toList();
        if (!tools.isEmpty() && !sources.contains(site.collect())) {
            sources = new ArrayList<>(sources);
            sources.addFirst(site.collect());
        }
        return new Round(request, plan.item(), plan, takes, sources, inputs, tools);
    }

    /**
     * Where a round fetches its inputs.
     *
     * @param sources the places to fetch from, in order (empty: everything is held already)
     * @param inputs  the input deliveries bringing the inputs to the collect inventory first (empty: none)
     */
    private record Fetching(List<BlockPos> sources, List<UUID> inputs) {
    }

    /**
     * Where the inputs of a round come from: the collect inventory first, then the Clerk; on "Deliveryman" input deliveries
     * from the stores, which are posted here, reserving nothing for an always-produce round.
     *
     * @param takes the inputs (and fuel) to fetch, by item
     */
    private Fetching fetching(ServerLevel level, SettlerJob job, JobBlockSite site, Optional<UUID> request, Map<ItemKey, Integer> takes, Supplies supplies) {
        List<BlockPos> sources = new ArrayList<>();
        Map<ItemKey, Integer> rest = new HashMap<>(takes);
        if (!allot(rest, supplies.collect()).isEmpty()) {
            sources.add(site.collect());
        }
        if (!rest.isEmpty() && supplies.clerk().isPresent()) {
            sources.add(supplies.clerk().get());
        }
        List<UUID> inputs = new ArrayList<>();
        if (supplies.stores() != null) {
            SettlementData data = SettlementData.get(level);
            for (Map.Entry<BlockPos, Map<ItemKey, Integer>> store : supplies.stores().entrySet()) {
                Map<ItemKey, Integer> items = allot(rest, store.getValue());
                if (!items.isEmpty()) {
                    // Game time in catch-up too: Deliverymen rank tasks by how long they waited in game time.
                    inputs.add(Deliveries.postInput(data, site.settlement(), store.getKey(), job.jobBlock(), site.collect(), items, request.isPresent(),
                            level.getGameTime()));
                }
            }
            if (!inputs.isEmpty()) {
                // Everything is taken at the collect inventory once the input deliveries arrived.
                sources = List.of(site.collect());
            }
        }
        return new Fetching(sources, inputs);
    }

    /**
     * The next always-produce round (vault {@code Systems/Producing Jobs.md}): the checked patterns set to "Always
     * produce" take turns, starting after the one worked last; a turn makes up to {@link Pattern#atOnce()} crafts of what
     * the materials, the buffer and the fuel allow. A pattern whose output is at its Home Clerk's Max, without inputs or
     * skipped after a failed round passes its turn (the Max rule does not apply to a recipe with {@code drops}: the
     * pattern's item is only one of its finds). A recipe with {@code drops} runs only here, never for a request.
     *
     * @param checked the patterns the settler can work now
     * @param now     the time for skipping (live: game time, catch-up: the simulated clock)
     * @param catchUp whether the producer reaches every Clerk's counter (catch-up)
     * @return the round, empty if no pattern can be worked
     */
    private Optional<Round> alwaysRound(ServerLevel level, SettlerJob job, JobBlockSite site, List<Pattern> checked, Optional<FuelSupply> fuel, long now,
            long dayTime, boolean catchUp) {
        List<Pattern> always = checked.stream().filter(Pattern::always).toList();
        if (always.isEmpty()) {
            return Optional.empty();
        }
        Workplace workplace = shell.workplace(job.jobBlock());
        Map<Integer, Long> skips = workplace.alwaysSkips();
        skips.values().removeIf(until -> until <= now || until - now > SKIP_TICKS);
        Set<ItemKey> atMax = StockRules.atMaxWithDeliveries(level, site);
        int last = workplace.alwaysSlot();
        List<Pattern> turns = new ArrayList<>(always.stream().filter(pattern -> pattern.slot() > last).toList());
        turns.addAll(always.stream().filter(pattern -> pattern.slot() <= last).toList());
        // A drops pattern ignores Max: its icon item is only one of many things it can find.
        turns.removeIf(pattern -> skips.containsKey(pattern.slot()) || (atMax.contains(pattern.output()) && !drawsAtRandom(level, pattern)));
        if (turns.isEmpty()) {
            return Optional.empty();
        }
        List<Pattern> requestable = requestable(level, checked);
        JobBuffer buffer = workplace.buffer();
        Map<ItemKey, Integer> held = buffer.counts();
        int room = Math.max(0, JobBuffer.CAPACITY - buffer.count());
        ProducingProfile profile = profile(job);
        Supplies supplies = supplies(level, site, homeClerk(site), site.block().byDeliveryman() ? stores(level, site, dayTime) : null, dayTime, catchUp);
        for (Pattern pattern : turns) {
            // CraftPlan takes the first pattern of an item: this one, if another makes the same output.
            List<Pattern> preferred = new ArrayList<>(requestable);
            preferred.remove(pattern);
            preferred.addFirst(pattern);
            ItemKey item = pattern.output();
            int amount = CraftPlan.most(level, profile, preferred, item, pattern.atOnce() * pattern.count(), held, supplies.available(), room);
            if (amount > 0 && fuel.isPresent()) {
                amount = fuelCovered(level, job, fuel.get(), preferred, item, amount, held, supplies.available());
            }
            if (amount > 0) {
                workplace.setAlwaysSlot(pattern.slot());
                CraftPlan plan = CraftPlan.plan(level, profile, preferred, item, amount, held, supplies.available());
                return Optional.of(round(level, job, site, Optional.empty(), plan, fuel, supplies));
            }
        }
        return Optional.empty();
    }

    /** Who is picking at this JobBlock, to leave requests to free specialists. */
    private SpecialistPreference specialists(ServerLevel level, SettlerJob job, JobBlockSite site, SpecialistPreference.Moment moment) {
        double factor = shell.workplace(job.jobBlock()).jobFactor(level, job.jobType());
        return new SpecialistPreference(level, site.settlement(), new SpecialistPreference.Picker(settler, factor, moment));
    }

    /**
     * The job factor of the day of this settler at the JobBlock, choosing the station of the day if it has none yet (the
     * next decision would choose the same one).
     *
     * @return the factor, empty without a station to work at
     */
    OptionalDouble jobFactorOfDay(ServerLevel level, SettlerJob job, JobBlockSite site, long day) {
        return station(level, job, site, day) == null ? OptionalDouble.empty()
                : OptionalDouble.of(shell.workplace(job.jobBlock()).jobFactor(level, job.jobType()));
    }

    /**
     * Whether a request one of the patterns the settler can work now makes, or the Job's own step claims, is open and not
     * left to a specialist.
     */
    private static boolean requested(ServerLevel level, SettlerJob job, JobBlockSite site, List<Pattern> patterns,
            SpecialistPreference specialists) {
        List<Pattern> requestable = requestable(level, patterns);
        Optional<OwnStep> own = profile(job).ownStep();
        return Requests.claimable(site.settlement()).stream().anyMatch(request -> (claimedByOwnStep(level, own, request)
                || requestable.stream().anyMatch(pattern -> request.servedByPattern(pattern.output()))) && !specialists.holdsBack(request));
    }

    private static boolean claimedByOwnStep(ServerLevel level, Optional<OwnStep> own, Request request) {
        return own.filter(step -> step.claims(level, request)).isPresent();
    }

    /**
     * The patterns that can serve a request: not those of a recipe with {@code drops}, whose result is not known
     * beforehand. They run only as "Always produce" patterns.
     */
    static List<Pattern> requestable(ServerLevel level, List<Pattern> patterns) {
        return patterns.stream().filter(pattern -> !drawsAtRandom(level, pattern)).toList();
    }

    /** Whether the pattern follows an innate recipe with {@code drops}: what it makes is not known beforehand. */
    private static boolean drawsAtRandom(ServerLevel level, Pattern pattern) {
        return InnateRecipes.drops(level, pattern).isPresent();
    }

    /** The JobBlock's Home Clerk, if it still is one. */
    private static Optional<BlockPos> homeClerk(JobBlockSite site) {
        return site.block().homeClerk().filter(pos -> site.settlement().block(pos).filter(ClerkStorage::isClerk).isPresent());
    }

    /**
     * The usable checked patterns split by what the settler can work now: innate recipes whose tool is neither on the
     * belt nor in the collect inventory, or whose own station stands nowhere near the JobBlock, are left out (vault
     * {@code Systems/Producing Jobs.md}) and marked in the Patterns tab ("Needs Shears"), the tool before the station; the
     * Job keeps its other recipes.
     */
    private PatternNeeds needs(ServerLevel level, SettlerJob job, JobBlockSite site, List<Pattern> usable, long now, long dayTime, boolean catchUp) {
        Map<ResourceKey<Recipe<?>>, Component> marks = new HashMap<>();
        List<Pattern> kept = new ArrayList<>();
        List<PatternNeeds.Unworkable> left = new ArrayList<>();
        Set<Ingredient> atHand = new HashSet<>();
        // Read once, and only when a tool is not on the belt.
        Supplier<Stock> collect = Suppliers.memoize(() -> stock(level, site.collect(), dayTime, catchUp));
        Workplace workplace = shell.workplace(site.pos());
        for (Pattern pattern : usable) {
            Optional<JobCraftingRecipe> innate = InnateRecipes.recipe(level, pattern);
            Optional<Ingredient> missingTool = innate.flatMap(recipe -> missingTool(recipe, collect, atHand));
            Optional<Component> need = missingTool.map(InnateRecipes::needsTool).or(() -> innate.flatMap(JobCraftingRecipe::station)
                    .filter(station -> !workplace.recipeStationNear(station, now, () -> !stationsAround(level, site, station).isEmpty()))
                    .map(InnateRecipes::needsStation));
            Optional<ResourceKey<Recipe<?>>> id = pattern.recipe();
            if (need.isPresent() && id.isPresent()) {
                marks.put(id.get(), need.get());
                left.add(new PatternNeeds.Unworkable(pattern, need.get(), missingTool, !drawsAtRandom(level, pattern)));
            } else {
                kept.add(pattern);
            }
        }
        Patterns.setNeeds(level, site.pos(), job.jobType(), marks);
        return new PatternNeeds(kept, left, atHand);
    }

    /**
     * @param recipe  an innate recipe
     * @param collect the collect inventory
     * @param atHand  collects the tools on the belt or in the collect inventory
     * @return the recipe's tool when the settler has none of it at hand
     */
    private Optional<Ingredient> missingTool(JobCraftingRecipe recipe, Supplier<Stock> collect, Set<Ingredient> atHand) {
        Optional<Ingredient> tool = recipe.tool();
        if (tool.isEmpty()) {
            return Optional.empty();
        }
        if (SettlerTools.best(settler, tool.get()).isPresent() || SettlerTools.find(collect.get(), tool.get()).isPresent()) {
            atHand.add(tool.get());
            return Optional.empty();
        }
        return tool;
    }

    /**
     * The tool supply of innate recipes (vault {@code Systems/Producing Jobs.md}): a missing tool somebody wants
     * ({@link PatternNeeds#wantedTools}) is taken from the Home Clerk's store or ordered there
     * ({@link ToolOrders#supplyRecipeTool}); a tool at hand ends the settler's request for it. Each tool is looked at once
     * per in-game hour and at once when it goes from missing to at hand or back ({@link Workplace#toolCheckDue}), live and
     * in catch-up alike.
     *
     * @return whether a tool reached the collect inventory: the patterns are sorted anew
     */
    private boolean supplyTools(ServerLevel level, SettlerJob job, JobBlockSite site, PatternNeeds needs, long now) {
        Workplace workplace = shell.workplace(site.pos());
        for (Ingredient tool : needs.toolsAtHand()) {
            if (workplace.toolCheckDue(tool, false, now)) {
                ToolOrders.recipeToolAtHand(level, settler.getUUID(), tool);
            }
        }
        if (needs.unworkable().isEmpty()) {
            return false;
        }
        boolean arrived = false;
        for (Ingredient tool : needs.wantedTools(Requests.claimable(site.settlement()))) {
            if (workplace.toolCheckDue(tool, true, now)) {
                arrived |= ToolOrders.supplyRecipeTool(level, settler, job, site, tool);
            }
        }
        return arrived;
    }

    /**
     * The fuel a Job burns at the stations of a round being planned.
     *
     * @param fuels     the fuel list in priority order
     * @param burnTimes their burn times, computed once for the planning
     * @param stations  the stations of the main recipe type worked in parallel (the station of the day first)
     */
    private record FuelSupply(List<Item> fuels, Furnaces.BurnTimes burnTimes, List<BlockPos> stations) {
    }

    /** The fuel a plan needs: what to fetch by item, and how many of the first listed fuel are missing. */
    private record FuelNeed(Map<ItemKey, Integer> takes, int missing) {
    }

    /**
     * What a request lacks of fuel when not even one item is covered: the one listed fuel by count ("Missing: 1×
     * Coal"), else fuel of any kind ("Missing: Fuel": any of several will do, or none is listed).
     */
    private Request.Missing fuelMissing(ServerLevel level, SettlerJob job, FuelSupply fuel, CraftPlan one, Map<ItemKey, Integer> held,
            Map<ItemKey, Integer> available) {
        if (fuel.fuels().size() != 1 || fuel.burnTimes().of(fuel.fuels().getFirst()) <= 0) {
            return Request.Missing.ANY_FUEL;
        }
        return new Request.Missing(ItemKey.of(fuel.fuels().getFirst()), Math.clamp(fuelNeed(level, job, fuel, one, held, available).missing(), 1, 64));
    }

    /**
     * The largest part of an amount whose heat the listed fuel covers (buffer and stock, the stations' Remaining Heat
     * first).
     *
     * @return the amount to claim, 0 if not even one item is covered
     */
    private int fuelCovered(ServerLevel level, SettlerJob job, FuelSupply fuel, List<Pattern> checked, ItemKey item, int amount,
            Map<ItemKey, Integer> held, Map<ItemKey, Integer> available) {
        ProducingProfile profile = profile(job);
        int low = 0;
        int high = amount;
        while (low < high) {
            int middle = (low + high + 1) / 2;
            CraftPlan plan = CraftPlan.plan(level, profile, checked, item, middle, held, available);
            if (fuelNeed(level, job, fuel, plan, held, available).missing() == 0) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    /**
     * Simulates the heat of a plan the way its charges pay it ({@link #startCharges}): the executions of a step of the
     * main recipe type go round the stations in order, other steps run at the first; a station short of heat burns the
     * next fuel unit, the listed fuels in priority order (the buffer's units of a fuel before the stock's).
     */
    private FuelNeed fuelNeed(ServerLevel level, SettlerJob job, FuelSupply supply, CraftPlan plan, Map<ItemKey, Integer> held,
            Map<ItemKey, Integer> available) {
        List<Item> fuels = supply.fuels();
        int[] heat = supply.stations().stream().mapToInt(pos -> Furnaces.heat(level, pos)).toArray();
        Map<Item, Integer> inBuffer = new HashMap<>();
        Map<Item, Integer> inStock = new HashMap<>();
        Map<Item, Integer> burn = new HashMap<>();
        for (Item fuel : fuels) {
            int burnTime = supply.burnTimes().of(fuel);
            burn.put(fuel, burnTime);
            if (burnTime > 0) {
                inBuffer.put(fuel, held.getOrDefault(ItemKey.of(fuel), 0));
                inStock.put(fuel, Math.max(0, available.getOrDefault(ItemKey.of(fuel), 0) - plan.takes().getOrDefault(ItemKey.of(fuel), 0)));
            }
        }
        Map<ItemKey, Integer> takes = new LinkedHashMap<>();
        int missing = 0;
        RecipeType<?> main = profile(job).recipeTypes().getFirst();
        for (CraftPlan.Step step : plan.steps()) {
            Optional<RecipeHolder<?>> recipe = recipe(level, step.pattern());
            int lanes = recipe.filter(holder -> holder.value().getType() != main).isPresent() ? 1 : heat.length;
            int[] cost = new int[lanes];
            for (int lane = 0; lane < lanes; lane++) {
                BlockPos station = supply.stations().get(lane);
                cost[lane] = recipe.map(holder -> Furnaces.heatOf(level, station, holder)).orElse(Furnaces.STANDARD_HEAT);
            }
            for (int execution = 0; execution < step.crafts(); execution++) {
                int lane = execution % lanes;
                while (heat[lane] < cost[lane]) {
                    Optional<Item> unit = fuels.stream().filter(fuel -> inBuffer.getOrDefault(fuel, 0) + inStock.getOrDefault(fuel, 0) > 0).findFirst();
                    if (unit.isEmpty()) {
                        int firstBurn = fuels.isEmpty() ? 0 : burn.get(fuels.getFirst());
                        if (firstBurn <= 0) {
                            return new FuelNeed(takes, Integer.MAX_VALUE);
                        }
                        missing++;
                        heat[lane] += firstBurn;
                        continue;
                    }
                    Item fuel = unit.get();
                    if (inBuffer.getOrDefault(fuel, 0) > 0) {
                        inBuffer.merge(fuel, -1, Integer::sum);
                    } else {
                        inStock.merge(fuel, -1, Integer::sum);
                        ItemCounts.add(takes, ItemKey.of(fuel), 1);
                    }
                    heat[lane] += burn.get(fuel);
                }
                heat[lane] -= cost[lane];
            }
        }
        return new FuelNeed(takes, missing);
    }

    /** Takes what a source has off the needed items; what it gives, by item. */
    private static Map<ItemKey, Integer> allot(Map<ItemKey, Integer> needed, Map<ItemKey, Integer> source) {
        Map<ItemKey, Integer> given = new LinkedHashMap<>();
        for (Map.Entry<ItemKey, Integer> entry : List.copyOf(needed.entrySet())) {
            int used = Math.min(entry.getValue(), source.getOrDefault(entry.getKey(), 0));
            if (used > 0) {
                given.put(entry.getKey(), used);
                if (used == entry.getValue()) {
                    needed.remove(entry.getKey());
                } else {
                    needed.put(entry.getKey(), entry.getValue() - used);
                }
            }
        }
        return given;
    }

    /**
     * On "Deliveryman": what every Clerk of the settlement holds for the Deliverymen of the producer's Home Clerk –
     * the whole storage of the Clerks their Warehouse handles (staff), the counter under the access rule elsewhere –
     * the Home Clerk first, then by distance. A Clerk that is the collect inventory is counted there already.
     */
    private static Map<BlockPos, Map<ItemKey, Integer>> stores(ServerLevel level, JobBlockSite site, long dayTime) {
        return stores(level, site, dayTime, pos -> true);
    }

    /**
     * Like {@link #stores(ServerLevel, JobBlockSite, long)} for the Clerks that pass the filter (a step that reads one Clerk's store).
     */
    private static Map<BlockPos, Map<ItemKey, Integer>> stores(ServerLevel level, JobBlockSite site, long dayTime, Predicate<BlockPos> only) {
        Settlement settlement = site.settlement();
        Optional<BlockPos> home = site.block().homeClerk();
        List<BlockPos> staff = home.flatMap(clerk -> Warehouses.warehouseOf(settlement, clerk))
                .map(warehouse -> Warehouses.handled(settlement, warehouse)).orElse(List.of());
        List<BlockPos> clerks = settlement.blocks().stream().filter(ClerkStorage::isClerk).map(SettlementBlock::pos)
                .filter(pos -> !pos.equals(site.collect()) && only.test(pos))
                .sorted(Comparator.<BlockPos>comparingInt(pos -> home.filter(pos::equals).isPresent() ? 0 : 1)
                        .thenComparingDouble(pos -> pos.distSqr(site.pos())))
                .toList();
        Map<BlockPos, Map<ItemKey, Integer>> stores = new LinkedHashMap<>();
        for (BlockPos clerk : clerks) {
            Stock stock = staff.contains(clerk) ? ClerkStorage.stock(level, clerk, true) : ClerkStorage.stock(level, clerk, dayTime, true);
            stores.put(clerk, stock.counts());
        }
        return stores;
    }

    /**
     * A round waiting for its input deliveries: once none is left (they arrived) it fetches everything at the collect
     * inventory. An input delivery no Deliveryman has taken yet whose store no longer holds its inputs gives the round
     * up ("Missing", skipped a while, like any missing input); a taken one holds its reservation, a shortfall at its
     * pickup frees it again and the next check sees it.
     *
     * @param now the time for skipping (live: game time, catch-up: the simulated clock)
     * @return the job's status while it still waits ("Missing inputs", "Waiting for inputs"), empty once the inputs
     *         arrived (the round fetches now)
     */
    private Optional<JobStatus> waitForInputs(ServerLevel level, JobBlockSite site, Round round, long dayTime, long now) {
        Settlement settlement = site.settlement();
        List<DeliveryTask> open = round.inputs.stream().map(id -> Deliveries.get(settlement, id)).flatMap(Optional::stream).toList();
        if (open.isEmpty()) {
            round.phase = Round.Phase.FETCH;
            return Optional.empty();
        }
        long day = DayClock.day(level);
        List<Request.Missing> lacking = new ArrayList<>();
        for (DeliveryTask task : open) {
            if (task.carried() || task.takerOn(day).isPresent()) {
                continue;
            }
            Map<ItemKey, Integer> there = (Deliveries.staff(settlement, task) ? ClerkStorage.stock(level, task.source(), true)
                    : ClerkStorage.stock(level, task.source(), dayTime, true)).counts();
            task.input().orElseThrow().items().forEach((item, count) -> {
                int missing = count - there.getOrDefault(item, 0);
                if (missing > 0) {
                    lacking.add(new Request.Missing(item, missing));
                }
            });
        }
        if (!lacking.isEmpty()) {
            fail(level, site.pos(), round, lacking, now);
            Workplace workplace = shell.workplace(site.pos());
            workplace.setMissingItem(firstStalledItem(settlement, workplace.skips().keySet()));
            return Optional.of(round.always() ? JobStatus.NO_REQUEST : JobStatus.MISSING_INPUTS);
        }
        return Optional.of(JobStatus.WAITING_FOR_INPUTS);
    }

    private Stock stock(ServerLevel level, BlockPos pos, long dayTime, boolean catchUp) {
        return ClerkStorage.stock(level, pos, dayTime, catchUp || !shell.counters().counterUnreachable(level, pos));
    }

    @Override
    public void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
        releaseToDropOff(level, job);
    }

    @Override
    public void dayEnded(ServerLevel level, SettlerJob job) {
        releaseToDropOff(level, job);
    }

    /** Releases the claim; the fetched inputs go to the own drop-off before the next round. */
    private void releaseToDropOff(ServerLevel level, SettlerJob job) {
        Workplace workplace = shell.workplace(job.jobBlock());
        if (release(level, job.jobBlock()) && shell.delivery().deliverable(job)) {
            workplace.setDropOffPending(true);
        }
    }

    /** Crafting at the station: players cannot open it meanwhile. */
    @Override
    public boolean usesTarget(SettlerJob job) {
        Round round = shell.workplace(job.jobBlock()).round();
        return round != null && round.phase == Round.Phase.CRAFT;
    }

    /** A further parallel station with a charge running is in use too while the settler works. */
    @Override
    public boolean usesPlace(SettlerJob job, BlockPos pos) {
        Round round = shell.workplace(job.jobBlock()).round();
        return round != null && round.phase == Round.Phase.CRAFT && round.charges.containsKey(pos);
    }

    /** The charges running and the delivery of what a round made are finished after the job's hours; no new charge starts. */
    @Override
    public Optional<JobStep> finishStep(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        Round round = shell.workplace(job.jobBlock()).round();
        if (round == null) {
            return Optional.empty();
        }
        if (round.phase == Round.Phase.CRAFT && round.charges.isEmpty() && round.madeSome()) {
            round.phase = Round.Phase.DELIVER;
        }
        boolean inHand = round.phase == Round.Phase.DELIVER || round.phase == Round.Phase.CRAFT && !round.charges.isEmpty();
        return inHand ? Optional.of(plan(level, job, site, day, dayTime)) : Optional.empty();
    }

    /** Catch-up: what the round made goes to its request like live, then the claim is released and the buffer emptied. */
    @Override
    public void windowPassed(ServerLevel level, SettlerJob job, long dayTime) {
        Workplace workplace = shell.workplace(job.jobBlock());
        Round round = workplace.round();
        if (round != null && (round.phase == Round.Phase.DELIVER || round.madeSome())) {
            deliver(level, job, round, dayTime);
        } else {
            dayEnded(level, job);
        }
        JobBlockSite.at(level, job.jobBlock()).filter(site -> shell.delivery().deliverable(job))
                .ifPresent(site -> workplace.setDropOffPending(!deliverToDropOff(level, site, dayTime)));
    }

    /** Live: whether the job is still inside its hours; the settler's list has the window as it is now. */
    private boolean inHours(ServerLevel level, SettlerJob job) {
        long dayTime = DayClock.dayTime(level);
        return shell.jobs().stream().noneMatch(found -> found.jobBlock().equals(job.jobBlock()) && !found.openAt(dayTime));
    }

    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        Round round = shell.workplace(job.jobBlock()).round();
        if (round != null && round.phase == Round.Phase.CRAFT && fatigue.advance(SettlerWork.DECISION_INTERVAL, level.getRandom())) {
            return new JobStep.Pause(JobStatus.PAUSING);
        }
        return JobStep.skip();
    }

    // ---------------------------------------------------------------- per-tick work

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        Workplace workplace = shell.workplace(job.jobBlock());
        Round round = workplace.round();
        if (round == null) {
            return JobStep.DONE;
        }
        if (round.phase == Round.Phase.CRAFT) {
            // Called every tick of the craft: it looks the JobBlock up only when a batch of work is due.
            return craft(level, job, round, target);
        }
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isEmpty()) {
            return JobStep.DONE;
        }
        long dayTime = DayClock.dayTime(level);
        return switch (round.phase) {
            case WAIT -> JobStep.DONE;
            case FETCH -> {
                boolean counter = visit != null && visit.counter();
                BlockPos source = round.sources.getFirst();
                if (counter && !shell.counters().waitAtCounter(level, source)) {
                    // Waiting for the Clerk.
                    yield JobStep.STAY;
                }
                fetch(level, job, site.get(), round, source, ClerkStorage.stock(level, source, dayTime, counter), Moment.live(level));
                visit = null;
                yield JobStep.DONE;
            }
            case CRAFT -> throw new IllegalStateException("The craft is worked above: " + job);
            case DELIVER -> {
                if (!deliver(level, job, round, dayTime)) {
                    workplace.setDropOffPending(true);
                }
                visit = null;
                yield JobStep.DONE;
            }
        };
    }

    /**
     * When a step is made: the time a failed round's skip runs from, and whether the world shows it (furnaces lit,
     * counter and hand effects).
     *
     * @param now  live: the game time; catch-up: the simulated clock
     * @param live false in catch-up
     * @param span the simulated day time and work span in catch-up, {@link SimulatedSpan#LIVE} live
     */
    private record Moment(long now, boolean live, SimulatedSpan span) {

        static Moment live(ServerLevel level) {
            return new Moment(level.getGameTime(), true, SimulatedSpan.LIVE);
        }

        static Moment simulated(double clock, SimulatedSpan span) {
            return new Moment((long) clock, false, span);
        }
    }

    /**
     * @param station the station an execution was worked at
     * @param moment  when it was worked
     */
    private record Execution(BlockPos station, Moment moment) {
    }

    /** Takes the round's inputs from one source into the buffer; after the last source the craft starts. */
    private void fetch(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, BlockPos source, Stock stock, Moment moment) {
        JobBuffer buffer = shell.workplace(job.jobBlock()).buffer();
        boolean taken = false;
        for (Map.Entry<ItemKey, Integer> entry : List.copyOf(round.toTake.entrySet())) {
            List<ItemStack> got = stock.take(entry.getKey(), entry.getValue());
            int count = got.stream().mapToInt(ItemStack::getCount).sum();
            got.forEach(buffer::add);
            taken |= count > 0;
            if (count >= entry.getValue()) {
                round.toTake.remove(entry.getKey());
            } else {
                round.toTake.put(entry.getKey(), entry.getValue() - count);
            }
        }
        if (taken && stock.counter()) {
            ClerkCounter.handOut(level, source, moment.live());
        }
        if (source.equals(site.collect())) {
            for (Ingredient tool : round.tools) {
                if (SettlerTools.best(settler, tool).isEmpty()) {
                    SettlerTools.take(settler, stock, tool, ToolOrders.preference(site));
                }
            }
        }
        round.sources.remove(source);
        if (!round.sources.isEmpty()) {
            return;
        }
        if (round.toTake.isEmpty()) {
            round.phase = Round.Phase.CRAFT;
        } else {
            // The stock changed since the round started.
            List<Request.Missing> lacking = round.toTake.entrySet().stream()
                    .map(entry -> new Request.Missing(entry.getKey(), entry.getValue())).toList();
            fail(level, job.jobBlock(), round, lacking, moment.now());
        }
    }

    private JobStep craft(ServerLevel level, SettlerJob job, Round round, BlockPos station) {
        if (handTimer > 0 && --handTimer == 0) {
            // Back to the hammer after showing the result just made.
            shell.hold(job.jobType().displayItem().map(ItemStack::new).orElse(ItemStack.EMPTY));
        }
        if (!isStation(level, job, station)) {
            // Broken: the next decision picks a new free station at once; the inputs stay in the buffer.
            return JobStep.DONE;
        }
        if (fatigue.onBreak()) {
            return JobStep.STAY;
        }
        settler.getLookControl().setLookAt(Vec3.atCenterOf(station));
        if (++swingTimer >= SWING_INTERVAL) {
            swingTimer = 0;
            settler.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            BlockState state = level.getBlockState(station);
            level.playSound(null, station, state.getSoundType().getHitSound(), SoundSource.NEUTRAL, 0.5F, 1.0F);
        }
        int ticks = batch.add(level.getGameTime());
        if (ticks == 0) {
            return JobStep.WORK;
        }
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isEmpty()) {
            return JobStep.DONE;
        }
        // The stations chosen at the last decision, while the settler stands at the first of them.
        List<BlockPos> stations = !round.chargeStations.isEmpty() && round.chargeStations.getFirst().equals(station) ? round.chargeStations
                : List.of(station);
        return switch (workBatch(level, job, site.get(), round, stations, ticks)) {
            case CRAFTED -> {
                round.phase = Round.Phase.DELIVER;
                yield JobStep.WORKED_AND_DONE;
            }
            case NO_FUEL -> {
                refuel(level, job);
                yield JobStep.DONE;
            }
            case FAILED -> JobStep.DONE;
            case WORKING -> JobStep.WORK;
        };
    }

    /**
     * Works a batch of live ticks in slices that end where a charge finishes, so that the charge starting next gets the
     * rest of the batch.
     */
    private Outcome workBatch(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, List<BlockPos> stations, double ticks) {
        double remaining = ticks;
        Worked worked;
        do {
            double slice = slice(level, job, round, stations.getFirst(), speed(level, job, SimulatedSpan.LIVE) / 20.0, remaining);
            worked = work(level, job, site, round, stations, slice, Moment.live(level));
            remaining -= slice;
        } while (worked.outcome() == Outcome.WORKING && !round.charges.isEmpty() && remaining > 0.0);
        return worked.outcome();
    }

    /**
     * How long to work before the next charge finishes (the one furthest on).
     *
     * @param perTick the operations per tick
     * @param ticks   the most to work
     * @return the ticks up to there; 0 while no charge runs, so that charges start first
     */
    private static double slice(ServerLevel level, SettlerJob job, Round round, BlockPos station, double perTick, double ticks) {
        double furthest = round.charges.values().stream().mapToDouble(Double::doubleValue).max().orElse(Double.NaN);
        return Double.isNaN(furthest) ? 0.0 : Math.min(ticks, Math.max(0.0, (workTime(level, job, round, station) - furthest) / perTick));
    }

    /** How working the charges for a while ended. */
    private enum Outcome {
        /** The charges go on. */
        WORKING,
        /** The round's last execution is done: it delivers next. */
        CRAFTED,
        /** Inputs were gone: the round failed. */
        FAILED,
        /** No charge runs and a station lacks fuel for its next one. */
        NO_FUEL
    }

    /**
     * @param executed the executions done
     * @param outcome  how it ended
     */
    private record Worked(int executed, Outcome outcome) {
    }

    /** Progress below the work time by less than this counts as done (catch-up spans end exactly on it). */
    private static final double DONE_EPSILON = 1.0E-9;

    /**
     * Works the round's current step for some ticks at its stations (vault {@code Systems/Producing Jobs.md}): a
     * station without a charge starts the next execution (paying its heat first, see {@link #startCharges}), every
     * charge progresses by the speed formula, a finished one is executed in the buffer (inputs out, result in, EXP) and
     * its station goes on with the next. A charge whose station broke is lost: its inputs never left the buffer, the
     * Remaining Heat went with the furnace.
     *
     * @param stations the stations of the step (the one the settler stands at first)
     * @param ticks    the ticks worked
     * @param moment   when it is worked (live or the end of a catch-up span)
     */
    private Worked work(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, List<BlockPos> stations, double ticks, Moment moment) {
        boolean live = moment.live();
        for (BlockPos pos : List.copyOf(round.charges.keySet())) {
            if (!stations.contains(pos) || !isStation(level, job, pos)) {
                round.charges.remove(pos);
                if (live) {
                    Furnaces.light(level, pos, false);
                }
            }
        }
        boolean noFuel = startCharges(level, job, site, round, stations, live);
        if (round.charges.isEmpty()) {
            return new Worked(0, noFuel ? Outcome.NO_FUEL : Outcome.WORKING);
        }
        double add = ticks * speed(level, job, moment.span()) / 20.0;
        double need = workTime(level, job, round, stations.getFirst());
        int executed = 0;
        List<BlockPos> done = new ArrayList<>();
        for (Map.Entry<BlockPos, Double> charge : List.copyOf(round.charges.entrySet())) {
            double progress = charge.getValue() + add;
            if (progress < need - DONE_EPSILON) {
                round.charges.put(charge.getKey(), progress);
                continue;
            }
            round.charges.remove(charge.getKey());
            done.add(charge.getKey());
            boolean ok = craftOne(level, job, site, round, new Execution(charge.getKey(), moment));
            if (!ok || round.crafted()) {
                if (live) {
                    done.forEach(pos -> Furnaces.light(level, pos, false));
                }
                return new Worked(ok ? executed + 1 : executed, ok ? Outcome.CRAFTED : Outcome.FAILED);
            }
            executed++;
        }
        if (!done.isEmpty()) {
            startCharges(level, job, site, round, stations, live);
            if (live) {
                done.stream().filter(pos -> !round.charges.containsKey(pos)).forEach(pos -> Furnaces.light(level, pos, false));
            }
        }
        return new Worked(executed, Outcome.WORKING);
    }

    /**
     * Starts a charge at every station of the list without one while executions of the step are left. A Job burning
     * fuel pays each execution's heat from the station's Remaining Heat and the buffer's fuel ({@link Furnaces#pay}); a
     * station that cannot pay stays idle.
     *
     * @return whether a station lacked fuel
     */
    private boolean startCharges(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, List<BlockPos> stations, boolean live) {
        if (round.crafted() || live && !inHours(level, job)) {
            return false;
        }
        // The own step burns no fuel.
        Optional<List<Item>> fuels = round.isOwn() ? Optional.empty() : Fuels.forJob(job.jobType(), site.block());
        Optional<RecipeHolder<?>> recipe = fuels.isPresent() ? recipe(level, round.steps.get(round.step).pattern()) : Optional.empty();
        JobBuffer buffer = shell.workplace(job.jobBlock()).buffer();
        boolean noFuel = false;
        for (BlockPos pos : stations) {
            if (round.crafted + round.charges.size() >= round.crafts()) {
                break;
            }
            if (round.charges.containsKey(pos) || !isStation(level, job, pos)) {
                continue;
            }
            if (fuels.isPresent() && !Furnaces.pay(level, pos, recipe.map(holder -> Furnaces.heatOf(level, pos, holder)).orElse(Furnaces.STANDARD_HEAT),
                    fuels.get(), buffer)) {
                noFuel = true;
                continue;
            }
            round.charges.put(pos, 0.0);
            if (live) {
                Furnaces.light(level, pos, true);
            }
        }
        return noFuel;
    }

    /**
     * A round whose stations lack fuel (a furnace broke and took its Remaining Heat, the fuel list changed): the claim
     * is released and the next start plans the round again with the fuel to fetch; its inputs stay in the buffer. With
     * no fuel in stock that start reports "Missing: Fuel".
     */
    private void refuel(ServerLevel level, SettlerJob job) {
        release(level, job.jobBlock());
    }

    /**
     * One execution of the round's current step in the buffer: inputs out, the profile's "execute recipe" result in
     * (by default the output and the remainders), EXP; an innate recipe with {@code station_after} then replaces its
     * station block.
     *
     * @param execution the station the execution was worked at and the moment
     * @return whether it was executed (false: inputs gone, the round failed; or the tool gone, the round released)
     */
    private boolean craftOne(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, Execution execution) {
        if (round.isOwn()) {
            return ownExecution(level, job, site, round, execution);
        }
        Moment moment = execution.moment();
        CraftPlan.Step step = round.steps.get(round.step);
        JobBuffer buffer = shell.workplace(job.jobBlock()).buffer();
        Optional<Ingredient> tool = InnateRecipes.tool(level, step.pattern());
        Optional<ItemStack> worn = tool.flatMap(kind -> SettlerTools.best(settler, kind));
        if (tool.isPresent() && worn.isEmpty()) {
            // The tool broke or was never fetched: only this recipe is skipped (vault Systems/Producing Jobs.md). The claim
            // is released without marking the request missing; the next pick skips the recipe with "Needs Shears" and
            // the Job keeps working its other recipes.
            release(level, job.jobBlock());
            return false;
        }
        Optional<List<ItemStack>> taken = takeInputs(level, job, round, step, buffer, moment.now());
        if (taken.isEmpty()) {
            return false;
        }
        List<ItemStack> consumed = taken.get();
        Pattern pattern = step.pattern();
        Optional<JobCraftingRecipe> innate = InnateRecipes.recipe(level, pattern);
        Mastery.Boost boost = mastery.roll(level, new Mastery.Craft(job.jobType(), shell.effectiveLevel(job), pattern,
                innate.filter(JobCraftingRecipe::drawsOnly).isPresent()), consumed, buffer);
        List<ItemStack> leftovers = PatternRecipes.remainders(consumed);
        round.addRemainders(leftovers);
        ExecutionOutcome made = ExecutionOutcome.of(innate, pattern, shell.effectiveLevel(job), consumed, settler.getRandom());
        ItemStack result = made.result();
        Optional<RecipeHolder<?>> recipe = recipe(level, pattern);
        // Read before the buffer takes the stacks.
        List<XpGain> xp = SettlerXp.gains(JobBalancing.of(job.jobType()).xp(), recipe.map(holder -> profile(job).xp(level, holder)).orElse(XpGain.NONE), made.all());
        List<ItemStack> produced = recipe.isPresent()
                ? profile(job).execute(level, recipe.get(), result, List.copyOf(consumed), new LibraryRestPoints(level, job.jobBlock(), job.jobType()))
                // The recipe is gone (datapack change): the pattern's own output, as recorded.
                : Stream.concat(Stream.of(result), leftovers.stream()).toList();
        // Mastery changes the produced stacks in place and adds its extra output; the buffer keeps what is over its capacity.
        List<ItemStack> boosted = moment.live() ? boost.finishLive(level, settler, produced, result) : boost.finish(settler, produced, result);
        boosted.forEach(buffer::add);
        if (boost.madeMasterwork(boosted)) {
            SettlementAchievements.writeFirst(settler, ModSettlementEntryTypes.FIRST_MASTERWORK.get(), job.jobType());
        }
        made.drawn().forEach(stack -> {
            buffer.add(stack);
            round.drawn.add(stack.getItem());
        });
        // Unbreaking as usual (like a Resource Collection tool); a profile can ask for more than 1 durability per execution.
        int wear = recipe.isPresent() ? profile(job).toolWear(produced) : 1;
        worn.ifPresent(stack -> SettlerTools.wear(level, settler, job, stack, wear));
        shell.collectXp(level, job, xp, worn.orElse(ItemStack.EMPTY), moment.span());
        shell.gainExp(level, job, job.jobType().baseExp() * site.level(), site.skillCap());
        innate.flatMap(JobCraftingRecipe::stationAfter).ifPresent(after -> shell.workplace(job.jobBlock()).replaceStation(level, execution.station(), after));
        finishExecution(round, step, moment.live());
        return true;
    }

    /**
     * One execution of the Job's own step in the buffer: inputs out, what the step makes in, EXP and XP. What it makes
     * besides the product is delivered with it. There is no Mastery roll and no tool.
     *
     * @return whether it was executed (false: an input is gone, the round failed)
     */
    private boolean ownExecution(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, Execution execution) {
        Moment moment = execution.moment();
        OwnStep.Plan plan = Objects.requireNonNull(round.own);
        JobBuffer buffer = shell.workplace(job.jobBlock()).buffer();
        OwnWork.Taken taken = OwnWork.takeInputs(buffer, plan.inputs());
        if (taken.missing().isPresent()) {
            fail(level, job.jobBlock(), round, List.of(new Request.Missing(taken.missing().get(), 1)), moment.now());
            return false;
        }
        OwnStep step = profile(job).ownStep().orElseThrow();
        OwnStep.Context context = ownContext(level, job, !moment.live(), execution.station());
        List<ItemStack> produced = step.execute(context, plan, execution.station(), taken.consumed());
        if (produced.stream().noneMatch(plan.product())) {
            // The step made nothing and gave the inputs back: no craft, no EXP, no XP; the round ends and passes its turn.
            produced.forEach(buffer::add);
            fail(level, job.jobBlock(), round, List.of(), moment.now());
            return false;
        }
        // Read before the buffer takes the stacks.
        List<XpGain> xp = SettlerXp.gains(JobBalancing.of(job.jobType()).xp(), step.xp(context, produced), produced);
        round.addRemainders(produced.stream().filter(stack -> !plan.product().test(stack)).map(ItemStack::copy).toList());
        ItemStack shown = produced.isEmpty() ? ItemStack.EMPTY : produced.getFirst().copy();
        produced.forEach(buffer::add);
        shell.collectXp(level, job, xp, ItemStack.EMPTY, moment.span());
        shell.gainExp(level, job, job.jobType().baseExp() * site.level(), site.skillCap());
        round.crafted++;
        if (moment.live() && !shown.isEmpty()) {
            shell.hold(shown);
            handTimer = HAND_TICKS;
        }
        return true;
    }

    /**
     * @return the stacks one execution takes out of the buffer, one per input; empty if an input is gone: what was taken goes
     *         back and the round fails with the missing item
     */
    private Optional<List<ItemStack>> takeInputs(ServerLevel level, SettlerJob job, Round round, CraftPlan.Step step, JobBuffer buffer, long now) {
        List<ItemStack> consumed = new ArrayList<>();
        for (Ingredient input : step.inputs()) {
            ItemStack one = buffer.takeOne(input);
            if (one.isEmpty()) {
                consumed.forEach(buffer::add);
                fail(level, job.jobBlock(), round, List.of(new Request.Missing(PatternRecipes.representativeKey(input), 1)), now);
                return Optional.empty();
            }
            consumed.add(one);
        }
        return Optional.of(consumed);
    }

    /** Counts the execution; the step ends after its last craft. Live play shows the item in the settler's hand. */
    private void finishExecution(Round round, CraftPlan.Step step, boolean live) {
        if (++round.crafted >= step.crafts()) {
            round.step++;
            round.crafted = 0;
        }
        if (live) {
            shell.hold(step.pattern().output().toStack());
            handTimer = HAND_TICKS;
        }
    }

    /**
     * Delivers the round's item and what its executions drew to the posting Clerk (an always-produce round: the Home
     * Clerk), ends the claim and lets the Clerk check its rules (a Clerk takes the item into its linked containers at any time). On "Deliveryman" the item goes into the own drop-off instead, with a result delivery for the Clerk
     * (in delivery for its rules until a Deliveryman brought it).
     *
     * @param dayTime the day time for the rule check afterwards (catch-up passes its simulated time)
     * @return whether everything fit (otherwise the rest waits in the buffer for the own drop-off)
     */
    private boolean deliver(ServerLevel level, SettlerJob job, Round round, long dayTime) {
        Workplace workplace = shell.workplace(job.jobBlock());
        JobBuffer buffer = workplace.buffer();
        List<ItemStack> product = round.takeProduct(buffer);
        List<ItemStack> rest = new ArrayList<>();
        SettlementData data = SettlementData.get(level);
        // Read at delivery: a removed Clerk leaves the request without a target (own drop-off).
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        Optional<BlockPos> target = target(data, site, round);
        Optional<BlockPos> dropOff = target.isPresent() ? site.filter(found -> found.block().byDeliveryman()).map(JobBlockSite::dropOff)
                : Optional.empty();
        Stock stock = dropOff.map(pos -> ClerkStorage.dropOff(level, pos))
                .orElseGet(() -> target.map(clerk -> ClerkStorage.dropOff(level, clerk)).orElse(Stock.EMPTY));
        for (ItemStack stack : product) {
            ItemStack left = stock.insert(stack);
            if (!left.isEmpty()) {
                rest.add(left);
            }
        }
        rest.forEach(buffer::add);
        workplace.setRound(null);
        // Only what was made counts: a profile can make less than the round claimed, the rest of the claim stays open.
        Map<ItemKey, Integer> made = new LinkedHashMap<>();
        product.stream().filter(round.product).forEach(stack -> ItemCounts.add(made, ItemKey.of(stack), stack.getCount()));
        round.request.ifPresent(id -> settlementOf(data, id).ifPresent(found -> Requests.finish(data, found, id, settler.getUUID(), made)));
        if (dropOff.isPresent()) {
            // The whole result: what did not fit follows into the same drop-off with the buffer (in delivery as well).
            Map<ItemKey, Integer> counts = new LinkedHashMap<>();
            product.forEach(stack -> ItemCounts.add(counts, ItemKey.of(stack), stack.getCount()));
            site.ifPresent(found -> counts.forEach((item, count) -> Deliveries.postResult(data, found.settlement(), dropOff.get(), found.pos(), item, count,
                    target.get(), level.getGameTime())));
        } else {
            target.ifPresent(clerk -> StockRules.check(level, clerk, dayTime));
        }
        return rest.isEmpty();
    }

    /**
     * A round that cannot go on: the claim is released, the request shows what is missing and is skipped a while (an
     * always-produce pattern is skipped a while, without showing anything).
     */
    private void fail(ServerLevel level, BlockPos jobBlock, Round round, List<Request.Missing> missing, long now) {
        SettlementData data = SettlementData.get(level);
        release(level, jobBlock);
        Workplace workplace = shell.workplace(jobBlock);
        if (round.request.isEmpty()) {
            workplace.alwaysSkips().put(round.isOwn() ? OwnWork.IDLE_SLOT : workplace.alwaysSlot(), now + SKIP_TICKS);
            return;
        }
        UUID request = round.request.get();
        settlementOf(data, request).ifPresent(settlement -> Requests.setMissing(data, settlement, request, missing));
        workplace.skips().put(request, now + SKIP_TICKS);
    }

    /**
     * Releases the claim of the JobBlock's round, if any.
     *
     * @return whether a round was released
     */
    private boolean release(ServerLevel level, BlockPos jobBlock) {
        Workplace workplace = shell.workplace(jobBlock);
        Round round = workplace.round();
        if (round == null) {
            return false;
        }
        workplace.setRound(null);
        // Running charges end: their inputs are still in the buffer, the furnaces go out.
        round.charges.keySet().forEach(pos -> Furnaces.light(level, pos, false));
        round.charges.clear();
        SettlementData data = SettlementData.get(level);
        round.request.ifPresent(id -> settlementOf(data, id).ifPresent(settlement -> Requests.release(data, settlement, id, settler.getUUID())));
        if (!round.inputs.isEmpty()) {
            // Input deliveries not carried yet go; carried ones still arrive (inputs for a later round).
            JobBlockSite.at(level, jobBlock).ifPresent(site -> Deliveries.dropInputs(data, site.settlement(), jobBlock));
        }
        return true;
    }

    private static Optional<Settlement> settlementOf(SettlementData data, UUID request) {
        return data.settlements().stream().filter(settlement -> Requests.get(settlement, request).isPresent()).findFirst();
    }

    /** The Clerk a round delivers to now: its request's, without a request the Home Clerk. */
    private static Optional<BlockPos> target(SettlementData data, Optional<JobBlockSite> site, Round round) {
        return round.request.map(id -> target(data, id)).orElseGet(() -> site.flatMap(ProducingLoop::homeClerk));
    }

    /** The Clerk a request delivers to now, empty if it has none (or is gone). */
    private static Optional<BlockPos> target(SettlementData data, UUID request) {
        return settlementOf(data, request).flatMap(settlement -> Requests.get(settlement, request)).flatMap(Request::target);
    }

    private void releaseIfRestored(ServerLevel level) {
        if (releasePending) {
            releasePending = false;
            SettlementData data = SettlementData.get(level);
            Requests.releaseAll(data, settler.getUUID());
            // The input deliveries of the lost rounds go too (carried ones still arrive).
            shell.jobs().forEach(job -> JobBlockSite.at(level, job.jobBlock())
                    .ifPresent(site -> Deliveries.dropInputs(data, site.settlement(), job.jobBlock())));
        }
    }

    /**
     * Operations per second: the shared speed formula × the base job factor (replaced by a station extra at the station
     * of the day) × the biome bonus of the station of the day.
     */
    private double speed(ServerLevel level, SettlerJob job, SimulatedSpan span) {
        Workplace workplace = shell.workplace(job.jobBlock());
        return SettlerSpeed.withBiome(LumberjackOutput.speed(shell.effectiveLevel(job)) * workplace.jobFactor(level, job.jobType()),
                workplace.biomeBonus(level, job.jobType()), SettlerSpeed.speedFactor(shell, level, span, job));
    }

    private static ProducingProfile profile(SettlerJob job) {
        return Patterns.profile(job.jobType());
    }

    private static Optional<RecipeHolder<?>> recipe(ServerLevel level, Pattern pattern) {
        return pattern.recipe().flatMap(id -> PatternRecipes.holder(level, id));
    }

    /**
     * Operations one execution of the round's current step takes: the profile's work time (1 for a recipe that is gone),
     * a cooking recipe divided by the station's vanilla cooking speed (a smoker or blast furnace cooks twice as fast,
     * {@link Furnaces#cookingSpeed}, looked up once per round and station).
     *
     * @param station the station the step is worked at (the first of its stations)
     */
    private static double workTime(ServerLevel level, SettlerJob job, Round round, BlockPos station) {
        if (round.isOwn()) {
            return round.own.workTime();
        }
        return recipe(level, round.steps.get(round.step).pattern())
                .map(holder -> profile(job).workTime(holder) / (holder.value() instanceof AbstractCookingRecipe
                        ? round.cookingSpeeds.computeIfAbsent(station, pos -> Furnaces.cookingSpeed(level, pos)) : 1.0))
                .orElse(1.0);
    }

    // ---------------------------------------------------------------- station

    /**
     * The station of the day: a scroll work point (a station of any of the profile's recipe types), else the nearest
     * station of the main recipe type within {@value #STATION_RADIUS} blocks of the JobBlock inside the border. A furnace
     * holding items or burning on its own is no station ({@link Furnaces#isIdle}).
     */
    private @Nullable BlockPos station(ServerLevel level, SettlerJob job, JobBlockSite site, long day) {
        TagKey<Block> main = mainStation(job);
        Workplace workplace = shell.workplace(job.jobBlock());
        BlockPos station = workplace.workPlaceOfDay(level, settler, pos -> isStation(level, job, pos) && Furnaces.isIdle(level, pos),
                free -> nearestStation(level, site, main, pos -> free.test(pos) && Furnaces.isIdle(level, pos)), site, day);
        if (station != null) {
            // The station extras are read when the station of the day is chosen and kept for the day.
            workplace.fixJobFactorOfDay(level, job.jobType());
        }
        return station;
    }

    /** The station tag of the main recipe type. */
    private static TagKey<Block> mainStation(SettlerJob job) {
        ProducingProfile profile = profile(job);
        return profile.station(profile.recipeTypes().getFirst());
    }

    /**
     * How many stations the job works in parallel at its JobBlock's level: {@code parallel_stations} of the job file,
     * else the profile's value (1 by default), at most {@value SettlementBlock#MAX_WORK_POINTS}.
     */
    private static int parallel(SettlerJob job, JobBlockSite site) {
        int level = site.level();
        int count = JobBalancing.of(job.jobType()).parallelStations().map(list -> list.get(Math.min(level, list.size()) - 1))
                .orElseGet(() -> profile(job).parallelStations(level));
        return Math.clamp(count, 1, SettlementBlock.MAX_WORK_POINTS);
    }

    /**
     * The stations of the main recipe type the job works in parallel today: the station of the day first, then up to
     * {@link #parallel} − 1 further ones, each occupied for the day. They come from the JobBlock's scroll work points
     * if it has valid ones, else from the stations nearest to the JobBlock; only free (not occupied by another settler)
     * and idle ones count. While short of stations it searches again at most every {@value Workplace#BLOCKED_RETRY}
     * ticks.
     *
     * @param ofDay the station of the day
     */
    private List<BlockPos> stations(ServerLevel level, SettlerJob job, JobBlockSite site, long day, BlockPos ofDay) {
        Workplace workplace = shell.workplace(job.jobBlock());
        Settlement settlement = site.settlement();
        List<BlockPos> further = workplace.parallelStations(day);
        int wanted = parallel(job, site) - 1;
        TagKey<Block> main = mainStation(job);
        Predicate<BlockPos> usable = pos -> !pos.equals(ofDay) && level.isLoaded(pos) && level.getBlockState(pos).is(main)
                && OccupiedPlaces.isFreeFor(settlement, pos, settler.getUUID(), day) && Furnaces.isIdle(level, pos);
        for (BlockPos pos : List.copyOf(further)) {
            if (further.size() > wanted || !usable.test(pos)) {
                further.remove(pos);
                OccupiedPlaces.release(settlement, pos, settler.getUUID());
            }
        }
        long now = level.getGameTime();
        if (further.size() < wanted && workplace.parallelSearchDue(now)) {
            List<BlockPos> points = site.block().workPositions().stream().filter(pos -> isStation(level, job, pos)).toList();
            List<BlockPos> candidates = points.isEmpty() ? stationsAround(level, site, main) : points;
            for (BlockPos pos : candidates) {
                if (further.size() >= wanted) {
                    break;
                }
                if (!further.contains(pos) && usable.test(pos)) {
                    further.add(pos);
                }
            }
            workplace.setParallelSearchAt(further.size() < wanted ? now + Workplace.BLOCKED_RETRY : 0L);
        }
        List<BlockPos> stations = new ArrayList<>();
        stations.add(ofDay);
        for (BlockPos pos : further) {
            workplace.occupy(settlement, settler, pos, day);
            stations.add(pos);
        }
        return stations;
    }

    /**
     * The stations the round's current step is worked at: every parallel station for a step of the main recipe type
     * worked at the station of the day, else only the step's station.
     */
    private List<BlockPos> chargeStations(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, BlockPos station, long day) {
        BlockPos ofDay = station(level, job, site, day);
        return station.equals(ofDay) && mainStep(level, job, round) ? stations(level, job, site, day, ofDay) : List.of(station);
    }

    /** Whether the round's current step is a recipe of the main type (or its recipe is gone). */
    private static boolean mainStep(ServerLevel level, SettlerJob job, Round round) {
        return round.crafted() || round.isOwn() || recipe(level, round.steps.get(round.step).pattern())
                .map(holder -> holder.value().getType() == profile(job).recipeTypes().getFirst()).orElse(true);
    }

    /** Whether a position is a station of any of the job's recipe types or of its innate recipes. */
    private static boolean isStation(ServerLevel level, SettlerJob job, BlockPos pos) {
        ProducingProfile profile = profile(job);
        if (!level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return profile.recipeTypes().stream().map(profile::station).anyMatch(state::is)
                || InnateRecipes.stations(level, job.jobType()).stream().anyMatch(state::is);
    }

    /** The status without a station of the day: every station occupied by another settler, or none at all. */
    private static JobStatus noStation(Workplace workplace) {
        return workplace.noFreeWorkPlace() ? JobStatus.NO_FREE_WORK_PLACE : JobStatus.NO_WORK_PLACE;
    }

    /**
     * The reason of a Job that only works innate recipes when there is no station at all ("Needs a station nearby:
     * Grindstone"): such a Job has nothing else to say about its work place. Empty if the stations are only occupied, or
     * for another Job (which reports {@link #noStation}).
     */
    private static Optional<BlockingReason> missingStation(SettlerJob job, Workplace workplace) {
        if (workplace.noFreeWorkPlace() || !(profile(job) instanceof InnateProfile)) {
            return Optional.empty();
        }
        return Optional.of(BlockingReason.of(InnateRecipes.needsStation(mainStation(job))));
    }

    /** The step without a station of the day: blocked with the missing station named, else with {@link #noStation}. */
    private static JobStep noStationStep(SettlerJob job, Workplace workplace) {
        return missingStation(job, workplace).map(JobStep::blocked).orElseGet(() -> JobStep.blocked(noStation(workplace)));
    }

    /** Sets the status without a station of the day outside a decision (catch-up), like {@link #noStationStep} would show it. */
    private void setNoStation(SettlerJob job) {
        BlockPos jobBlock = job.jobBlock();
        Workplace workplace = shell.workplace(jobBlock);
        missingStation(job, workplace).ifPresentOrElse(reason -> shell.setStatus(jobBlock, JobStatus.BLOCKED, reason.text()),
                () -> shell.setStatus(jobBlock, noStation(workplace)));
    }

    /**
     * The station of the round's current step: the station of the day if it is one of the step's recipe type (an
     * innate recipe: its own station, else the main type's), else the nearest station of that type (looked up once per
     * round and type).
     */
    private @Nullable BlockPos stepStation(ServerLevel level, SettlerJob job, JobBlockSite site, Round round, long day) {
        BlockPos ofDay = station(level, job, site, day);
        Optional<TagKey<Block>> stepTag = round.crafted() || round.isOwn() ? Optional.empty() : stepTag(level, job, round.steps.get(round.step).pattern());
        if (ofDay == null || stepTag.isEmpty()) {
            return ofDay;
        }
        TagKey<Block> tag = stepTag.get();
        if (level.getBlockState(ofDay).is(tag)) {
            return ofDay;
        }
        // A station of another type is occupied for the day too; one occupied by another settler meanwhile is not used.
        Settlement settlement = site.settlement();
        Predicate<BlockPos> free = pos -> OccupiedPlaces.isFreeFor(settlement, pos, settler.getUUID(), day);
        BlockPos found = round.stations.computeIfAbsent(tag, key -> Optional.ofNullable(nearestStation(level, site, key, free))).orElse(null);
        if (found == null || !level.isLoaded(found) || !level.getBlockState(found).is(tag) || !free.test(found)) {
            return null;
        }
        shell.workplace(job.jobBlock()).occupy(settlement, settler, found, day);
        return found;
    }

    /**
     * The station tag a pattern is worked at: an innate recipe's own station, else the main recipe type's; a recipe of
     * one of the profile's types: that type's station; none for a recipe that is gone or of another type.
     */
    private static Optional<TagKey<Block>> stepTag(ServerLevel level, SettlerJob job, Pattern pattern) {
        if (pattern.innate()) {
            return Optional.of(InnateRecipes.recipe(level, pattern).flatMap(JobCraftingRecipe::station).orElseGet(() -> mainStation(job)));
        }
        ProducingProfile profile = profile(job);
        return recipe(level, pattern).<RecipeType<?>>map(holder -> holder.value().getType()).filter(profile.recipeTypes()::contains)
                .map(profile::station);
    }

    /** The nearest station of a tag ({@link #stationsAround}) that passes the "free" test, null if none does. */
    private static @Nullable BlockPos nearestStation(ServerLevel level, JobBlockSite site, TagKey<Block> tag, Predicate<BlockPos> free) {
        return stationsAround(level, site, tag).stream().filter(free).findFirst().orElse(null);
    }

    /**
     * Every station of a tag within {@value #STATION_RADIUS} blocks of the JobBlock inside the border, nearest first;
     * equally distant ones by z, then y, then x, so the same one is picked however the blocks are scanned.
     */
    static List<BlockPos> stationsAround(ServerLevel level, JobBlockSite site, TagKey<Block> tag) {
        BlockPos center = site.pos();
        double radius = STATION_RADIUS * STATION_RADIUS + 1.0;
        List<BlockPos> found = BlockSearch.all(level, center, STATION_RADIUS, STATION_HEIGHT, state -> state.is(tag));
        found.removeIf(pos -> pos.distSqr(center) >= radius || !JobAssignments.insideBorder(site.settlement(), pos));
        found.sort(Comparator.<BlockPos>comparingDouble(pos -> pos.distSqr(center)).thenComparingInt(BlockPos::getZ)
                .thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getX));
        return found;
    }

    // ---------------------------------------------------------------- catch-up

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return level.isLoaded(site.pos()) && level.isLoaded(site.collect()) && level.isLoaded(site.dropOff());
    }

    /**
     * The same rounds without walking: requests are picked as the simulated time goes on, inputs are taken at once,
     * operations take their time and count against the catch-up budget; the result goes straight into the Clerk, the
     * rest into the own drop-off.
     */
    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        BlockPos jobBlock = job.jobBlock();
        Optional<JobBlockSite> found = JobBlockSite.at(level, jobBlock);
        if (found.isEmpty()) {
            shell.catchUp().endJob(jobBlock);
            return new SimulatedWork(0, workTicks);
        }
        JobBlockSite site = found.get();
        releaseIfRestored(level);
        Patterns.refresh(level, jobBlock, job.jobType());
        Patterns.enforceLimit(level, jobBlock, job.jobType(), settler.getUUID(), profile(job).checkLimit(shell.effectiveLevel(job)));
        if (station(level, job, site, day) == null) {
            setNoStation(job);
            return new SimulatedWork(0, workTicks);
        }
        // The time of day follows the simulated clock: a round crossing 18:00 no longer reaches the linked storage.
        double clock = day * (double) DayClock.DAY_TICKS + span.dayTime();
        Workplace workplace = shell.workplace(jobBlock);
        double ticks = workTicks;
        int operations = 0;
        Progress last = null;
        while (ticks > 0.0) {
            Progress progress = Progress.of(workplace, ticks);
            if (progress.equals(last)) {
                // A step that changed nothing would repeat forever: the next job takes the rest of the time.
                Round stuck = progress.round();
                CivMod.LOGGER.warn("Catch-up of {} at {} makes no progress, stopped: phase {}, item {}, {} ticks left", settler.getUUID(), jobBlock,
                        progress.phase(), stuck == null ? null : stuck.item, ticks);
                return new SimulatedWork(operations, ticks);
            }
            last = progress;
            if (workplace.round() == null) {
                if (workplace.dropOffPending() || (workplace.buffer().shouldDeliver() && shell.delivery().deliverable(job))) {
                    workplace.setDropOffPending(false);
                    if (!deliverToDropOff(level, site, span.dayTime())) {
                        shell.catchUp().endJob(jobBlock);
                        return new SimulatedWork(operations, ticks);
                    }
                }
                BlockPos ofDay = station(level, job, site, day);
                if (ofDay == null) {
                    setNoStation(job);
                    return new SimulatedWork(operations, ticks);
                }
                Pick pick = start(level, job, site, stations(level, job, site, day, ofDay), (long) clock, DayClock.dayTime((long) clock), true);
                pick.status().ifPresent(status -> shell.setStatus(jobBlock, status, pick.subject()));
                if (pick.round().isEmpty()) {
                    if (!pick.more()) {
                        // Nothing doable: the next job takes the rest of the time.
                        return new SimulatedWork(operations, ticks);
                    }
                    // The next decision tries the next requests.
                    ticks -= SettlerWork.DECISION_INTERVAL;
                    clock += SettlerWork.DECISION_INTERVAL;
                    continue;
                }
                workplace.setRound(pick.round().get());
                continue;
            }
            Round round = workplace.round();
            if (round.phase == Round.Phase.FETCH) {
                // Also a live round the catch-up found on its way to the inputs: it takes the rest at once.
                for (BlockPos source : List.copyOf(round.sources)) {
                    fetch(level, job, site, round, source, ClerkStorage.stock(level, source, DayClock.dayTime((long) clock), true), Moment.simulated(clock, span));
                }
                if (round.always() && workplace.round() == null) {
                    // Failed at once: the next decision goes on, so a pattern that keeps failing cannot spin here.
                    ticks -= SettlerWork.DECISION_INTERVAL;
                    clock += SettlerWork.DECISION_INTERVAL;
                }
                continue;
            }
            if (round.phase == Round.Phase.WAIT) {
                long now = (long) clock;
                if (round.always() && requested(level, job, site, needs(level, job, site, Patterns.usable(level, site.block(), job.jobType()), now,
                        DayClock.dayTime(now), true).workable(), specialists(level, job, site, new SpecialistPreference.Moment(day, DayClock.dayTime(now), now)))) {
                    // A request goes first, like in a live decision.
                    release(level, jobBlock);
                    continue;
                }
                Optional<JobStatus> waiting = waitForInputs(level, site, round, DayClock.dayTime(now), now);
                waiting.ifPresent(status -> shell.setStatus(jobBlock, status));
                if (waiting.isEmpty()) {
                    fetch(level, job, site, round, site.collect(), ClerkStorage.stock(level, site.collect(), DayClock.dayTime(now), true), Moment.simulated(now, span));
                } else if (workplace.round() != null) {
                    // The Deliverymen bring the inputs later: the next job takes the rest of the time.
                    return new SimulatedWork(operations, ticks);
                }
                continue;
            }
            double perTick = speed(level, job, span) / 20.0;
            while (round.phase == Round.Phase.CRAFT && ticks > 0.0 && workplace.round() == round) {
                BlockPos ofDay = station(level, job, site, day);
                if (ofDay == null || perTick <= 0.0) {
                    release(level, jobBlock);
                    setNoStation(job);
                    return new SimulatedWork(operations, ticks);
                }
                boolean main = mainStep(level, job, round);
                // A step of another recipe type or an innate recipe with an own station is worked there, like live.
                BlockPos stepStation = main ? ofDay : stepStation(level, job, site, round, day);
                if (stepStation == null) {
                    release(level, jobBlock);
                    setNoStation(job);
                    return new SimulatedWork(operations, ticks);
                }
                List<BlockPos> stations = main ? stations(level, job, site, day, ofDay) : List.of(stepStation);
                double slice = slice(level, job, round, stations.getFirst(), perTick, ticks);
                Worked worked = work(level, job, site, round, stations, slice, Moment.simulated(clock + slice, span));
                ticks -= slice;
                clock += slice;
                operations += worked.executed();
                if (worked.outcome() == Outcome.CRAFTED) {
                    round.phase = Round.Phase.DELIVER;
                } else if (worked.outcome() == Outcome.NO_FUEL) {
                    refuel(level, job);
                    // The next decision plans the fuel.
                    ticks -= SettlerWork.DECISION_INTERVAL;
                    clock += SettlerWork.DECISION_INTERVAL;
                } else if (worked.outcome() == Outcome.WORKING && round.charges.isEmpty()) {
                    // No station of the step can work (all broken): the next job takes the rest of the time.
                    release(level, jobBlock);
                    shell.setStatus(jobBlock, JobStatus.NO_WORK_PLACE);
                    return new SimulatedWork(operations, ticks);
                }
            }
            if (workplace.round() == round && round.phase == Round.Phase.DELIVER
                    && !deliver(level, job, round, DayClock.dayTime((long) clock))
                    && !deliverToDropOff(level, site, span.dayTime())) {
                shell.catchUp().endJob(jobBlock);
                return new SimulatedWork(operations, ticks);
            }
        }
        return new SimulatedWork(operations, 0.0);
    }

    /** Where a catch-up step stands; two equal ones in a row mean the step changed nothing. */
    private record Progress(@Nullable Round round, Round.@Nullable Phase phase, double ticks) {

        static Progress of(Workplace workplace, double ticks) {
            Round round = workplace.round();
            return new Progress(round, round == null ? null : round.phase, ticks);
        }
    }

    /**
     * Catch-up: the buffer goes straight into the own drop-off.
     *
     * @return whether everything fit
     */
    private boolean deliverToDropOff(ServerLevel level, JobBlockSite site, long dayTime) {
        JobBuffer buffer = shell.workplace(site.pos()).buffer();
        List<Item> fuels = Fuels.of(site.block());
        shell.catchUp().deliverDirect(level, site, buffer.takeAll(stack -> !fuels.contains(stack.getItem())), dayTime);
        return buffer.stacks().stream().allMatch(stack -> fuels.contains(stack.getItem()));
    }

    /** Fuel rests stay in the buffer for the next charges: they never go to storage (vault {@code Jobs/Smelter.md}). */
    @Override
    public boolean keeps(SettlerJob job, ItemStack stack) {
        return settler.level() instanceof ServerLevel level && Fuels.of(level, job.jobBlock()).contains(stack.getItem());
    }

    // ---------------------------------------------------------------- state

    /**
     * Leaving the JobBlock releases the claim; the fetched inputs go straight into the own drop-off while it is loaded
     * (the Settler Shell drops what is left at the settler).
     */
    @Override
    public void forget(BlockPos jobBlock) {
        if (settler.level() instanceof ServerLevel level && release(level, jobBlock)) {
            JobBlockSite.at(level, jobBlock).filter(site -> level.isLoaded(site.dropOff())).ifPresent(site -> {
                Stock dropOff = ClerkStorage.dropOff(level, site.dropOff());
                shell.workplace(jobBlock).buffer().deliver(stack -> stack.getCount() - dropOff.insert(stack).getCount());
            });
        }
        visit = null;
    }

    @Override
    public void restore(WorkSave.BuffersSnapshot snapshot) {
        // The Workplaces dropped their rounds; the claims are released at the next decision.
        releasePending = true;
    }

    @Override
    public void startCatchUp() {
        shell.jobs().forEach(job -> {
            shell.workplace(job.jobBlock()).skips().clear();
            shell.workplace(job.jobBlock()).alwaysSkips().clear();
        });
    }
}
