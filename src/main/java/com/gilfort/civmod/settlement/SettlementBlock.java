package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCraftingRecipe;
import com.gilfort.civmod.job.SavedScan;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.mission.MissionOffer;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * A JobBlock as recorded by its settlement, including its work points and the assigned settlers with their Job
 * (vault {@code Systems/Scroll of Assignment.md}); places per Job in {@link JobPlaces}, the Station Types slots in
 * {@link StationTypes}, one pattern {@link Library} per Producing Job. The Mission Board keeps its daily
 * {@link MissionOffer}.
 */
public final class SettlementBlock implements BorderBlock {

    /**
     * A settler working a JobBlock.
     *
     * @param id   the settler UUID
     * @param name the settler name (for display while it is unloaded)
     * @param job  the Job it holds at this block ({@link JobPlaces})
     * @param window the hours it works that Job in ({@link com.gilfort.civmod.npc.SettlerJob#window}), kept here as well
     *               so that a counter knows them while the settler is unloaded
     */
    public record Assignee(UUID id, String name, Job job, Optional<TimeWindow> window) {

        /**
         * @param first the first day time of a span
         * @param last  the day time the span ends
         * @return whether it works the Job at some time in the span
         */
        public boolean worksWithin(long first, long last) {
            return window.map(hours -> hours.overlaps(first, last)).orElse(true);
        }

        /** An assignee without a window. */
        public Assignee(UUID id, String name, Job job) {
            this(id, name, job, Optional.empty());
        }

