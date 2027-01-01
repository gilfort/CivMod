package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.BiomeBonus;
import com.gilfort.civmod.api.BiomePosition;
import com.gilfort.civmod.api.BlockingReason;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a settler keeps for one job at its JobBlock (vault {@code Systems/Resource Collection Jobs.md},
 * {@code Systems/JobBlock.md}): the buffer, the status shown in the job tab, the time a blocked job waits, the work
 * place of the day with its biome and biome bonuses and the scan lifecycle (requested, scanning, ready, rescanned per
 * day or when centre or radius change), and for a Producing Job the current {@link Round}, the requests skipped for a while and a pending trip to
 * the drop-off. The {@link ScanScheduler} is only used from here.
 * <p>
 * The {@link SettlerWork} holds one Workplace per JobBlock; forgetting the job drops the whole Workplace, so nothing of
 * it survives. Buffer, work place of the day (with the biome read there) and scan are saved with the settler
 * ({@link WorkSave.BuffersSnapshot}, the biome since #104); status, blocked time and the fractional production of the
 * {@link WorkRules}, the round and the skipped requests are not.
 */
final class Workplace {

    /** Ticks a blocked job waits before it is checked again. */
    static final int BLOCKED_RETRY = 600;
    /** Ticks between two looks at the supply of one innate recipe tool: an in-game hour. */
    static final long TOOL_CHECK_TICKS = 1000L;

    /** What a scan was made for; a different key triggers a rescan. */
    private record ScanKey(BlockPos center, int radius, long day) {
    }

    /** The biome read at a place (the work place or the JobBlock) for a day. */
    private record BiomeOfDay(long day, BlockPos place, ResourceKey<Biome> biome) {
    }

    /** The biome bonuses of a Job resolved at the {@link BiomeOfDay}. */
    private record BonusOfDay(long day, BlockPos place, Job job, BiomeBonus bonus) {
    }

    /** The base job factor of a Job read at its work place of a day ({@link StationExtras}). */
    private record FactorOfDay(long day, BlockPos place, Job job, double factor) {
    }

    /**
     * What the job decided or found for the day, not saved: replaced as a whole by {@link #clearSaved}, so no field is
     * forgotten.
     */
    private static final class Transient {
        /** Whether the last choice of the work place of the day found only places occupied by others. */
        private boolean noFreeWorkPlace;
        /** What the last request a Producing Job failed to start lacked of fuel, empty if it lacked inputs. */
        private Optional<Request.Missing> missingFuel = Optional.empty();
        /** The item "Missing materials" is about, and the one the own step missed last without a request. */
        private Optional<Item> missingItem = Optional.empty();
        private Optional<Item> missingOwnItem = Optional.empty();
        /** The further stations of the day a Producing Job works at in parallel to the work place of the day, each occupied. */
        private final List<BlockPos> parallelStations = new ArrayList<>();
        private long parallelDay = -1L;
        /** While short of parallel stations, no new search before this game time. */
        private long parallelSearchAt;
        /** The base job factor with the station extras at the work place of the day (read again after loading). */
        private @Nullable FactorOfDay factorOfDay;
        /** Whether a station of an innate recipe's own tag stands near the JobBlock, until the next search. */
        private final Map<TagKey<Block>, StationSeen> recipeStations = new HashMap<>();
        /** When a Producing Job looks at the supply of an innate recipe's tool next (live: game time, catch-up: the simulated clock). */
        private final Map<Ingredient, ToolCheck> toolChecks = new HashMap<>();
        /** The day a delivery after work found the drop-off full: it is not tried again that evening. */
        private long fullAfterWorkDay = -1L;
        /** How the settler moves around the work place of a day, null before the first plan of the work. */
        private @Nullable RoamingOfDay roaming;
    }

    /** The roaming of the work place of a day; a new day starts it anew. */
    private record RoamingOfDay(long day, Roaming roaming) {
    }

    /** The last look at the supply of an innate recipe's tool: whether the tool was missing, and when the next look is due. */
    private record ToolCheck(boolean missing, long next) {
    }

    /** The last search for an innate recipe's station: whether one was found, and until when that counts. */
    private record StationSeen(boolean found, long until) {
    }

    private final BlockPos jobBlock;
    private JobBuffer buffer = new JobBuffer();
    private JobStatus status = JobStatus.IDLE;
    /** What the status is about (e.g. "Collecting – <block>", a blocking reason; not saved). */
    private Optional<net.minecraft.network.chat.Component> statusSubject = Optional.empty();
    /** The icon of a blocking reason, for the problem bubble (not saved). */
    private Optional<Item> statusIcon = Optional.empty();
    private long blockedUntil;
    private @Nullable BlockPos workPlaceOfDay;
    private long workPlaceDay = -1L;
    /** The biome of the day's biome position, read once per day and place (saved with the work place of the day). */
    private @Nullable BiomeOfDay biomeOfDay;
    /** The biome bonuses resolved at {@link #biomeOfDay} (not saved: resolved again from the loaded files). */
    private @Nullable BonusOfDay bonusOfDay;
    private Transient dayState = new Transient();
    private @Nullable ScanResult scan;
    private @Nullable ScanKey scanKey;
    /** The items each resource type can give per tool kind, for the Max checks of every roll; cleared with the scan. */
    private final Map<DropKey, Set<Item>> dropped = new HashMap<>();
    /** The scan in flight; its result is only stored while it is still the pending one. */
    private @Nullable ScanKey scanning;
    /** Counts scan requests; a result whose request is no longer the latest (restored in between) is dropped. */
    private int scanRequest;
    private boolean catchUpEnded;
    /** Fractional production of the {@link WorkRules} between calls (not saved). */
    private double production;
    /** The round of a Producing Job (not saved). */
    private @Nullable Round round;
    /** Requests a Producing Job skips until a time (live: game time, catch-up: the simulated clock; not saved). */
    private final Map<UUID, Long> skips = new HashMap<>();
    /** Always-produce patterns a Producing Job skips until a time, by library slot (like {@link #skips}; not saved). */
    private final Map<Integer, Long> alwaysSkips = new HashMap<>();
    /** The library slot of the always-produce pattern worked last, -1 before the first (not saved). */
    private int alwaysSlot = -1;
    /** A Producing Job takes its buffer to the drop-off before the next round (not saved). */
    private boolean dropOffPending;
    /** The job's time window has closed and its work was ended (not saved). */
    private boolean closedForHours;

    /**
     * @param jobBlock the JobBlock position
     */
    Workplace(BlockPos jobBlock) {
        this.jobBlock = jobBlock;
    }

    // ---------------------------------------------------------------- production

    /**
     * @return the fractional production carried over by the {@link WorkRules} (0–1)
     */
    double production() {
        return production;
    }

    /**
     * @param production the fractional production to carry over
     */
    void setProduction(double production) {
        this.production = production;
    }

    // ---------------------------------------------------------------- producing round

    /**
     * @return the round of a Producing Job, null between rounds
     */
    @Nullable Round round() {
        return round;
    }

    /**
     * @param round the new round, null to end it
     */
    void setRound(@Nullable Round round) {
        this.round = round;
    }

    /**
     * @return the requests a Producing Job skips, with the time until which they are skipped (mutable)
     */
    Map<UUID, Long> skips() {
        return skips;
    }

    /**
     * @return the always-produce patterns a Producing Job skips, by library slot, with the time until which they are
     *         skipped (mutable)
     */
    Map<Integer, Long> alwaysSkips() {
        return alwaysSkips;
    }

    /**
     * @return the library slot of the always-produce pattern worked last, -1 before the first
     */
    int alwaysSlot() {
        return alwaysSlot;
    }

    /**
     * @param slot the library slot of the always-produce pattern worked now
     */
    void setAlwaysSlot(int slot) {
        alwaysSlot = slot;
    }

    /**
     * @return whether the buffer goes to the drop-off before the next round
     */
    boolean dropOffPending() {
        return dropOffPending;
    }

    /**
     * @param pending whether the buffer goes to the drop-off before the next round
     */
    void setDropOffPending(boolean pending) {
        dropOffPending = pending;
    }

    /** @return true the first time after the job's window was open: its work ends now */
    boolean closeHours() {
        boolean first = !closedForHours;
        closedForHours = true;
        return first;
    }

    /** The job's window is open. */
    void openHours() {
        closedForHours = false;
    }

    /**
     * @return what the last request the Producing Job failed to start lacked of fuel ("Missing: 1× Coal",
     *         {@link Request.Missing#ANY_FUEL}), empty if it lacked inputs
     */
    Optional<Request.Missing> missingFuel() {
        return dayState.missingFuel;
    }

    /**
     * @param missing what the last request the Producing Job failed to start lacked of fuel, empty if not fuel
     */
    void setMissingFuel(Optional<Request.Missing> missing) {
        dayState.missingFuel = missing;
    }

    /** @return the item a Producing Job waits for while its status is "Missing materials", if it knows one */
    Optional<Item> missingItem() {
        return dayState.missingItem;
    }

    /** @param item the item the Producing Job waits for now, empty if none */
    void setMissingItem(Optional<Item> item) {
        dayState.missingItem = item;
    }

    /** @return the item the own step lacked at its last look without a request (it does not look while it is skipped) */
    Optional<Item> missingOwnItem() {
        return dayState.missingOwnItem;
    }

    /** @param item the item the own step lacks without a request; the Job waits for it now */
    void setMissingOwnItem(Optional<Item> item) {
        dayState.missingOwnItem = item;
        dayState.missingItem = item;
    }

    /**
     * @param day the day
     * @return whether a delivery after work found the drop-off full on that day
     */
    boolean fullAfterWork(long day) {
        return dayState.fullAfterWorkDay == day;
    }

    /**
     * @param day the day a delivery after work found the drop-off full
     */
    void setFullAfterWork(long day) {
        dayState.fullAfterWorkDay = day;
    }

    /**
     * The further stations a Producing Job works at in parallel today (vault {@code Systems/Producing Jobs.md}); the
     * list starts empty on a new day.
     *
     * @param day the day
     * @return the stations (mutable; the caller keeps their occupation)
     */
    List<BlockPos> parallelStations(long day) {
        if (dayState.parallelDay != day) {
            dayState.parallelStations.clear();
            dayState.parallelDay = day;
            dayState.parallelSearchAt = 0L;
        }
        return dayState.parallelStations;
    }

    /**
     * @param gameTime the game time now
     * @return whether further parallel stations may be searched now
     */
    boolean parallelSearchDue(long gameTime) {
        return gameTime >= dayState.parallelSearchAt;
    }

    /**
     * @param gameTime the game time from which further parallel stations may be searched again
     */
    void setParallelSearchAt(long gameTime) {
        dayState.parallelSearchAt = gameTime;
    }

    /**
     * Whether a station of an innate recipe's own tag stands near the JobBlock (vault {@code Systems/Producing Jobs.md});
     * the search runs at most every {@value #BLOCKED_RETRY} ticks per tag.
     *
     * @param tag      the station tag
     * @param gameTime the time now (catch-up: the simulated clock)
     * @param search   the search around the JobBlock
     * @return whether one was found at the last search
     */
    boolean recipeStationNear(TagKey<Block> tag, long gameTime, BooleanSupplier search) {
        StationSeen seen = dayState.recipeStations.get(tag);
        if (seen == null || gameTime >= seen.until() || gameTime < seen.until() - BLOCKED_RETRY) {
            seen = new StationSeen(search.getAsBoolean(), gameTime + BLOCKED_RETRY);
            dayState.recipeStations.put(tag, seen);
        }
        return seen.found();
    }

    /**
     * Whether the supply of an innate recipe's tool is due for a look ({@link ProducingLoop}): at once when the tool went
     * from missing to at hand or back since the last look, else at most once per {@value #TOOL_CHECK_TICKS} ticks and
     * tool. A clock that went back (catch-up after live play) starts anew.
     *
     * @param tool     the recipe's tool
     * @param missing  whether the settler lacks the tool now
     * @param gameTime the time now (catch-up: the simulated clock)
     * @return whether to look now; the next look is due an hour later
     */
    boolean toolCheckDue(Ingredient tool, boolean missing, long gameTime) {
        ToolCheck last = dayState.toolChecks.get(tool);
        if (last != null && last.missing() == missing && gameTime < last.next() && gameTime >= last.next() - TOOL_CHECK_TICKS) {
            return false;
        }
        dayState.toolChecks.put(tool, new ToolCheck(missing, gameTime + TOOL_CHECK_TICKS));
        return true;
    }

    /**
     * Replaces the station an innate recipe used up ({@code station_after}). The block is no station any more, so the
     * station searches of the day and of the round are forgotten and the next pick marks the recipe "Needs a station
     * nearby".
     */
    void replaceStation(ServerLevel level, BlockPos station, BlockState after) {
        level.setBlockAndUpdate(station, after);
        dayState.recipeStations.clear();
        if (round != null) {
            round.forgetStations();
        }
    }

    // ---------------------------------------------------------------- buffer and status

    /**
     * @return the buffer of the job
     */
    JobBuffer buffer() {
        return buffer;
    }

    /**
     * @return the status of the job
     */
    JobStatus status() {
        return status;
    }

    /**
     * @param status the new status
     */
    void setStatus(JobStatus status) {
        this.status = status;
        this.statusSubject = Optional.empty();
        this.statusIcon = Optional.empty();
    }

    /**
     * @param status  the new status
     * @param subject what it is about
     */
    void setStatus(JobStatus status, net.minecraft.network.chat.Component subject) {
        this.status = status;
        this.statusSubject = Optional.of(subject);
        this.statusIcon = Optional.empty();
    }

    /**
     * @return what the status is about, if it names something
     */
    Optional<net.minecraft.network.chat.Component> statusSubject() {
        return statusSubject;
    }

    /**
     * Blocks the job for {@value #BLOCKED_RETRY} ticks with a status explaining why.
     *
     * @param status   the status
     * @param gameTime the game time now
     */
    void block(JobStatus status, long gameTime) {
        setStatus(status);
        blockedUntil = gameTime + BLOCKED_RETRY;
    }

    /**
     * Blocks the job for {@value #BLOCKED_RETRY} ticks with its profile's reason (status {@link JobStatus#BLOCKED}).
     *
     * @param reason   the reason
     * @param gameTime the game time now
     */
    void block(BlockingReason reason, long gameTime) {
        block(JobStatus.BLOCKED, gameTime);
        statusSubject = Optional.of(reason.text());
        statusIcon = reason.icon();
    }

    /**
     * @return the icon of the blocking reason while the status is {@link JobStatus#BLOCKED}, if it has one
     */
    Optional<Item> statusIcon() {
        return statusIcon;
    }

    /** Ends a block early: the next decision checks the job again. */
    void unblock() {
        blockedUntil = 0L;
    }

    /**
     * Forgets everything the job waits on at its Workplace: the block and the requests and patterns a Producing Job
     * skips. The next decision checks the job again ("Try again", vault {@code Systems/GUI.md}).
     */
    void forgetWaits() {
        unblock();
        skips.clear();
        alwaysSkips.clear();
    }

    /**
     * @param gameTime the game time now
     * @return whether the job still waits after being blocked
     */
    boolean isBlocked(long gameTime) {
        return blockedUntil > gameTime;
    }

    // ---------------------------------------------------------------- work place of the day and scan

    /**
     * The work place of the day: kept for the day while it is still a work place, otherwise chosen anew among the
     * JobBlock's work points (or by the job's own search); places occupied by other settlers are skipped
     * ({@link OccupiedPlaces}).
     *
     * @param level   the level
     * @param settler the settler
     * @param profile the job's profile
     * @param site    the JobBlock site
     * @param day     the day
     * @return the work place, null if there is none ({@link #noFreeWorkPlace} tells why)
     */
    @Nullable BlockPos workPlaceOfDay(ServerLevel level, Settler settler, ResourceCollectionProfile profile, JobBlockSite site, long day) {
        return workPlaceOfDay(level, settler, pos -> profile.isWorkPlace(level, pos), free -> profile.autoSearch(level, site.pos(), free), site, day);
    }

    /**
     * The work place of the day for any work place rule (a Producing Job's station). The place is occupied by the
     * settler for the day; a new place (the old one is no longer a work place, or another settler occupies it) moves
     * the occupation. Valid scroll work points that are all occupied leave the settler without a work place (no
     * auto-search then): the player chose where the job works.
     *
     * @param level       the level
     * @param settler     the settler
     * @param isWorkPlace whether a position is a work place of the job
     * @param autoSearch  the job's own search for a place that passes the given "free" test, used without a valid
     *                    scroll work point (may return null)
     * @param site        the JobBlock site
     * @param day         the day
     * @return the work place, null if there is none ({@link #noFreeWorkPlace} tells why)
     */
    @Nullable BlockPos workPlaceOfDay(ServerLevel level, Settler settler, Predicate<BlockPos> isWorkPlace,
            Function<Predicate<BlockPos>, @Nullable BlockPos> autoSearch, JobBlockSite site, long day) {
        Settlement settlement = site.settlement();
        UUID self = settler.getUUID();
        boolean[] occupiedSeen = new boolean[1];
        Predicate<BlockPos> free = pos -> {
            boolean isFree = OccupiedPlaces.isFreeFor(settlement, pos, self, day);
            occupiedSeen[0] |= !isFree;
            return isFree;
        };
        BlockPos current = workPlaceOfDay;
        if (current != null && workPlaceDay == day && isWorkPlace.test(current) && free.test(current)) {
            occupy(settlement, settler, current, day);
            dayState.noFreeWorkPlace = false;
            return current;
        }
        List<BlockPos> points = site.block().workPositions().stream().filter(isWorkPlace).toList();
        List<BlockPos> candidates = new ArrayList<>(points.stream().filter(free).toList());
        BlockPos chosen = points.isEmpty() ? autoSearch.apply(free)
                : candidates.isEmpty() ? null : candidates.get(level.getRandom().nextInt(candidates.size()));
        if (current != null && !current.equals(chosen)) {
            // The occupation moves with the work place (or ends without one).
            OccupiedPlaces.release(settlement, current, self);
        }
        dayState.noFreeWorkPlace = chosen == null && occupiedSeen[0];
        if (chosen != null) {
            workPlaceOfDay = chosen;
            workPlaceDay = day;
            occupy(settlement, settler, chosen, day);
        } else {
            workPlaceOfDay = null;
            workPlaceDay = -1L;
        }
        return chosen;
    }

    /**
     * The work place of the day that any number of settlers share (a Netherminer's portal): nothing is occupied. Kept
     * for the day while it is still a work place, else one of the JobBlock's work points, else the job's own search.
     *
     * @param level   the level
     * @param profile the job's profile
     * @param site    the JobBlock site
     * @param day     the day
     * @return the work place, null if there is none
     */
    @Nullable BlockPos sharedPlaceOfDay(ServerLevel level, ResourceCollectionProfile profile, JobBlockSite site, long day) {
        BlockPos current = workPlaceOfDay;
        if (current == null || workPlaceDay != day || !profile.isWorkPlace(level, current)) {
            List<BlockPos> points = site.block().workPositions().stream().filter(pos -> profile.isWorkPlace(level, pos)).toList();
            current = points.isEmpty() ? profile.autoSearch(level, site.pos()) : points.get(level.getRandom().nextInt(points.size()));
        }
        adoptWorkPlace(current, day);
        return current;
    }

    /**
     * Occupies a further place of the job for the day (a Producing Job's station of another recipe type).
     *
     * @param settlement the settlement of the JobBlock
     * @param settler    the settler
     * @param pos        the place
     * @param day        the day
     */
    void occupy(Settlement settlement, Settler settler, BlockPos pos, long day) {
        OccupiedPlaces.occupy(settlement, pos, settler.getUUID(), settler.getName().getString(), jobBlock, day);
    }

    /**
     * @return whether the last choice of the work place of the day found work places, but every one occupied by
     *         another settler ("No free work place" instead of "No work place")
     */
    boolean noFreeWorkPlace() {
        return dayState.noFreeWorkPlace;
    }

    /**
     * How the settler moves around the work place of the day (a {@link RoamingProfile}); kept for the day while the anchor
     * stays the same, started anew with a new day or work place, so every day begins at the work place.
     *
     * @param anchor the work place of the day
     * @param day    the day
     * @param create starts the roaming around the anchor
     * @return the roaming of the anchor
     */
    Roaming roamingAt(BlockPos anchor, long day, Supplier<Roaming> create) {
        RoamingOfDay current = dayState.roaming;
        if (current == null || current.day() != day || !current.roaming().anchor().equals(anchor)) {
            current = new RoamingOfDay(day, create.get());
            dayState.roaming = current;
        }
        return current.roaming();
    }

    /**
     * @param target where the settler stands now
     * @return the roaming started by the last plan, one that stands at the target if the work was forgotten since
     */
    Roaming roamingOrStanding(BlockPos target) {
        RoamingOfDay current = dayState.roaming;
        return current == null ? Roaming.standingAt(target) : current.roaming();
    }

    /**
     * Takes a work place of the day somebody else chose (a Laborer shares its JobBlock's place, it occupies nothing).
     *
     * @param place the work place, null if there is none
     * @param day   the day
     */
    void adoptWorkPlace(@Nullable BlockPos place, long day) {
        dayState.noFreeWorkPlace = false;
        workPlaceOfDay = place;
        workPlaceDay = place == null ? -1L : day;
    }

    /**
     * Takes the scan the JobBlock kept of its Job (its employee's) when this Workplace has none yet and none runs.
     *
     * @param saved the kept scan
     */
    void adoptScan(SavedScan saved) {
        if (scan == null && scanning == null) {
            restoreScan(saved);
        }
    }

    /**
     * The biome bonuses acting on the job today ({@link BiomeBonuses#today}). The biome of the Job's biome position is
     * read once per day and place and kept for that day: a biome change at the place or a data reload takes effect with
     * the next day's choice. A work place chosen anew during the day (the old one is no longer a work place) reads its
     * own biome.
     *
     * @param level the level
     * @param job   the Job held at the JobBlock
     * @return the bonuses ({@link BiomeBonus#NONE} while no work place is chosen)
     */
    BiomeBonus biomeBonus(ServerLevel level, Job job) {
        BiomePosition position = BiomeBonuses.position(job);
        BlockPos place = switch (position) {
            case NONE -> null;
            case JOB_BLOCK -> jobBlock;
            case WORK_PLACE -> workPlaceOfDay;
        };
        if (place == null) {
            return BiomeBonus.NONE;
        }
        long day = position == BiomePosition.JOB_BLOCK ? DayClock.day(level) : workPlaceDay;
        BonusOfDay cached = bonusOfDay;
        if (cached != null && cached.day() == day && cached.job() == job && cached.place().equals(place)) {
            return cached.bonus();
        }
        BiomeBonus bonus = BiomeBonuses.resolve(job, biome(level, place, day));
        bonusOfDay = new BonusOfDay(day, place, job, bonus);
        return bonus;
    }

    /**
     * The base job factor acting on the job today ({@link StationExtras}): read at the work place of the day once per
     * day and place and kept for that day, so a station extra placed or removed during the day takes effect with the
     * next day's choice. A work place chosen anew during the day reads its own surroundings.
     *
     * @param level the level
     * @param job   the Job held at the JobBlock
     * @return the base job factor (the Job's own while no work place is chosen)
     */
    double jobFactor(ServerLevel level, Job job) {
        fixJobFactorOfDay(level, job);
        FactorOfDay fixed = dayState.factorOfDay;
        return workPlaceOfDay == null || fixed == null ? job.jobFactor() : fixed.factor();
    }

    /**
     * Reads the station extras around the work place of the day now and keeps the base job factor for the rest of the
     * day ({@link #jobFactor}); called when the work place of the day is chosen. Nothing happens without one.
     *
     * @param level the level
     * @param job   the Job held at the JobBlock
     */
    void fixJobFactorOfDay(ServerLevel level, Job job) {
        BlockPos place = workPlaceOfDay;
        FactorOfDay cached = dayState.factorOfDay;
        if (place != null && (cached == null || cached.day() != workPlaceDay || cached.job() != job || !cached.place().equals(place))) {
            dayState.factorOfDay = new FactorOfDay(workPlaceDay, place, job, StationExtras.jobFactor(level, job, place));
        }
    }

    /** The biome of a place for a day: the one read (or restored) for that day and place, else the place's biome now. */
    private Holder<Biome> biome(ServerLevel level, BlockPos place, long day) {
        BiomeOfDay known = biomeOfDay;
        if (known != null && known.day() == day && known.place().equals(place)) {
            Optional<Holder.Reference<Biome>> restored = level.registryAccess().lookupOrThrow(Registries.BIOME).get(known.biome());
            if (restored.isPresent()) {
                return restored.get();
            }
        }
        Holder<Biome> biome = level.getBiome(place);
        biomeOfDay = biome.unwrapKey().map(key -> new BiomeOfDay(day, place, key)).orElse(null);
        return biome;
    }

    /**
     * Requests a scan around the work place unless the current or pending one was made for the same centre, radius
     * and (for daily scans) day.
     *
     * @param level   the level
     * @param profile the job's profile
     * @param site    the JobBlock site
     * @param poi     the work place of the day
     * @param day     the day
     * @param dayTime the time of day
     */
    void ensureScan(ServerLevel level, Job job, ResourceCollectionProfile profile, JobBlockSite site, BlockPos poi, long day, long dayTime) {
        // A portal marked for a Netherminer is no centre of another Job's scan.
        List<BlockPos> points = site.block().workPositions().stream()
                .filter(pos -> !level.isLoaded(pos) || !level.getBlockState(pos).is(Blocks.NETHER_PORTAL)).toList();
        ScanKey key = new ScanKey(profile.scanCenter(site.pos(), points, poi), profile.scanRadius(site.level()),
                profile.rescanDaily() ? day : -1L);
        if (key.equals(scanKey) || scanning != null) {
            return;
        }
        scanning = key;
        int request = ++scanRequest;
        // Spread daily scans over the first real minute of the workday; later starts (e.g. after loading) begin at once.
        long delay = profile.rescanDaily() && dayTime < SettlerWork.SCAN_SPREAD_TICKS ? level.getRandom().nextInt(SettlerWork.SCAN_SPREAD_TICKS) : 0;
        ScanScheduler.submit(level, profile.createScan(key.center(), key.radius()), delay, result -> {
            // Only the pending scan lands (not one from before a restore); a scan of a forgotten job lands in its
            // dropped Workplace, which nothing reads.
            if (request != scanRequest) {
                return;
            }
            scan = result;
            scanKey = key;
            scanning = null;
            dropped.clear();
            // The JobBlock keeps the latest scan per Job for its Found tab.
            SavedScan.of(jobBlock, key.center(), key.radius(), key.day(), result)
                    .ifPresent(saved -> JobAssignments.rememberScan(SettlementData.get(level), jobBlock, job, saved));
        });
    }

    /** What a dropped item depends on: the resource type and the tool's item and enchantments (not its damage). */
    private record DropKey(Identifier type, Item tool, ItemEnchantments enchantments) {
    }

    /**
     * The items a resource type can give with a tool ({@link ResourceCollectionProfile#droppedItems}), computed once per scan and tool kind:
     * the Max checks ask for it on every production roll.
     *
     * @param level   the level
     * @param profile the job's profile
     * @param pos     where the resource is mined
     * @param type    the resource type
     * @param tool    the tool
     * @return the items it can give
     */
    Set<Item> dropped(ServerLevel level, ResourceCollectionProfile profile, BlockPos pos, Identifier type, ItemStack tool) {
        DropKey key = new DropKey(type, tool.getItem(), tool.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY));
        Set<Item> items = dropped.get(key);
        if (items == null) {
            items = profile.droppedItems(level, pos, type, tool);
            dropped.put(key, items);
        }
        return items;
    }

    /**
     * @return the latest scan result, null before the first scan is ready
     */
    @Nullable ScanResult scan() {
        return scan;
    }

    /**
     * @param profile the job's profile
     * @return whether the latest scan holds no resources for the job and no newer scan is on its way
     */
    boolean noResources(ResourceCollectionProfile profile) {
        return scan != null && !profile.hasResources(scan) && scanning == null;
    }

    // ---------------------------------------------------------------- catch-up

    /**
     * @param ended whether the job is over for the rest of the catch-up run
     */
    void setCatchUpEnded(boolean ended) {
        catchUpEnded = ended;
    }

    /**
     * @return whether the job is over for the rest of the catch-up run
     */
    boolean catchUpEnded() {
        return catchUpEnded;
    }

    // ---------------------------------------------------------------- persistence

    /**
     * @return the saved form of the work place of the day, empty if none was chosen
     */
    Optional<WorkSave.WorkPlaceEntry> savedWorkPlace() {
        BlockPos current = workPlaceOfDay;
        if (current == null) {
            return Optional.empty();
        }
        BiomeOfDay biome = biomeOfDay;
        Optional<ResourceKey<Biome>> read = biome != null && biome.day() == workPlaceDay && biome.place().equals(current)
                ? Optional.of(biome.biome()) : Optional.empty();
        return Optional.of(new WorkSave.WorkPlaceEntry(jobBlock, current, workPlaceDay, read));
    }

    /**
     * @return the saved form of the scan, empty if there is none (or its result type is not saved)
     */
    Optional<SavedScan> savedScan() {
        ScanResult result = scan;
        ScanKey key = scanKey;
        return result == null || key == null ? Optional.empty() : SavedScan.of(jobBlock, key.center(), key.radius(), key.day(), result);
    }

    /**
     * Drops the saved parts (buffer, work place of the day, scan) before a restore, the scan in flight (its result is
     * ignored when it arrives, and the next plan asks for a scan again if the restored one does not fit) and the round
     * (its claim is released by the Producing loop).
     */
    void clearSaved() {
        round = null;
        skips.clear();
        alwaysSkips.clear();
        alwaysSlot = -1;
        dropOffPending = false;
        // Its occupations were released by the Settler Shell.
        dayState = new Transient();
        buffer = new JobBuffer();
        workPlaceOfDay = null;
        workPlaceDay = -1L;
        biomeOfDay = null;
        bonusOfDay = null;
        scan = null;
        scanKey = null;
        scanning = null;
        scanRequest++;
        dropped.clear();
    }

    /**
     * Forgets everything of the Job worked here but the buffer (a Laborer's block got another Job): the work place of
     * the day, the scan and what came with them.
     */
    void forgetWork() {
        JobBuffer kept = buffer;
        clearSaved();
        buffer = kept;
    }

    /**
     * @param saved the saved buffer
     */
    void restoreBuffer(JobBuffer saved) {
        buffer = saved;
    }

    /**
     * @param saved the saved work place of the day
     */
    void restoreWorkPlace(WorkSave.WorkPlaceEntry saved) {
        workPlaceOfDay = saved.poi();
        workPlaceDay = saved.day();
        // The day's biome stays (a reload on the same day keeps it); the bonuses are resolved again from the loaded files.
        biomeOfDay = saved.biome().map(biome -> new BiomeOfDay(saved.day(), saved.poi(), biome)).orElse(null);
        bonusOfDay = null;
        dayState.factorOfDay = null;
    }

    /**
     * @param saved the saved scan
     */
    void restoreScan(SavedScan saved) {
        scan = saved.result();
        scanKey = new ScanKey(saved.center(), saved.radius(), saved.day());
        dropped.clear();
    }
}
