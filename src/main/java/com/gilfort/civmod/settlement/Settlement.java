package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.logistics.DeliveryTask;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.registry.ModJobs;
import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;

/**
 * A settlement: a chain of JobBlocks in one dimension with its settlers (vault {@code Systems/Settlement.md}).
 */
public final class Settlement {

    /** Settlement id of a JobBlock without a settlement. */
    public static final int NO_SETTLEMENT = -1;

    /** Value of {@link #settlersDue()} once the starting settlers have arrived. */
    public static final long SETTLERS_ARRIVED = -1L;

    /** Value of {@link #hearthBorderHash()} before the first look at the hearths. */
    private static final int NO_BORDER = 0;

    /** Value of {@link #birthDay()} before the first births. */
    private static final long NO_BIRTH_DAY = Long.MIN_VALUE;

    /** Save codec. */
    public static final Codec<Settlement> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("id").forGetter(Settlement::id),
            Codec.STRING.optionalFieldOf("name").forGetter(Settlement::name),
            Codec.LONG.fieldOf("founded").forGetter(Settlement::foundedAt),
            Codec.INT.optionalFieldOf("color", SettlementColors.DEFAULT).forGetter(Settlement::color),
            Codec.LONG.optionalFieldOf("settlers_due", SETTLERS_ARRIVED).forGetter(Settlement::settlersDue),
            UUIDUtil.CODEC.listOf().optionalFieldOf("members", List.of()).forGetter(settlement -> List.copyOf(settlement.members)),
            // A pair field, to stay under the 16 fields; both save as top-level keys.
            Codec.mapPair(SettlementBlock.CODEC.listOf().fieldOf("blocks"), ExtensionBlock.CODEC.listOf().optionalFieldOf("extensions", List.of()))
                    .forGetter(settlement -> Pair.of(List.copyOf(settlement.blocks.values()), List.copyOf(settlement.extensions.values()))),
            // Saves from before the Clerk may hold "pantries"; they are ignored (vault Systems/Settlement.md, 2026-10-16).
            // A pair field, to stay under the 16 fields: the couples next to the beds they come from, and the day of their births.
            Codec.mapPair(Codec.unboundedMap(Codec.STRING, UUIDUtil.CODEC).optionalFieldOf("beds", Map.of()),
                    Codec.mapPair(Couple.CODEC.listOf().optionalFieldOf("couples", List.of()),
                            Codec.LONG.optionalFieldOf("birth_day", NO_BIRTH_DAY)))
                    .forGetter(settlement -> Pair.of(settlement.bedsForCodec(),
                            Pair.of(List.copyOf(settlement.couples), settlement.birthDay))),
            Request.CODEC.listOf().optionalFieldOf("requests", List.of()).forGetter(Settlement::requests),
            DeliveryTask.CODEC.listOf().optionalFieldOf("deliveries", List.of()).forGetter(Settlement::deliveries),
            Codec.unboundedMap(UUIDUtil.STRING_CODEC, BlockPos.CODEC).optionalFieldOf("bed_reservations", Map.of())
                    .forGetter(Settlement::bedReservations),
            BlockPos.CODEC.listOf().optionalFieldOf("hearths", List.of()).forGetter(settlement -> List.copyOf(settlement.hearths)),
            Codec.INT.optionalFieldOf("hearth_border", NO_BORDER).forGetter(Settlement::hearthBorderHash),
            CenterGrace.CODEC.optionalFieldOf("center_grace").forGetter(Settlement::centerGrace),
            // One pair field keeps the group under the 16 fields RecordCodecBuilder allows; both still save as top-level keys.
            Codec.mapPair(Shrine.State.CODEC.optionalFieldOf("shrine", Shrine.State.NONE), Bonuses.CODEC.optionalFieldOf("bonuses", Bonuses.NONE))
                    .forGetter(settlement -> Pair.of(settlement.shrine, settlement.bonuses)),
            // Again pair fields, to stay under the 16 fields; the inn, the dead, the map memory, the history and the roster save
            // their fields flat next to "origins".
            Codec.mapPair(Codec.mapPair(SettlementOrigins.CODEC.optionalFieldOf("origins", SettlementOrigins.NONE), InnState.MAP_CODEC),
                    Codec.mapPair(Codec.mapPair(DeadRecord.MAP_CODEC, MapMemory.MAP_CODEC), Codec.mapPair(SettlementHistory.MAP_CODEC,
                            Codec.mapPair(Codec.unboundedMap(Identifier.CODEC, JobWeek.CODEC.listOf()).optionalFieldOf("weeks", Map.of()),
                                    Codec.unboundedMap(UUIDUtil.STRING_CODEC, RosterEntry.CODEC).optionalFieldOf("roster", Map.of())))))
                    .forGetter(settlement -> Pair.of(Pair.of(settlement.origins, settlement.inn),
                            Pair.of(Pair.of(settlement.dead, settlement.mapMemory),
                                    Pair.of(settlement.history, Pair.of(settlement.weeks, settlement.roster)))))
    ).apply(instance, Settlement::new));

    /**
     * The time a settlement without a Center Block has left (vault {@code Systems/Settlement.md}).
     *
     * @param lastCenter  where the last Center Block stood; its exclusion zone stays until the settlement dissolves, so a
     *                    new Center Block there revives the settlement even if no JobBlock is left
     * @param dissolveDay the settler day on whose morning the settlement dissolves
     */
    public record CenterGrace(BlockPos lastCenter, long dissolveDay) {

        private static final Codec<CenterGrace> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BlockPos.CODEC.fieldOf("last_center").forGetter(CenterGrace::lastCenter),
                Codec.LONG.fieldOf("dissolve_day").forGetter(CenterGrace::dissolveDay)
        ).apply(instance, CenterGrace::new));
    }

    private final int id;
    private Optional<String> name;
    private final long foundedAt;
    private int color;
    private long settlersDue;
    private final Set<UUID> members = new LinkedHashSet<>();
    private final Map<BlockPos, SettlementBlock> blocks = new LinkedHashMap<>();
    private final Map<BlockPos, ExtensionBlock> extensions = new LinkedHashMap<>();
    /** Bed (head) → owner; its inverse is the settler → bed index, so one settler owns one bed at most. */
    private final BiMap<BlockPos, UUID> beds = HashBiMap.create();
    private final List<Couple> couples = new ArrayList<>();
    /** The last day whose births were rolled. */
    private long birthDay = NO_BIRTH_DAY;
    private final List<Request> requests = new ArrayList<>();
    private final List<DeliveryTask> deliveries = new ArrayList<>();
    /** Converting Villager → the bed reserved for it (vault {@code Systems/NPC Population.md}). */
    private final Map<UUID, BlockPos> bedReservations = new LinkedHashMap<>();
    /** Clerk JobBlock → its reservations (not saved, see {@link Reservations}). */
    private final Map<BlockPos, List<Reservations.Reservation>> reservations = new HashMap<>();
    /** Clerk JobBlock → the stock it holds back for requests (not saved, see {@link Holds}). */
    private final Map<BlockPos, List<Holds.Hold>> holds = new HashMap<>();
    /** Occupied work place → who occupies it (not saved, see {@link OccupiedPlaces}). */
    private final Map<BlockPos, OccupiedPlaces.Occupation> occupied = new HashMap<>();
    /** JobBlock → the Laborers helping there (not saved, see {@link Laborers}). */
    private final Map<BlockPos, Laborers.Crew> crews = new HashMap<>();
    /** The hearths inside the border (see {@link Hearths}). */
    private final Set<BlockPos> hearths = new HashSet<>();
    /** The {@link #borderHash()} the hearths were looked for at. */
    private int hearthBorderHash;
    /** The Extension Block circles the hearths were looked for in. */
    private final SearchedExtensions searchedExtensions = new SearchedExtensions();
    /** The settlers given an Infirmary bed, collected from the blocks when asked after a change (not saved). */
    private @Nullable Set<UUID> infirmaryPatients;
    /** The heads of the Infirmary beds, collected once after a change like the patients; null until asked. */
    private @Nullable Set<BlockPos> infirmaryHeads;
    /** Goes up with every change of the hearths (not saved). */
    private int hearthRevision;
    /** Set while the settlement has no Center Block. */
    private Optional<CenterGrace> centerGrace;
    /** The day-long glow state of the Center Block's shrine. */
    private Shrine.State shrine;
    /** The timed bonuses (a prayer's blessing). */
    private Bonuses bonuses;
    /** The founder and the places the settlers' origins point to. */
    private SettlementOrigins origins;
    /** The guest beds and the visitors of the settlement's inn. */
    private InnState inn;
    /** The settlers who died as members and whose corpse or grave is still there. */
    private DeadRecord dead;
    /** The places the settlement has been given maps to. */
    private MapMemory mapMemory;
    /** What the settlement remembers of its own past. */
    private SettlementHistory history;
    /** Job id → its good and bad weeks, the next one to come last (see {@link JobWeeks}). */
    private Map<Identifier, List<JobWeek>> weeks;
    /** Member → what the settlement last saw of it (see {@link SettlementRoster}). */
    private final Map<UUID, RosterEntry> roster = new HashMap<>();

    /**
     * @param id          the settlement id (unique per dimension)
     * @param name        the name, empty until the settlers choose one
     * @param foundedAt   the game time of founding
     * @param color       the settlement colour (RGB)
     * @param settlersDue game time at which the starting settlers arrive, {@link #SETTLERS_ARRIVED} once they did
     * @param members     UUIDs of the settlement's NPCs
     * @param blocks      the JobBlocks
     */
    public Settlement(int id, Optional<String> name, long foundedAt, int color, long settlersDue, List<UUID> members,
            List<SettlementBlock> blocks) {
        this(id, name, foundedAt, color, settlersDue, members, Pair.of(blocks, List.of()),
                Pair.of(Map.of(), Pair.of(List.of(), NO_BIRTH_DAY)), List.of(),
                List.of(), Map.of(), List.of(), NO_BORDER, Optional.empty(),
                Pair.of(Shrine.State.NONE, Bonuses.NONE),
                Pair.of(Pair.of(SettlementOrigins.NONE, InnState.NONE),
                        Pair.of(Pair.of(DeadRecord.NONE, MapMemory.NONE),
                                Pair.of(SettlementHistory.UNKNOWN, Pair.of(Map.of(), Map.of())))));
    }

    private Settlement(int id, Optional<String> name, long foundedAt, int color, long settlersDue, List<UUID> members,
            Pair<List<SettlementBlock>, List<ExtensionBlock>> blocks, Pair<Map<String, UUID>, Pair<List<Couple>, Long>> bedsAndCouples,
            List<Request> requests, List<DeliveryTask> deliveries,
            Map<UUID, BlockPos> bedReservations, List<BlockPos> hearths, int hearthBorderHash, Optional<CenterGrace> centerGrace,
            Pair<Shrine.State, Bonuses> shrineAndBonuses,
            Pair<Pair<SettlementOrigins, InnState>, Pair<Pair<DeadRecord, MapMemory>,
                    Pair<SettlementHistory, Pair<Map<Identifier, List<JobWeek>>, Map<UUID, RosterEntry>>>>> originsInnDeadAndPast) {
        this.bonuses = shrineAndBonuses.getSecond();
        this.centerGrace = centerGrace;
        this.shrine = shrineAndBonuses.getFirst();
        this.origins = originsInnDeadAndPast.getFirst().getFirst();
        this.inn = originsInnDeadAndPast.getFirst().getSecond();
        this.dead = originsInnDeadAndPast.getSecond().getFirst().getFirst();
        this.mapMemory = originsInnDeadAndPast.getSecond().getFirst().getSecond();
        this.history = originsInnDeadAndPast.getSecond().getSecond().getFirst();
        this.weeks = Map.copyOf(originsInnDeadAndPast.getSecond().getSecond().getSecond().getFirst());
        this.roster.putAll(originsInnDeadAndPast.getSecond().getSecond().getSecond().getSecond());
        this.bedReservations.putAll(bedReservations);
        this.hearths.addAll(hearths);
        this.hearthBorderHash = hearthBorderHash;
        this.requests.addAll(requests);
        this.deliveries.addAll(deliveries);
        // Of two saved beds of one settler the first wins; the other stays free.
        bedsAndCouples.getFirst().forEach((key, owner) -> this.beds.inverse().putIfAbsent(owner, BlockPos.of(Long.parseLong(key))));
        this.couples.addAll(bedsAndCouples.getSecond().getFirst());
        this.birthDay = bedsAndCouples.getSecond().getSecond();
        this.id = id;
        this.name = name;
        this.foundedAt = foundedAt;
        this.color = color;
        this.settlersDue = settlersDue;
        this.members.addAll(members);
        blocks.getFirst().forEach(block -> this.blocks.put(block.pos(), block));
        blocks.getSecond().forEach(this::put);
    }

    /**
     * @return the settlement id
     */
    public int id() {
        return id;
    }

    /**
     * @return the name, empty until the settlers choose one
     */
    public Optional<String> name() {
        return name;
    }

    /**
     * @return the name to show to players, in the settlement colour
     */
    public Component displayName() {
        Component text = name.<Component>map(Component::literal).orElseGet(() -> Component.translatable("civmod.settlement.unnamed"));
        return text.copy().withStyle(style -> style.withColor(TextColor.fromRgb(color)));
    }

    /**
     * @return the game time of founding
     */
    public long foundedAt() {
        return foundedAt;
    }

    /**
     * @return the settler day of the founding ({@link DayClock}), the settlement's Day 1; empty until it is known (see
     *         {@link SettlementData#foundingDay})
     */
    public Optional<Long> foundingDay() {
        return history.foundingDay();
    }

    /**
     * @return the lines of the Settlement Chronicle by their day, oldest first (read-only; a later line is not added to this list)
     */
    public List<SettlementEntry> chronicle() {
        return history.chronicle();
    }

    Map<Identifier, List<JobWeek>> weeks() {
        return weeks;
    }

    void setWeeks(Map<Identifier, List<JobWeek>> weeks) {
        this.weeks = Map.copyOf(weeks);
    }

    SettlementHistory history() {
        return history;
    }

    void setHistory(SettlementHistory history) {
        this.history = history;
    }

    /**
     * @param member a settler
     * @return what the settlement last saw of that member, empty if it never saw it
     */
    public Optional<RosterEntry> rosterEntry(UUID member) {
        return Optional.ofNullable(roster.get(member));
    }

    /** Keeps what was seen of a member; returns whether it is news. */
    boolean putRosterEntry(UUID member, RosterEntry entry) {
        return !entry.equals(roster.put(member, entry));
    }

    /**
     * Drops the Administrator post in the Roster of a member that no JobBlock lists as Administrator any more. The member
     * may be unloaded, so the settlement cannot look at it again, and the post is what the Administrator's bonus reads.
     */
    void endLostPost(UUID member) {
        rosterEntry(member).filter(entry -> entry.administration().isPresent() && blocks().stream()
                        .noneMatch(block -> block.assignee(member).filter(held -> held.job() == ModJobs.ADMINISTRATOR.get()).isPresent()))
                .ifPresent(entry -> putRosterEntry(member, entry.withAdministration(Optional.empty())));
    }

    /**
     * The single colour of the settlement; every settlement visual must use it (vault {@code Jobs/Administrator.md}).
     *
     * @return the colour as RGB
     */
    public int color() {
        return color;
    }

    /**
     * @return game time at which the starting settlers arrive, {@link #SETTLERS_ARRIVED} once they did
     */
    public long settlersDue() {
        return settlersDue;
    }

    /**
     * @return UUIDs of the settlement's NPCs (read-only)
     */
    public Set<UUID> members() {
        return Collections.unmodifiableSet(members);
    }

    /**
     * @return all JobBlocks (read-only)
     */
    public Collection<SettlementBlock> blocks() {
        return Collections.unmodifiableCollection(blocks.values());
    }

    /**
     * @param pos a position
     * @return the JobBlock at that position, if it belongs to this settlement
     */
    public Optional<SettlementBlock> block(BlockPos pos) {
        return Optional.ofNullable(blocks.get(pos));
    }

    /**
     * @return the Extension Blocks (read-only)
     */
    Collection<ExtensionBlock> extensions() {
        return Collections.unmodifiableCollection(extensions.values());
    }

    /**
     * @return every block of the chain, connected or not: the JobBlocks and the Extension Blocks
     */
    Stream<BorderBlock> chainBlocks() {
        return Stream.concat(blocks.values().stream(), extensions.values().stream());
    }

    /**
     * @return the connected blocks of the chain: the union of their join circles is the border
     */
    public Stream<BorderBlock> border() {
        return chainBlocks().filter(BorderBlock::connected);
    }

    /**
     * @return the first connected JobBlock (normally the founding block)
     */
    public Optional<SettlementBlock> anchor() {
        return blocks.values().stream().filter(SettlementBlock::connected).findFirst();
    }

    /**
     * @return whether the settlement has no JobBlocks left
     */
    public boolean isEmpty() {
        return blocks.isEmpty();
    }

    /**
     * @return the number of connected JobBlocks
     */
    public long connectedCount() {
        return blocks.values().stream().filter(SettlementBlock::connected).count();
    }

    /**
     * @param race a race
     * @return whether the settlement has a Center Block of that race
     */
    public boolean hasCenter(Identifier race) {
        return blocks.values().stream().anyMatch(block -> block.centerRace().filter(race::equals).isPresent());
    }

    /**
     * @return whether the settlement has any Center Block
     */
    public boolean hasCenter() {
        return blocks.values().stream().anyMatch(SettlementBlock::isCenter);
    }

    /**
     * @return the time left to a settlement without a Center Block, empty while it has one
     */
    public Optional<CenterGrace> centerGrace() {
        return centerGrace;
    }

    /**
     * @return what the settlement keeps of its shrine
     */
    public Shrine.State shrine() {
        return shrine;
    }

    void setShrine(Shrine.State shrine) {
        this.shrine = shrine;
    }

    /**
     * @return the settlement's timed bonuses
     */
    public Bonuses bonuses() {
        return bonuses;
    }

    void setBonuses(Bonuses bonuses) {
        this.bonuses = bonuses;
    }

    /**
     * @return who founded the settlement and where the nearest biome of each biome type of its race lies
     */
    public SettlementOrigins origins() {
        return origins;
    }

    void setOrigins(SettlementOrigins origins) {
        this.origins = origins;
    }

    /**
     * @return the guest beds bound to the settlement's Pantries and the visitors who stay
     */
    public InnState inn() {
        return inn;
    }

    void setInn(InnState inn) {
        this.inn = inn;
    }

    /**
     * @return the settlers who died as members and whose corpse or grave is still there (see {@link DeadRecord})
     */
    public DeadRecord dead() {
        return dead;
    }

    void setDead(DeadRecord dead) {
        this.dead = dead;
    }

    /**
     * @return the places the settlement has been given maps to (see {@link MapMemory})
     */
    public MapMemory mapMemory() {
        return mapMemory;
    }

    void setMapMemory(MapMemory mapMemory) {
        this.mapMemory = mapMemory;
    }

    /**
     * @return the heads of the beds bound to any Infirmary of the settlement: they are no settler beds and no guest beds
     */
    public Set<BlockPos> infirmaryBeds() {
        Set<BlockPos> heads = infirmaryHeads;
        if (heads == null) {
            heads = blocks.values().stream().flatMap(block -> block.infirmary().heads().stream())
                    .collect(Collectors.toUnmodifiableSet());
            infirmaryHeads = heads;
        }
        return heads;
    }

    /**
     * @param head the head of a bed
     * @return whether the bed is spoken for: a settler owns it, a converting Villager has it reserved, or an inn or an
     *         Infirmary holds it
     */
    public boolean bedTaken(BlockPos head) {
        return beds.containsKey(head) || bedReservations.containsValue(head) || inn.isGuestBed(head) || infirmaryBeds().contains(head);
    }

    /**
     * @param settler a settler
     * @return whether an Infirmary of the settlement has given it a bed. Cheap: every settler asks at every decision, so
     *         the patients are collected once after a change and not looked up in the blocks each time
     */
    public boolean hasInfirmaryBed(UUID settler) {
        Set<UUID> patients = infirmaryPatients;
        if (patients == null) {
            patients = blocks.values().stream().flatMap(block -> block.infirmary().patients()).collect(Collectors.toSet());
            infirmaryPatients = patients;
        }
        return patients.contains(settler);
    }

    /** An Infirmary changed, came or went: its beds and patients are collected anew when asked next. */
    void forgetInfirmaryCaches() {
        infirmaryPatients = null;
        infirmaryHeads = null;
    }

    void setCenterGrace(Optional<CenterGrace> centerGrace) {
        this.centerGrace = centerGrace;
    }

    /**
     * @return bed (head position) → owning settler (read-only)
     */
    public Map<BlockPos, UUID> beds() {
        return Collections.unmodifiableMap(beds);
    }

    /**
     * @param settler a settler UUID
     * @return the bed (head position) owned by the settler
     */
    public Optional<BlockPos> bedOf(UUID settler) {
        return Optional.ofNullable(beds.inverse().get(settler));
    }

    /**
     * @return the couples (read-only; {@link Couples} keeps them up to date)
     */
    public List<Couple> couples() {
        return Collections.unmodifiableList(couples);
    }

    long birthDay() {
        return birthDay;
    }

    void setBirthDay(long day) {
        birthDay = day;
    }

    void setCouples(List<Couple> couples) {
        this.couples.clear();
        this.couples.addAll(couples);
    }

    private Map<String, UUID> bedsForCodec() {
        Map<String, UUID> result = new LinkedHashMap<>();
        beds.forEach((pos, owner) -> result.put(Long.toString(pos.asLong()), owner));
        return result;
    }

    Optional<UUID> putBed(BlockPos head, UUID owner) {
        beds.inverse().remove(owner);
        return Optional.ofNullable(beds.put(head.immutable(), owner));
    }

    Optional<UUID> removeBed(BlockPos head) {
        return Optional.ofNullable(beds.remove(head));
    }

    /**
     * @return converting Villager → the bed (head position) reserved for it (read-only; see {@link SettlementData#reserveBed})
     */
    public Map<UUID, BlockPos> bedReservations() {
        return Collections.unmodifiableMap(bedReservations);
    }

    void putBedReservation(UUID villager, BlockPos head) {
        bedReservations.put(villager, head.immutable());
    }

    Optional<BlockPos> removeBedReservation(UUID villager) {
        return Optional.ofNullable(bedReservations.remove(villager));
    }

    void removeBedReservationsOf(BlockPos head) {
        bedReservations.values().removeIf(head::equals);
    }

    /**
     * @return the hearths inside the border (read-only; use {@link Hearths#of}, which keeps them up to date)
     */
    Set<BlockPos> hearths() {
        return Collections.unmodifiableSet(hearths);
    }

    /**
     * @return goes up with every change of the hearths: what was decided from them can be decided again
     */
    public int hearthRevision() {
        return hearthRevision;
    }

    int hearthBorderHash() {
        return hearthBorderHash;
    }

    void setHearthBorderHash(int hash) {
        hearthBorderHash = hash;
    }

    SearchedExtensions searchedExtensions() {
        return searchedExtensions;
    }

    /**
     * @return a value that changes with the JobBlock part of the border (connected JobBlocks and their levels), never
     *         {@link #NO_BORDER}; {@link #searchedExtensions()} follows the rest
     */
    int borderHash() {
        int hash = 1;
        for (SettlementBlock block : blocks.values()) {
            if (block.connected()) {
                hash += 31 * block.pos().hashCode() + block.level();
            }
        }
        return hash == NO_BORDER ? 1 : hash;
    }

    void setHearths(Set<BlockPos> found) {
        if (!hearths.equals(found)) {
            hearths.clear();
            hearths.addAll(found);
            hearthRevision++;
        }
    }

    boolean addHearth(BlockPos pos) {
        boolean added = hearths.add(pos.immutable());
        hearthRevision += added ? 1 : 0;
        return added;
    }

    boolean removeHearth(BlockPos pos) {
        boolean removed = hearths.remove(pos);
        hearthRevision += removed ? 1 : 0;
        return removed;
    }

    /**
     * @return the settlement's requests, in posting order (read-only; see {@link Requests})
     */
    public List<Request> requests() {
        return Collections.unmodifiableList(requests);
    }

    List<Request> mutableRequests() {
        return requests;
    }

    /**
     * @return the open Delivery tasks, in creation order (read-only; see {@link Deliveries})
     */
    public List<DeliveryTask> deliveries() {
        return Collections.unmodifiableList(deliveries);
    }

    List<DeliveryTask> mutableDeliveries() {
        return deliveries;
    }

    Map<BlockPos, List<Reservations.Reservation>> mutableReservations() {
        return reservations;
    }

    Map<BlockPos, List<Holds.Hold>> mutableHolds() {
        return holds;
    }

    Map<BlockPos, OccupiedPlaces.Occupation> mutableOccupied() {
        return occupied;
    }

    Map<BlockPos, Laborers.Crew> mutableCrews() {
        return crews;
    }

    void setName(Optional<String> name) {
        this.name = name;
    }

    void setColor(int color) {
        this.color = color;
    }

    void setSettlersDue(long settlersDue) {
        this.settlersDue = settlersDue;
    }

    boolean addMember(UUID member) {
        return members.add(member);
    }

    boolean removeMember(UUID member) {
        couples.removeIf(couple -> couple.has(member));
        roster.remove(member);
        return members.remove(member);
    }

    void put(SettlementBlock block) {
        forgetInfirmaryCaches();
        blocks.put(block.pos(), block);
    }

    void put(ExtensionBlock extension) {
        extensions.put(extension.pos(), extension);
    }

    void removeExtension(BlockPos pos) {
        extensions.remove(pos);
    }

    SettlementBlock remove(BlockPos pos) {
        // The requests of a removed Clerk's rules and its one-time orders go with it; other requests delivering to it go
        // to the producer's own drop-off, like requests without a Clerk.
        requests.removeIf(request -> request.isPlayerOrder() && request.target().filter(pos::equals).isPresent());
        requests.replaceAll(request -> request.target().filter(pos::equals).isPresent() ? request.withoutTarget() : request);
        // Its pickups and result deliveries go with it (also those to a removed requesting Clerk); a removed Clerk is no
        // Served Clerk any more.
        deliveries.removeIf(task -> task.jobBlock().equals(pos) || task.source().equals(pos)
                || task.result().filter(result -> result.clerk().equals(pos)).isPresent());
        blocks.values().forEach(block -> block.mutableServed().remove(pos));
        // A removed Clerk's reservations go with it; those of removed tasks elsewhere expire on the next read.
        reservations.remove(pos);
        holds.remove(pos);
        // The work places its settlers occupied are free again.
        occupied.values().removeIf(occupation -> occupation.jobBlock().equals(pos));
        // Its Laborers stop helping there.
        crews.remove(pos);
        forgetInfirmaryCaches();
        return blocks.remove(pos);
    }
}