        /** Network codec. */
        public static final StreamCodec<ByteBuf, Assignee> STREAM_CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Assignee::id,
                net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8, Assignee::name,
                Job.STREAM_CODEC, Assignee::job,
                net.minecraft.network.codec.ByteBufCodecs.optional(TimeWindow.STREAM_CODEC), Assignee::window,
                Assignee::new);
    }

    /**
     * An assignee as saved; saves before JobBlocks offered several Jobs have no Job (read as the block's Job).
     *
     * @param id   the settler UUID
     * @param name the settler name
     * @param job  the Job it holds at this block
     */
    private record SavedAssignee(UUID id, String name, Optional<Job> job, Optional<TimeWindow> window) {

        static final Codec<SavedAssignee> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                UUIDUtil.CODEC.fieldOf("id").forGetter(SavedAssignee::id),
                Codec.STRING.fieldOf("name").forGetter(SavedAssignee::name),
                Job.CODEC.optionalFieldOf("job").forGetter(SavedAssignee::job),
                TimeWindow.CODEC.optionalFieldOf("window").forGetter(SavedAssignee::window)
        ).apply(instance, SavedAssignee::new));

        static SavedAssignee of(Assignee assignee) {
            return new SavedAssignee(assignee.id(), assignee.name(), Optional.of(assignee.job()), assignee.window());
        }
    }

    /**
     * The stand spot a Clerk uses in one half of a day.
     *
     * @param period the half day it was picked for ({@code day * 2}, {@code + 1} from 12:00)
     * @param index  the index into the stand spots
     */
    public record SpotOfDay(long period, int index) {

        /** No spot picked yet. */
        public static final SpotOfDay NONE = new SpotOfDay(Long.MIN_VALUE, -1);

        /** Save codec. */
        public static final Codec<SpotOfDay> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.fieldOf("period").forGetter(SpotOfDay::period),
                Codec.INT.fieldOf("index").forGetter(SpotOfDay::index)
        ).apply(instance, SpotOfDay::new));
    }

    /**
     * The Clerk's fields, grouped for the save codec (saved flat, next to the other fields).
     *
     * @param storage    the linked containers
     * @param standSpots the stand spots
     * @param spotOfDay  the stand spot of the current half day
     * @param stockRules the stock rules
     * @param served     the Served Clerks of a Warehouse, in linking order
     * @param ledgers    the Ledgers used on the block (9 more rule slots each)
     * @param orders     the Delivery Orders
     * @param autoSupply whether the settlers of the JobBlocks this Clerk belongs to get tools, food and clothing from the settlement
     * @param toolPreference whether that supply takes and orders the best or the smallest tool
     */
    private record ClerkFields(List<BlockPos> storage, List<WorkPoint> standSpots, SpotOfDay spotOfDay, List<StockRule> stockRules,
            List<BlockPos> served, int ledgers, DeliveryOrders.Saved orders, boolean autoSupply, ToolPreference toolPreference) {

        static final MapCodec<ClerkFields> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                BlockPos.CODEC.listOf().optionalFieldOf("storage", List.of()).forGetter(ClerkFields::storage),
                WorkPoint.CODEC.listOf().optionalFieldOf("stand_spots", List.of()).forGetter(ClerkFields::standSpots),
                SpotOfDay.CODEC.optionalFieldOf("spot_of_day", SpotOfDay.NONE).forGetter(ClerkFields::spotOfDay),
                StockRule.CODEC.listOf().optionalFieldOf("stock_rules", List.of()).forGetter(ClerkFields::stockRules),
                BlockPos.CODEC.listOf().optionalFieldOf("served_clerks", List.of()).forGetter(ClerkFields::served),
                Codec.INT.optionalFieldOf("ledgers", 0).forGetter(ClerkFields::ledgers),
                DeliveryOrders.Saved.CODEC.optionalFieldOf("delivery_orders", DeliveryOrders.Saved.NONE).forGetter(ClerkFields::orders),
                // The key keeps its old name from when the switch covered tools only, so existing worlds keep their value.
                Codec.BOOL.optionalFieldOf("auto_tool_supply", true).forGetter(ClerkFields::autoSupply),
                ToolPreference.CODEC.optionalFieldOf("tool_preference", ToolPreference.BEST).forGetter(ClerkFields::toolPreference)
        ).apply(instance, ClerkFields::new));

        static final ClerkFields NONE = new ClerkFields(List.of(), List.of(), SpotOfDay.NONE, List.of(), List.of(), 0, DeliveryOrders.Saved.NONE, true,
                ToolPreference.BEST);
    }

    /**
     * The state line of a Producing JobBlock's Patterns tab (vault {@code Systems/Producing Jobs.md}): shown until the
     * library is next edited (a pattern put, toggled or cleared) or replaced by a newer notice; not saved.
     */
    public sealed interface Notice {

        /**
         * A new pattern stayed unchecked because the checkmark limit was reached.
         *
         * @param limit the limit
         */
        record AtLimit(int limit) implements Notice {
        }

        /**
         * Checkmarks were removed because the checkmark limit dropped.
         *
         * @param removed how many checkmarks were removed
         * @param limit   the new limit
         */
        record Trimmed(int removed, int limit) implements Notice {
        }
    }

    /**
     * The pattern library of one Producing Job at this JobBlock (vault {@code Systems/Producing Jobs.md}): its patterns
     * by slot, the checkmark limit of the settler last seen working it and the Patterns tab's state line (not saved).
     */
    public static final class Library {

        private final List<Pattern> patterns = new ArrayList<>();
        private int checkLimit = Patterns.BASE_CHECKMARKS;
        /** The points the Composter kept toward its next bone meal, in hundredths (0 for other Jobs). */
        private int restPoints;
        /** Whether the Enchanter's book making is switched off at this JobBlock (false for other Jobs). */
        private boolean booksOff;
        private Optional<Notice> notice = Optional.empty();
        /** The checkmark limit each settler working this library last reported (the best one counts). */
        private final Map<UUID, Integer> workerLimits = new HashMap<>();
        /** What the innate recipes a settler last skipped need, by recipe id (not saved). */
        private Map<ResourceKey<Recipe<?>>, Component> needs = Map.of();
        /** The innate recipe list the patterns were last laid out from, compared by identity (not saved). */
        private @Nullable List<RecipeHolder<JobCraftingRecipe>> innateLaidOut;

        /**
         * @return the checkmark limit each settler working this library last reported, by settler
         */
        Map<UUID, Integer> workerLimits() {
            return workerLimits;
        }

        /**
         * @return the patterns, by slot (read-only)
         */
        public List<Pattern> patterns() {
            return Collections.unmodifiableList(patterns);
        }

        List<Pattern> mutablePatterns() {
            return patterns;
        }

        /**
         * @return the checkmark limit of the best settler working this library, as last applied
         */
        public int checkLimit() {
            return checkLimit;
        }

        void setCheckLimit(int checkLimit) {
            this.checkLimit = checkLimit;
        }

        int restPoints() {
            return restPoints;
        }

        void setRestPoints(int restPoints) {
            this.restPoints = restPoints;
        }

        boolean booksOff() {
            return booksOff;
        }

        void setBooksOff(boolean booksOff) {
            this.booksOff = booksOff;
        }

        /**
         * @return the Patterns tab's state line: a new pattern left unchecked at the limit, or the checkmarks removed by a
         *         dropped limit; shown until the library is next edited (not saved)
         */
        public Optional<Notice> notice() {
            return notice;
        }

        void setNotice(Optional<Notice> notice) {
            this.notice = notice;
        }

        /**
         * @return the innate recipes a settler last had to skip, with what they need ("Needs Shears", "Needs a station
         *         nearby: Water Cauldron"), by recipe id (read-only; not saved)
         */
        public Map<ResourceKey<Recipe<?>>, Component> needs() {
            return Collections.unmodifiableMap(needs);
        }

        void setNeeds(Map<ResourceKey<Recipe<?>>, Component> needs) {
            this.needs = Map.copyOf(needs);
        }

        /**
         * @return the innate recipe list the patterns were last laid out from ({@link Patterns#syncInnate}), null before
         *         the first layout
         */
        @Nullable List<RecipeHolder<JobCraftingRecipe>> innateLaidOut() {
            return innateLaidOut;
        }

        void setInnateLaidOut(List<RecipeHolder<JobCraftingRecipe>> recipes) {
            this.innateLaidOut = recipes;
        }
    }

    /**
     * A library as saved.
     *
     * @param job        the Job it belongs to
     * @param patterns   its patterns
     * @param checkLimit its checkmark limit
     * @param workers    the checkmark limit each settler working it last reported
     * @param restPoints the points the Composter kept, in hundredths (0 for other Jobs)
     * @param booksOff   whether the Enchanter's book making is switched off
     */
    private record SavedLibrary(Job job, List<Pattern> patterns, int checkLimit, Map<UUID, Integer> workers, int restPoints, boolean booksOff) {

        static final Codec<SavedLibrary> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Job.CODEC.fieldOf("job").forGetter(SavedLibrary::job),
                Pattern.CODEC.listOf().optionalFieldOf("patterns", List.of()).forGetter(SavedLibrary::patterns),
                Codec.INT.optionalFieldOf("check_limit", Patterns.BASE_CHECKMARKS).forGetter(SavedLibrary::checkLimit),
                Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.INT).optionalFieldOf("workers", Map.of()).forGetter(SavedLibrary::workers),
                Codec.INT.optionalFieldOf("rest_points", 0).forGetter(SavedLibrary::restPoints),
                Codec.BOOL.optionalFieldOf("books_off", false).forGetter(SavedLibrary::booksOff)
        ).apply(instance, SavedLibrary::new));
    }

    /**
     * The Producing fields, grouped for the save codec (saved flat, next to the other fields). The one shared library
     * saved before Station Types ({@code patterns}) is dropped on load; a library of a Job that no longer exists drops
     * every library of the block.
     *
     * @param libraries     the pattern library per Job
     * @param byDeliveryman whether Deliverymen carry the results ("Delivery: Deliveryman"), else the producer itself
     * @param fuel          the fuel list of the Fuel tab in priority order, empty while the player never changed it
     *                      (the Job's default list then)
     */
    private record ProducingFields(List<SavedLibrary> libraries, boolean byDeliveryman, Optional<List<Item>> fuel) {

        static final MapCodec<ProducingFields> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                SavedLibrary.CODEC.listOf().lenientOptionalFieldOf("libraries", List.of()).forGetter(ProducingFields::libraries),
                Codec.BOOL.optionalFieldOf("by_deliveryman", false).forGetter(ProducingFields::byDeliveryman),
                BuiltInRegistries.ITEM.byNameCodec().listOf().lenientOptionalFieldOf("fuel").forGetter(ProducingFields::fuel)
        ).apply(instance, ProducingFields::new));

        static final ProducingFields NONE = new ProducingFields(List.of(), false, Optional.empty());
    }

    /**
     * The Found tab state of one Resource Collection Job of the JobBlock, as saved.
     *
     * @param job      the Job
     * @param excluded the found resource types excluded by the player (kept when a scan no longer finds them)
     * @param scan     the last scan of a settler working the JobBlock in that Job (the Found tab without a settler)
     */
    private record SavedFound(Job job, List<Identifier> excluded, Optional<SavedScan> scan) {

        static final Codec<SavedFound> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Job.CODEC.fieldOf("job").forGetter(SavedFound::job),
                Identifier.CODEC.listOf().optionalFieldOf("excluded", List.of()).forGetter(SavedFound::excluded),
                SavedScan.CODEC.optionalFieldOf("scan").forGetter(SavedFound::scan)
        ).apply(instance, SavedFound::new));
    }

    /**
     * The settings of a JobBlock's places, grouped for the save codec (saved flat, next to the other fields). The
     * exclusions and the scan saved before the Found tab was kept per Job ({@code excluded}, {@code found_scan}) are
     * read as the Base Job's; a Job that no longer exists drops the Found tab state of every Job.
     *
     * @param autoAssign the Jobs whose free places jobless settlers take by themselves
     * @param legacyExcluded the exclusions of an older save (read only)
     * @param legacyScan the scan of an older save (read only)
     * @param stationTypes the unlock items in the Station Types slots, by slot ({@link Items#AIR}: empty)
     * @param found      the Found tab state per Resource Collection Job
     * @param centerRace the race of a Center Block, empty for every other JobBlock
     * @param soundCenter the Sound center of a Stage, empty for every other JobBlock and while the Stage block is the center
     * @param treasure   whether a Fisherman may catch treasure
     * @param guard      the mode and the picks of a Guard Post
     * @param infirmary  the beds and the heal pool of an Infirmary, nothing for every other JobBlock
     * @param apprentices the settlers on the apprentice places
     * @param studyOff   the study materials switched off at a Researcher's desk
     */
    private record PlaceFields(List<Job> autoAssign, List<Identifier> legacyExcluded, Optional<SavedScan> legacyScan, List<Item> stationTypes,
            List<SavedFound> found, Optional<Identifier> centerRace, Optional<BlockPos> soundCenter, boolean treasure,
            GuardPost.Saved guard, InfirmaryState infirmary, List<Apprentice> apprentices, List<Item> studyOff,
            List<Identifier> boardUpgrades) {

        static final MapCodec<PlaceFields> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Job.CODEC.listOf().optionalFieldOf("auto_assign", List.of()).forGetter(PlaceFields::autoAssign),
                Identifier.CODEC.listOf().optionalFieldOf("excluded", List.of()).forGetter(PlaceFields::legacyExcluded),
                SavedScan.CODEC.optionalFieldOf("found_scan").forGetter(PlaceFields::legacyScan),
                BuiltInRegistries.ITEM.byNameCodec().listOf().lenientOptionalFieldOf("station_types", List.of()).forGetter(PlaceFields::stationTypes),
                SavedFound.CODEC.listOf().lenientOptionalFieldOf("found", List.of()).forGetter(PlaceFields::found),
                Identifier.CODEC.optionalFieldOf("center_race").forGetter(PlaceFields::centerRace),
                BlockPos.CODEC.optionalFieldOf("sound_center").forGetter(PlaceFields::soundCenter),
                Codec.BOOL.optionalFieldOf("treasure", true).forGetter(PlaceFields::treasure),
                GuardPost.Saved.CODEC.optionalFieldOf("guard", GuardPost.Saved.NONE).forGetter(PlaceFields::guard),
                InfirmaryState.CODEC.optionalFieldOf("infirmary", InfirmaryState.NONE).forGetter(PlaceFields::infirmary),
                Apprentice.CODEC.listOf().lenientOptionalFieldOf("apprentices", List.of()).forGetter(PlaceFields::apprentices),
                BuiltInRegistries.ITEM.byNameCodec().listOf().lenientOptionalFieldOf("study_off", List.of()).forGetter(PlaceFields::studyOff),
                Identifier.CODEC.listOf().optionalFieldOf("board_upgrades", List.of()).forGetter(PlaceFields::boardUpgrades)
        ).apply(instance, PlaceFields::new));

        static final PlaceFields NONE = new PlaceFields(List.of(), List.of(), Optional.empty(), List.of(), List.of(), Optional.empty(), Optional.empty(), true,
                GuardPost.Saved.NONE, InfirmaryState.NONE, List.of(), List.of(), List.of());
    }

    /**
     * What the JobBlock keeps for the Found tab section of one Resource Collection Job (vault
     * {@code Systems/Resource Collection Jobs.md}): its exclusions and its last scan.
     */
    private static final class FoundState {

        private final Set<Identifier> excluded = new HashSet<>();
        private Optional<SavedScan> scan = Optional.empty();
    }

    /** Maximum number of work POIs per JobBlock. */
    public static final int MAX_WORK_POINTS = 8;

    /** Save codec. */
    public static final Codec<SettlementBlock> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(SettlementBlock::pos),
            Job.CODEC.fieldOf("job").forGetter(SettlementBlock::jobType),
            Codec.INT.fieldOf("level").forGetter(SettlementBlock::level),
            Codec.BOOL.fieldOf("connected").forGetter(SettlementBlock::connected),
            WorkPoint.WITH_OLD_SAVES_CODEC.listOf().optionalFieldOf("work", List.of()).forGetter(SettlementBlock::workPoints),
            BlockPos.CODEC.optionalFieldOf("collect").forGetter(SettlementBlock::collect),
            BlockPos.CODEC.optionalFieldOf("drop_off").forGetter(SettlementBlock::dropOff),
            SavedAssignee.CODEC.listOf().optionalFieldOf("assignees", List.of())
                    .forGetter(block -> block.assignees.stream().map(SavedAssignee::of).toList()),
            // Saves before the Mission Board stored one assignee; read only.
            UUIDUtil.CODEC.optionalFieldOf("assignee").forGetter(block -> Optional.empty()),
            Codec.STRING.optionalFieldOf("assignee_name").forGetter(block -> Optional.empty()),
            Codec.BOOL.optionalFieldOf("collect_leaves", false).forGetter(SettlementBlock::collectLeaves),
            MissionOffer.CODEC.optionalFieldOf("mission_offer", MissionOffer.EMPTY).forGetter(SettlementBlock::missionOffer),
            ClerkFields.MAP_CODEC.forGetter(SettlementBlock::clerkFields),
            ProducingFields.MAP_CODEC.forGetter(SettlementBlock::producingFields),
            BlockPos.CODEC.optionalFieldOf("home_clerk").forGetter(SettlementBlock::homeClerk),
            PlaceFields.MAP_CODEC.forGetter(SettlementBlock::placeFields)
    ).apply(instance, SettlementBlock::new));

    private final BlockPos pos;
    private final Job jobType;
    private int level;
    private boolean connected;
    /** The race of a Center Block, empty for every other JobBlock (vault {@code Systems/Settlement.md}). */
    private Optional<Identifier> centerRace;
    /** The Sound center of a Stage (vault {@code Systems/Entertainment.md}); empty: the Stage block itself. */
    private Optional<BlockPos> soundCenter;
    private final List<WorkPoint> workPoints = new ArrayList<>();
    private Optional<BlockPos> collect;
    private Optional<BlockPos> dropOff;
    private final List<Assignee> assignees = new ArrayList<>();
    private final List<Apprentice> apprentices = new ArrayList<>();
    private boolean collectLeaves;
    private boolean treasure = true;
    /** The study materials switched off at a Researcher's desk (vault {@code Jobs/Researcher.md}). */
    private final Set<Item> studyOff = new LinkedHashSet<>();
    /** The mode and the picks of a Guard Post (vault {@code Jobs/Guard.md}); plain defaults for every other JobBlock. */
    private final GuardPost guard;
    /** What an Infirmary keeps (vault {@code Jobs/Doctor.md}); {@link InfirmaryState#NONE} for every other JobBlock. */
    private InfirmaryState infirmary;
    private MissionOffer missionOffer;
    private Set<Identifier> boardUpgrades;
    private final List<BlockPos> storage = new ArrayList<>();
    private final List<WorkPoint> standSpots = new ArrayList<>();
    private SpotOfDay spotOfDay;
    private final List<StockRule> stockRules = new ArrayList<>();
    private int ledgers;
    private boolean autoSupply = true;
    private ToolPreference toolPreference = ToolPreference.BEST;
    private final DeliveryOrders orders;
    private final List<BlockPos> served = new ArrayList<>();
    private Optional<BlockPos> homeClerk;
    private final Map<Job, Library> libraries = new LinkedHashMap<>();
    private boolean byDeliveryman;
    private Optional<List<Item>> fuel;
    private final Map<Job, FoundState> found = new LinkedHashMap<>();
    private final Set<Job> autoAssign = new LinkedHashSet<>();
    private final List<Item> stationTypes = new ArrayList<>(Collections.nCopies(StationTypes.SLOTS, Items.AIR));

    /**
     * @param pos       the block position
     * @param jobType   the offered job
     * @param level     the JobBlock level
     * @param connected whether the block is connected to the settlement chain
     */
    public SettlementBlock(BlockPos pos, Job jobType, int level, boolean connected) {
        this(pos, jobType, level, connected, List.of(), Optional.empty(), Optional.empty(), List.of(), Optional.empty(), Optional.empty(), false,
                MissionOffer.EMPTY, ClerkFields.NONE, ProducingFields.NONE, Optional.empty(), PlaceFields.NONE);
    }

    /**
     * @param pos     the block position
     * @param jobType the offered job
     * @param level   the JobBlock level
     * @param race    the race of the Center Block
     * @return a connected Center Block
     */
    static SettlementBlock center(BlockPos pos, Job jobType, int level, Identifier race) {
        SettlementBlock block = new SettlementBlock(pos, jobType, level, true);
        block.centerRace = Optional.of(race);
        return block;
    }

    private SettlementBlock(BlockPos pos, Job jobType, int level, boolean connected, List<WorkPoint> workPoints,
            Optional<BlockPos> collect, Optional<BlockPos> dropOff, List<SavedAssignee> assignees, Optional<UUID> legacyAssignee,
            Optional<String> legacyAssigneeName, boolean collectLeaves, MissionOffer missionOffer, ClerkFields clerk,
            ProducingFields producing, Optional<BlockPos> homeClerk, PlaceFields place) {
        this.pos = pos.immutable();
        this.jobType = jobType;
        this.level = SettlementRules.clampLevel(level);
        this.connected = connected;
        this.workPoints.addAll(workPoints);
        this.collect = collect;
        this.dropOff = dropOff;
        assignees.forEach(saved -> this.assignees.add(new Assignee(saved.id(), saved.name(), saved.job().orElse(jobType), saved.window())));
        legacyAssignee.filter(id -> assignees.isEmpty())
                .ifPresent(id -> this.assignees.add(new Assignee(id, legacyAssigneeName.orElse("?"), jobType)));
        this.collectLeaves = collectLeaves;
        this.missionOffer = missionOffer;
        this.storage.addAll(clerk.storage());
        this.standSpots.addAll(clerk.standSpots());
        this.spotOfDay = clerk.spotOfDay();
        // One rule per item and Clerk: an older save may hold more; the first one stays.
        Set<ItemKey> ruled = new HashSet<>();
        clerk.stockRules().stream().filter(rule -> ruled.add(rule.item())).forEach(this.stockRules::add);
        this.served.addAll(clerk.served());
        this.ledgers = Math.clamp(clerk.ledgers(), 0, SettlementRules.MAX_LEDGERS);
        this.autoSupply = clerk.autoSupply();
        this.toolPreference = clerk.toolPreference();
        this.orders = new DeliveryOrders(clerk.orders());
        this.homeClerk = homeClerk;
        producing.libraries().forEach(saved -> {
            Library library = library(saved.job());
            library.mutablePatterns().addAll(saved.patterns());
            library.setCheckLimit(saved.checkLimit());
            library.setRestPoints(saved.restPoints());
            library.setBooksOff(saved.booksOff());
            library.workerLimits().putAll(saved.workers());
        });
        this.byDeliveryman = producing.byDeliveryman();
        this.fuel = producing.fuel().map(List::copyOf);
        this.autoAssign.addAll(place.autoAssign());
        this.centerRace = place.centerRace();
        this.soundCenter = place.soundCenter();
        this.treasure = place.treasure();
        this.guard = new GuardPost(place.guard());
        this.infirmary = place.infirmary();
        this.apprentices.addAll(place.apprentices());
        this.studyOff.addAll(place.studyOff());
        this.boardUpgrades = Set.copyOf(place.boardUpgrades());
        place.found().forEach(saved -> {
            FoundState state = foundState(saved.job());
            state.excluded.addAll(saved.excluded());
            state.scan = saved.scan();
        });
        if (!found.containsKey(jobType) && (!place.legacyExcluded().isEmpty() || place.legacyScan().isPresent())) {
            FoundState state = foundState(jobType);
            state.excluded.addAll(place.legacyExcluded());
            state.scan = place.legacyScan();
        }
        // Saves from before the first slot was free left it empty: it loads as an open, empty slot.
        for (int slot = 0; slot < Math.min(StationTypes.SLOTS, place.stationTypes().size()); slot++) {
            this.stationTypes.set(slot, place.stationTypes().get(slot));
        }
    }

    private PlaceFields placeFields() {
        List<SavedFound> saved = found.entrySet().stream()
                .map(entry -> new SavedFound(entry.getKey(), entry.getValue().excluded.stream().sorted().toList(), entry.getValue().scan)).toList();
        return new PlaceFields(List.copyOf(autoAssign), List.of(), Optional.empty(), List.copyOf(stationTypes), saved, centerRace, soundCenter, treasure,
                guard.saved(), infirmary, List.copyOf(apprentices), List.copyOf(studyOff),
                boardUpgrades.stream().sorted().toList());
    }

    /**
     * @return the beds of an Infirmary with their patients, and its heal pool
     */
    public InfirmaryState infirmary() {
        return infirmary;
    }

    void setInfirmary(InfirmaryState state) {
        this.infirmary = state;
    }

    private FoundState foundState(Job job) {
        return found.computeIfAbsent(job, key -> new FoundState());
    }

    /**
     * @return the unlock items in the Station Types slots, by slot (read-only, {@value StationTypes#SLOTS} entries,
     *         {@link Items#AIR} for an empty slot, see {@link StationTypes})
     */
    public List<Item> stationTypes() {
        return Collections.unmodifiableList(stationTypes);
    }

    /**
     * @param material a study material
     * @return whether a Researcher studies and orders it at this JobBlock
     */
    public boolean studies(Item material) {
        return !studyOff.contains(material);
    }

    /**
     * @param material a study material
     * @param on       whether it is studied at this JobBlock
     * @return whether the switch changed; the caller marks the data dirty ({@code StudyMaterialSwitch})
     */
    public boolean setStudies(Item material, boolean on) {
        return on ? studyOff.remove(material) : studyOff.add(material);
    }

    void setStationType(int slot, Item item) {
        stationTypes.set(slot, item);
    }

    /**
     * @param job a Resource Collection Job of this JobBlock (its Base Job or a Specialization)
     * @return the found resource types excluded for that Job at this JobBlock (read-only; empty for other Jobs)
     */
    public Set<Identifier> excluded(Job job) {
        FoundState state = found.get(job);
        return state == null ? Set.of() : Collections.unmodifiableSet(state.excluded);
    }

    /**
     * @param job  a Resource Collection Job of this JobBlock
     * @param type a found resource type
     * @return whether it is excluded for that Job now (toggled)
     */
    boolean toggleExcluded(Job job, Identifier type) {
        Set<Identifier> excluded = foundState(job).excluded;
        if (!excluded.remove(type)) {
            excluded.add(type);
            return true;
        }
        return false;
    }

    /**
     * @param job a Resource Collection Job of this JobBlock
     * @return the last scan of a settler working this JobBlock in that Job, if any
     */
    public Optional<SavedScan> foundScan(Job job) {
        FoundState state = found.get(job);
        return state == null ? Optional.empty() : state.scan;
    }

    /**
     * @return the Jobs this JobBlock keeps a scan of, in the order their first scan came in
     */
    public List<Job> scannedJobs() {
        return found.entrySet().stream().filter(entry -> entry.getValue().scan.isPresent()).map(Map.Entry::getKey).toList();
    }

    void setFoundScan(Job job, SavedScan scan) {
        foundState(job).scan = Optional.of(scan);
    }

    /**
     * @return the Jobs whose free places jobless settlers take by themselves (vault {@code Systems/Scroll of
     *         Assignment.md}); default none (read-only; Jobs no longer offered at the block's level may stay in it)
     */
    public Set<Job> autoAssign() {
        return Collections.unmodifiableSet(autoAssign);
    }

    /**
     * @param job a Job
     * @param on  whether jobless settlers take its free places by themselves
     * @return whether the state changed
     */
    boolean setAutoAssign(Job job, boolean on) {
        return on ? autoAssign.add(job) : autoAssign.remove(job);
    }

    private ClerkFields clerkFields() {
        return new ClerkFields(List.copyOf(storage), List.copyOf(standSpots), spotOfDay, List.copyOf(stockRules), List.copyOf(served), ledgers, orders.saved(),
                autoSupply, toolPreference);
    }

    private ProducingFields producingFields() {
        List<SavedLibrary> saved = libraries.entrySet().stream().filter(entry -> !entry.getValue().patterns().isEmpty() || entry.getValue().restPoints() != 0
                || entry.getValue().booksOff())
                .map(entry -> new SavedLibrary(entry.getKey(), List.copyOf(entry.getValue().patterns()), entry.getValue().checkLimit(),
                        Map.copyOf(entry.getValue().workerLimits()), entry.getValue().restPoints(), entry.getValue().booksOff())).toList();
        return new ProducingFields(saved, byDeliveryman, fuel);
    }

    /**
     * @return the fuel list set in the Fuel tab in priority order, empty while the player never changed it (the Job's
     *         default list applies then, see {@link Fuels})
     */
    public Optional<List<Item>> fuel() {
        return fuel;
    }

    void setFuel(List<Item> fuel) {
        this.fuel = Optional.of(List.copyOf(fuel));
    }

    /**
     * @return whether Deliverymen carry the Craftsperson's results ("Delivery: Deliveryman"); default the Craftsperson
     *         delivers itself
     */
    public boolean byDeliveryman() {
        return byDeliveryman;
    }

    void setByDeliveryman(boolean byDeliveryman) {
        this.byDeliveryman = byDeliveryman;
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return its pattern library, by slot (read-only; empty for a Job without one)
     */
    public List<Pattern> patterns(Job job) {
        Library library = libraries.get(job);
        return library == null ? List.of() : library.patterns();
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return the checkmark limit of its library: the one of the best settler working it, as last applied
     */
    public int checkLimit(Job job) {
        Library library = libraries.get(job);
        return library == null ? Patterns.BASE_CHECKMARKS : library.checkLimit();
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return the state line of its Patterns tab (not saved)
     */
    public Optional<Notice> notice(Job job) {
        Library library = libraries.get(job);
        return library == null ? Optional.empty() : library.notice();
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return what the innate recipes a settler last skipped need, by recipe id (not saved)
     */
    public Map<ResourceKey<Recipe<?>>, Component> needs(Job job) {
        Library library = libraries.get(job);
        return library == null ? Map.of() : library.needs();
    }

    /**
     * @return the Jobs whose library holds a pattern of the player (innate ones do not count), in the order their
     *         libraries were made
     */
    public List<Job> libraryJobs() {
        return libraries.entrySet().stream().filter(entry -> entry.getValue().patterns().stream().anyMatch(pattern -> !pattern.innate()))
                .map(Map.Entry::getKey).toList();
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return the settlers whose checkmark limit its library keeps (read-only)
     */
    public Set<UUID> workers(Job job) {
        Library library = libraries.get(job);
        return library == null ? Set.of() : Collections.unmodifiableSet(library.workerLimits().keySet());
    }

    /**
     * @param job     a Job of this JobBlock
     * @param settler the settler UUID
     * @return the checkmark limit the Job's library keeps for the settler, empty if it keeps none
     */
    public Optional<Integer> workerLimit(Job job, UUID settler) {
        return Optional.ofNullable(libraries.get(job)).map(library -> library.workerLimits().get(settler));
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return the points the Composter kept toward its next bone meal, in hundredths of a point (0 for other Jobs)
     */
    public int restPoints(Job job) {
        Library library = libraries.get(job);
        return library == null ? 0 : library.restPoints();
    }

    /**
     * @param job a Producing Job of this JobBlock
     * @return whether the Enchanter's book making is switched off at this JobBlock (false for other Jobs)
     */
    public boolean booksOff(Job job) {
        Library library = libraries.get(job);
        return library != null && library.booksOff();
    }

    Library library(Job job) {
        return libraries.computeIfAbsent(job, key -> new Library());
    }

    /**
     * @return the Clerk's stock rules (read-only; Clerk only, else always empty)
     */
    public List<StockRule> stockRules() {
        return Collections.unmodifiableList(stockRules);
    }

    /**
     * @param slot a rule slot
     * @return the stock rule in that slot
     */
    public Optional<StockRule> stockRule(int slot) {
        return stockRules.stream().filter(rule -> rule.slot() == slot).findFirst();
    }

    /**
     * @return the Ledgers used on this Clerk JobBlock (0–{@value SettlementRules#MAX_LEDGERS}; always 0 for other blocks)
     */
    public int ledgers() {
        return ledgers;
    }

    /**
     * @return whether the settlers of the JobBlocks this Clerk is the Home Clerk of get missing tools made and delivered by
     *         the settlement ("Auto supply", on by default)
     */
    public boolean autoSupply() {
        return autoSupply;
    }

    void setAutoSupply(boolean autoSupply) {
        this.autoSupply = autoSupply;
    }

    /**
     * @return whether the supply takes and orders the best or the smallest tool
     */
    public ToolPreference toolPreference() {
        return toolPreference;
    }

    void setToolPreference(ToolPreference toolPreference) {
        this.toolPreference = toolPreference;
    }

    /**
     * @return the upgrades installed on this Mission Board (empty for any other JobBlock)
     */
    public Set<Identifier> boardUpgrades() {
        return boardUpgrades;
    }

    void setBoardUpgrades(Set<Identifier> upgrades) {
        this.boardUpgrades = Set.copyOf(upgrades);
    }

    void setLedgers(int ledgers) {
        this.ledgers = Math.clamp(ledgers, 0, SettlementRules.MAX_LEDGERS);
    }

    /**
     * @return the Delivery Orders of this Clerk JobBlock: its filled Delivery Slips (always empty for other blocks)
     */
    public DeliveryOrders orders() {
        return orders;
    }

    /**
     * @return the active slots of the stock rules and of the Delivery Orders: (level + Ledgers) × 9 ({@link StockRule#slots(int, int)})
     */
    public int stockSlots() {
        return StockRule.slots(level, ledgers);
    }

    List<StockRule> mutableStockRules() {
        return stockRules;
    }

    /**
     * @return the containers linked as Clerk storage, in linking order (read-only; Clerk only, else always empty)
     */
    public List<BlockPos> storage() {
        return Collections.unmodifiableList(storage);
    }

    /**
     * @return the Clerk stand spots, in setting order (read-only; Clerk only, else always empty)
     */
    public List<WorkPoint> standSpots() {
        return Collections.unmodifiableList(standSpots);
    }

    /**
     * @return the stand spot the Clerk uses in the current half day
     */
    public SpotOfDay spotOfDay() {
        return spotOfDay;
    }

    /**
     * @return the Served Clerks of this Warehouse, in linking order (read-only; Clerk only, else always empty; the
     *         active ones: {@link Warehouses#activeServed})
     */
    public List<BlockPos> served() {
        return Collections.unmodifiableList(served);
    }

    List<BlockPos> mutableServed() {
        return served;
    }

    /**
     * @return the Home Clerk: the nearest Clerk JobBlock of the settlement (a Clerk JobBlock is its own), empty while
     *         the settlement has none ({@link Warehouses#nearestClerk})
     */
    public Optional<BlockPos> homeClerk() {
        return homeClerk;
    }

    void setHomeClerk(Optional<BlockPos> homeClerk) {
        this.homeClerk = homeClerk;
    }

    List<BlockPos> mutableStorage() {
        return storage;
    }

    List<WorkPoint> mutableStandSpots() {
        return standSpots;
    }

    void setSpotOfDay(SpotOfDay spotOfDay) {
        this.spotOfDay = spotOfDay;
    }

    /**
     * @return the daily mission offer (Mission Board only, else always empty)
     */
    public MissionOffer missionOffer() {
        return missionOffer;
    }

    void setMissionOffer(MissionOffer missionOffer) {
        this.missionOffer = missionOffer;
    }

    /**
     * @return whether a Lumberjack also collects leaves (with shears)
     */
    public boolean collectLeaves() {
        return collectLeaves;
    }

    void setCollectLeaves(boolean collectLeaves) {
        this.collectLeaves = collectLeaves;
    }

    /**
     * @return whether a Fisherman may catch treasure (on by default; off, every catch is a fish)
     */
    public boolean treasure() {
        return treasure;
    }

    void setTreasure(boolean treasure) {
        this.treasure = treasure;
    }

    /**
     * @return the block position
     */
    public BlockPos pos() {
        return pos;
    }

    /**
     * @return the offered job
     */
    public Job jobType() {
        return jobType;
    }

    /**
     * @return the JobBlock level
     */
    public int level() {
        return level;
    }

    /**
     * @return the race of a Center Block, empty for every other JobBlock
     */
    public Optional<Identifier> centerRace() {
        return centerRace;
    }

    /**
     * @return the Sound center of a Stage that the player set with the Scroll of Assignment; empty while the Stage block itself
     *         is the center
     */
    public Optional<BlockPos> soundCenter() {
        return soundCenter;
    }

    void setSoundCenter(Optional<BlockPos> soundCenter) {
        this.soundCenter = soundCenter.map(BlockPos::immutable);
    }

    /**
     * @return whether this is a Center Block
     */
    public boolean isCenter() {
        return centerRace.isPresent();
    }

    @Override
    public boolean connected() {
        return connected;
    }

    /**
     * @return the work POIs with the facing of their click; the first one is the primary POI (read-only)
     */
    public List<WorkPoint> workPoints() {
        return Collections.unmodifiableList(workPoints);
    }

    /**
     * @return the mode and the picks of a Guard Post (the defaults for every other JobBlock)
     */
    public GuardPost guard() {
        return guard;
    }

    /**
     * @return the positions of the work POIs, in the order of {@link #workPoints()}
     */
    public List<BlockPos> workPositions() {
        return workPoints.stream().map(WorkPoint::pos).toList();
    }

    /**
     * @return the collect inventory (tool supply), empty = JobBlock inventory
     */
    public Optional<BlockPos> collect() {
        return collect;
    }

    /**
     * @return the drop-off inventory, empty = JobBlock inventory
     */
    public Optional<BlockPos> dropOff() {
        return dropOff;
    }

    /**
     * @return the settlers working this JobBlock, in assignment order (read-only)
     */
    public List<Assignee> assignees() {
        return Collections.unmodifiableList(assignees);
    }

    /**
     * @param settler a settler UUID
     * @return that settler's entry, if it works this JobBlock
     */
    public Optional<Assignee> assignee(UUID settler) {
        return assignees.stream().filter(assignee -> assignee.id().equals(settler)).findFirst();
    }

    /**
     * @param job a Job
     * @return the first settler holding that Job at this JobBlock (e.g. the Clerk of a Clerk JobBlock)
     */
    public Optional<Assignee> assignee(Job job) {
        return assignees.stream().filter(assignee -> assignee.job() == job).findFirst();
    }

    /**
     * @return how many settlers this JobBlock holds in its own Job at its level (other Jobs: {@link JobPlaces})
     */
    public int capacity() {
        return SettlementRules.capacity(jobType, level);
    }

    /**
     * @param settler a settler UUID
     * @return whether that settler works this JobBlock
     */
    public boolean isAssignee(UUID settler) {
        return assignee(settler).isPresent();
    }

    /** @return the settlers on the apprentice places, in assignment order */
    public List<Apprentice> apprentices() {
        return Collections.unmodifiableList(apprentices);
    }

    /**
     * @param settler a settler UUID
     * @return its apprenticeship here, empty if it is no apprentice of this JobBlock
     */
    public Optional<Apprentice> apprentice(UUID settler) {
        return apprentices.stream().filter(apprentice -> apprentice.id().equals(settler)).findFirst();
    }

    /**
     * @param settler a settler UUID
     * @return whether the settler works this JobBlock or is its apprentice
     */
    public boolean holds(UUID settler) {
        return isAssignee(settler) || apprentice(settler).isPresent();
    }

    /** @return everybody who holds a place here, workers first, then apprentices */
    List<UUID> everyone() {
        return Stream.concat(assignees.stream().map(Assignee::id), apprentices.stream().map(Apprentice::id)).toList();
    }

    /** Adds an apprentice or replaces its entry. */
    void putApprentice(Apprentice apprentice) {
        for (int i = 0; i < apprentices.size(); i++) {
            if (apprentices.get(i).id().equals(apprentice.id())) {
                apprentices.set(i, apprentice);
                return;
            }
        }
        apprentices.add(apprentice);
    }

    void setLevel(int level) {
        this.level = SettlementRules.clampLevel(level);
    }

    void setConnected(boolean connected) {
        this.connected = connected;
    }

    List<WorkPoint> mutableWorkPoints() {
        return workPoints;
    }

    void setCollect(Optional<BlockPos> collect) {
        this.collect = collect.map(BlockPos::immutable);
    }

    void setDropOff(Optional<BlockPos> dropOff) {
        this.dropOff = dropOff.map(BlockPos::immutable);
    }

    List<Assignee> mutableAssignees() {
        return assignees;
    }

    /**
     * Switches the Job a settler holds here, keeping its place in the assignee order; the old Job's library forgets the
     * settler's checkmark limit.
     *
     * @param settler the settler UUID
     * @param job     the new Job
     */
    void setAssigneeJob(UUID settler, Job job) {
        for (int i = 0; i < assignees.size(); i++) {
            Assignee assignee = assignees.get(i);
            if (assignee.id().equals(settler)) {
                forgetWorker(assignee.job(), settler);
                assignees.set(i, new Assignee(settler, assignee.name(), job));
            }
        }
    }

    /**
     * @param settler a settler that works here
     * @param window  the hours it works its Job in, empty for none
     */
    void setAssigneeWindow(UUID settler, Optional<TimeWindow> window) {
        assignees.replaceAll(assignee -> assignee.id().equals(settler)
                ? new Assignee(settler, assignee.name(), assignee.job(), window) : assignee);
    }

    /**
     * Removes a settler from this JobBlock; its Job's library forgets its checkmark limit.
     *
     * @param settler the settler UUID
     * @return whether it worked here
     */
    boolean removeAssignee(UUID settler) {
        assignee(settler).ifPresent(assignee -> forgetWorker(assignee.job(), settler));
        guard.forget(settler);
        boolean apprentice = apprentices.removeIf(found -> found.id().equals(settler));
        return assignees.removeIf(assignee -> assignee.id().equals(settler)) || apprentice;
    }

    /**
     * Removes every settler from this JobBlock; the libraries forget their checkmark limits.
     */
    void clearAssignees() {
        assignees.clear();
        apprentices.clear();
        libraries.values().forEach(library -> library.workerLimits().clear());
    }

    private void forgetWorker(Job job, UUID settler) {
        Library library = libraries.get(job);
        if (library != null) {
            library.workerLimits().remove(settler);
        }
    }
}
