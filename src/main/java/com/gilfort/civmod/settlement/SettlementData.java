package com.gilfort.civmod.settlement;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import com.gilfort.civmod.CivMod;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * All settlements of one dimension, saved with the dimension.
 * <p>
 * Keeps transient indices by position and by chunk; lookups that need distances iterate all JobBlocks, which is
 * cheap at PoC scale and only happens on place / break.
 */
public final class SettlementData extends SavedData {

    /** Save codec. */
    public static final Codec<SettlementData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.optionalFieldOf("next_id", 1).forGetter(data -> data.nextId),
            Settlement.CODEC.listOf().optionalFieldOf("settlements", List.of()).forGetter(data -> List.copyOf(data.settlements.values())),
            Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.LONG).optionalFieldOf("last_founding_day", Map.of())
                    .forGetter(data -> Map.copyOf(data.lastFoundingDay)),
            SettlementBlock.CODEC.listOf().optionalFieldOf("unsettled", List.of()).forGetter(data -> List.copyOf(data.unsettled.values())),
            ExtensionBlock.CODEC.listOf().optionalFieldOf("unsettled_extensions", List.of())
                    .forGetter(data -> List.copyOf(data.unsettledExtensions())),
            Births.CODEC.optionalFieldOf("births", Map.of()).forGetter(data -> data.births.saved()),
            Dues.CODEC.optionalFieldOf("dues", Map.of()).forGetter(data -> data.dues.saved())
    ).apply(instance, SettlementData::new));

    /** Saved data type (one file per dimension). */
    public static final SavedDataType<SettlementData> TYPE = new SavedDataType<>(CivMod.id("settlements"), SettlementData::new, CODEC);

    private int nextId;
    private final Map<Integer, Settlement> settlements = new LinkedHashMap<>();
    private final Map<BlockPos, Settlement> byPos = new HashMap<>();
    private final Long2ObjectMap<Set<BlockPos>> byChunk = new Long2ObjectOpenHashMap<>();
    private final Map<UUID, Long> lastFoundingDay = new HashMap<>();
    /** JobBlocks that belong to no settlement yet (placed outside every exclusion zone, or left by a dissolved one). */
    private final Map<BlockPos, SettlementBlock> unsettled = new LinkedHashMap<>();
    /**
     * The ids of the settlements that have a hearth at a position: the same hearths as {@link Settlement#hearths()}, looked up by
     * position. Every block change on the server asks it ({@link Hearths}), so that question must not walk all settlements.
     */
    private final Map<BlockPos, Set<Integer>> hearthOwners = new HashMap<>();
    /** The Extension Blocks of the dimension, with and without a settlement. */
    private final ExtensionIndex extensions = new ExtensionIndex();
    /** The settlers born in the dimension. */
    private final Births births = new Births(this::changed);
    /** What settlers have not taken yet because they were not loaded. */
    private final Dues dues = new Dues(this::setDirty);
    private int revision;

    /**
     * Creates empty data.
     */
    public SettlementData() {
        this(1, List.of(), Map.of(), List.of(), List.of(), Map.of(), Map.of());
    }

    private SettlementData(int nextId, List<Settlement> settlements, Map<UUID, Long> lastFoundingDay, List<SettlementBlock> unsettled,
            List<ExtensionBlock> unsettledExtensions, Map<UUID, Birth> births, Map<UUID, Dues.Due> dues) {
        this.births.load(births);
        this.dues.load(dues);
        this.nextId = nextId;
        this.lastFoundingDay.putAll(lastFoundingDay);
        for (Settlement settlement : settlements) {
            this.settlements.put(settlement.id(), settlement);
            settlement.blocks().forEach(block -> index(settlement, block.pos()));
            settlement.hearths().forEach(pos -> indexHearth(settlement, pos));
            settlement.extensions().forEach(extension -> extensions.put(extension, Optional.of(settlement)));
            // Saves from before the Home Clerk: JobBlocks without one get it now.
            settlement.blocks().stream().filter(block -> block.homeClerk().isEmpty())
                    .forEach(block -> Warehouses.assignHomeClerk(settlement, block));
        }
        unsettled.forEach(this::addUnsettled);
        unsettledExtensions.forEach(this::addUnsettled);
    }

    /**
     * @param level the dimension
     * @return the settlement data of that dimension
     */
    public static SettlementData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    /**
     * @return the settlers born in the dimension
     */
    public Births births() {
        return births;
    }

    /**
     * @return what settlers of the dimension have not taken yet
     */
    public Dues dues() {
        return dues;
    }

    /**
     * The births of a settlement are rolled once a day, also when the time of the world is turned back.
     *
     * @param settlement the settlement
     * @param day        the day of a morning
     * @return whether its births are still to be rolled: the day is later than every one rolled before. It counts as rolled now
     */
    public boolean claimBirthDay(Settlement settlement, long day) {
        if (day <= settlement.birthDay()) {
            return false;
        }
        settlement.setBirthDay(day);
        setDirty();
        return true;
    }

    /**
     * @return all settlements (read-only)
     */
    public Collection<Settlement> settlements() {
        return Collections.unmodifiableCollection(settlements.values());
    }

    /**
     * @param id a settlement id
     * @return the settlement with that id
     */
    public Optional<Settlement> settlement(int id) {
        return Optional.ofNullable(settlements.get(id));
    }

    /**
     * @param pos a position
     * @return the settlement owning a JobBlock at that position
     */
    public Optional<Settlement> settlementAt(BlockPos pos) {
        return Optional.ofNullable(byPos.get(pos));
    }

    /**
     * @return the JobBlocks that belong to no settlement (read-only)
     */
    public Collection<SettlementBlock> unsettled() {
        return Collections.unmodifiableCollection(unsettled.values());
    }

    /**
     * @param pos a position
     * @return the JobBlock without a settlement at that position
     */
    public Optional<SettlementBlock> unsettledAt(BlockPos pos) {
        return Optional.ofNullable(unsettled.get(pos));
    }

    /**
     * @param chunk a chunk position
     * @return positions of recorded JobBlocks in that chunk (copy)
     */
    public Set<BlockPos> blocksInChunk(ChunkPos chunk) {
        Set<BlockPos> positions = byChunk.get(chunk.pack());
        return positions == null ? Set.of() : new HashSet<>(positions);
    }

    /**
     * @param pos a position
     * @return the Extension Block recorded there, with or without a settlement
     */
    public Optional<ExtensionBlock> extensionAt(BlockPos pos) {
        return extensions.get(pos).map(ExtensionIndex.Entry::block);
    }

    /**
     * @param pos a position
     * @return the settlement that records the Extension Block there
     */
    public Optional<Settlement> extensionSettlement(BlockPos pos) {
        return extensions.get(pos).flatMap(ExtensionIndex.Entry::settlement);
    }

    /**
     * @param chunk a chunk position
     * @return positions of recorded Extension Blocks in that chunk (copy)
     */
    Set<BlockPos> extensionsInChunk(ChunkPos chunk) {
        return extensions.inChunk(chunk).map(entry -> entry.block().pos()).collect(Collectors.toSet());
    }

    /**
     * @param pos    a position
     * @param radius a horizontal radius
     * @return whether a connected Extension Block stands within it; looks only at the chunks the radius covers
     */
    boolean connectedExtensionWithin(BlockPos pos, int radius) {
        return extensions.connectedWithin(pos, radius);
    }

    List<ExtensionBlock> unsettledExtensions() {
        return extensions.all().filter(entry -> entry.settlement().isEmpty()).map(ExtensionIndex.Entry::block).toList();
    }

    void addExtension(Settlement settlement, ExtensionBlock extension) {
        settlement.put(extension);
        extensions.put(extension, Optional.of(settlement));
        changed();
    }

    void addUnsettled(ExtensionBlock extension) {
        extensions.put(extension, Optional.empty());
        changed();
    }

    Optional<Settlement> removeExtension(BlockPos pos) {
        Optional<ExtensionIndex.Entry> removed = extensions.remove(pos);
        if (removed.isEmpty()) {
            return Optional.empty();
        }
        Optional<Settlement> settlement = removed.get().settlement();
        settlement.ifPresent(owner -> owner.removeExtension(pos));
        changed();
        return settlement;
    }

    /** An Extension Block without a settlement joins one, connected. */
    void settle(Settlement settlement, ExtensionBlock extension) {
        extension.setConnected(true);
        addExtension(settlement, extension);
    }

    /** Connects or disconnects a block of a chain. */
    void setConnected(BorderBlock block, boolean connected) {
        switch (block) {
            case SettlementBlock jobBlock -> jobBlock.setConnected(connected);
            case ExtensionBlock extension -> extension.setConnected(connected);
        }
        changed();
    }

    /**
     * Increments on every change; used to detect when clients need a fresh outline. Not saved.
     *
     * @return the current revision
     */
    public int revision() {
        return revision;
    }

    /**
     * Adds an NPC to a settlement.
     *
     * @param settlement the settlement
     * @param member     the NPC UUID
     */
    public void addMember(Settlement settlement, UUID member) {
        if (settlement.addMember(member)) {
            changed();
        }
    }

    /**
     * Removes an NPC from a settlement.
     *
     * @param settlement the settlement
     * @param member     the NPC UUID
     */
    public void removeMember(Settlement settlement, UUID member) {
        if (settlement.removeMember(member)) {
            changed();
        }
    }

    /**
     * Gives a bed to a settler (it loses any other bed; a previous owner of this bed loses it, and a Villager conversion
     * that reserved it looks for another free bed at its end).
     *
     * @param settlement the settlement
     * @param head       the bed head position
     * @param owner      the settler UUID
     * @return the previous owner of this bed
     */
    public Optional<UUID> assignBed(Settlement settlement, BlockPos head, UUID owner) {
        Optional<UUID> previous = settlement.putBed(head, owner).filter(uuid -> !uuid.equals(owner));
        settlement.removeBedReservationsOf(head);
        changed();
        return previous;
    }

    /**
     * Releases a bed.
     *
     * @param settlement the settlement
     * @param head       the bed head position
     * @return the previous owner
     */
    public Optional<UUID> releaseBed(Settlement settlement, BlockPos head) {
        Optional<UUID> previous = settlement.removeBed(head);
        if (previous.isPresent()) {
            changed();
        }
        return previous;
    }

    /**
     * Reserves a free bed for a converting Villager, so no other conversion or Settler counts it.
     *
     * @param settlement the settlement the Villager converts into
     * @param villager   the Villager UUID
     * @param head       the bed head position
     */
    public void reserveBed(Settlement settlement, UUID villager, BlockPos head) {
        settlement.putBedReservation(villager, head);
        changed();
    }

    /**
     * Frees the bed reserved for a converting Villager.
     *
     * @param settlement the settlement
     * @param villager   the Villager UUID
     * @return the bed that was reserved
     */
    public Optional<BlockPos> releaseBedReservation(Settlement settlement, UUID villager) {
        Optional<BlockPos> previous = settlement.removeBedReservation(villager);
        if (previous.isPresent()) {
            changed();
        }
        return previous;
    }

    /**
     * @param pos a position
     * @return the settlement whose border contains it (nearest JobBlock wins)
     */
    public Optional<Settlement> settlementContaining(BlockPos pos) {
        return settlements.values().stream().filter(settlement -> JobAssignments.insideBorder(settlement, pos))
                .min(java.util.Comparator.comparingDouble(settlement -> settlement.chainBlocks()
                        .mapToDouble(block -> SettlementRules.horizontalDistance(block.pos(), pos)).min().orElse(Double.MAX_VALUE)));
    }

    /**
     * Sets the settlement name chosen by the settlers.
     *
     * @param settlement the settlement
     * @param name       the name
     */
    public void setName(Settlement settlement, String name) {
        settlement.setName(Optional.of(name));
        changed();
    }

    /**
     * Sets the settlement colour; the outline, the job markers and the coloured name follow with the next {@link #revision()}.
     *
     * @param settlement the settlement
     * @param color      the colour as RGB, one of {@link SettlementColors#selectable()}
     */
    public void setColor(Settlement settlement, int color) {
        settlement.setColor(color);
        changed();
    }

    /**
     * The founding day of a settlement, its Day 1. A settlement that has none yet, as one from an older save, takes {@code today}
     * and keeps it. Only the save is marked: no client shows it, so the {@link #revision()} stays.
     *
     * @param settlement the settlement
     * @param today      the settler day of now ({@link DayClock})
     * @return the founding day
     */
    public long foundingDay(Settlement settlement, long today) {
        if (settlement.foundingDay().isEmpty()) {
            settlement.setHistory(settlement.history().withFoundingDay(today));
            setDirty();
        }
        return settlement.foundingDay().orElseThrow();
    }

    /**
     * Changes what the settlement keeps for the origins of its settlers. Only the save is marked: no client shows it, so the
     * {@link #revision()} stays.
     *
     * @param settlement the settlement
     * @param change     the new origins from the old ones
     */
    public void updateOrigins(Settlement settlement, UnaryOperator<SettlementOrigins> change) {
        settlement.setOrigins(change.apply(settlement.origins()));
        setDirty();
    }

    /**
     * Changes the places the settlement has been given maps to. As with the origins, only the save is marked.
     *
     * @param settlement the settlement
     * @param change     the new memory from the old one
     */
    public void updateMapMemory(Settlement settlement, UnaryOperator<MapMemory> change) {
        settlement.setMapMemory(change.apply(settlement.mapMemory()));
        setDirty();
    }

    /**
     * Changes what the settlement keeps for its inn. Only the save is marked: no client shows it, so the {@link #revision()} stays.
     *
     * @param settlement the settlement
     * @param change     the new inn state from the old one
     */
    public void updateInn(Settlement settlement, UnaryOperator<InnState> change) {
        settlement.setInn(change.apply(settlement.inn()));
        setDirty();
    }

    /** Replaces the couples. As with the inn, only the save is marked. */
    void setCouples(Settlement settlement, List<Couple> couples) {
        settlement.setCouples(couples);
        setDirty();
    }

    /**
     * Changes the record of the settlement's dead. Only the save is marked: nothing shows it to a client by itself.
     *
     * @param settlement the settlement
     * @param change     the new record from the old one
     */
    public void updateDead(Settlement settlement, UnaryOperator<DeadRecord> change) {
        settlement.setDead(change.apply(settlement.dead()));
        setDirty();
    }

    /**
     * Changes what an Infirmary keeps. Like the inn, only the save is marked: no client shows it.
     *
     * @param infirmary the JobBlock
     * @param change    the new state from the old one
     */
    public void updateInfirmary(SettlementBlock infirmary, UnaryOperator<InfirmaryState> change) {
        infirmary.setInfirmary(change.apply(infirmary.infirmary()));
        Settlement settlement = byPos.get(infirmary.pos());
        if (settlement != null) {
            settlement.forgetInfirmaryCaches();
        }
        setDirty();
    }

    /**
     * Marks the starting settlers of a settlement as arrived.
     *
     * @param settlement the settlement
     */
    public void settlersArrived(Settlement settlement) {
        settlement.setSettlersDue(Settlement.SETTLERS_ARRIVED);
        changed();
    }

    /**
     * @param player a player UUID
     * @return the in-game day on which the player last founded a settlement
     */
    public Optional<Long> lastFoundingDay(UUID player) {
        return Optional.ofNullable(lastFoundingDay.get(player));
    }

    /**
     * Records that a player founded a settlement.
     *
     * @param player the player UUID
     * @param day    the in-game day
     */
    public void recordFounding(UUID player, long day) {
        lastFoundingDay.put(player, day);
        setDirty();
    }

    Settlement create(long gameTime, int color, long settlersDue) {
        Settlement settlement = new Settlement(nextId++, Optional.empty(), gameTime, color, settlersDue, List.of(), List.of());
        settlements.put(settlement.id(), settlement);
        changed();
        return settlement;
    }

    void addBlock(Settlement settlement, SettlementBlock block) {
        settlement.put(block);
        index(settlement, block.pos());
        // Home Clerks change only when a Clerk JobBlock comes or goes; any other new JobBlock gets its own.
        if (Warehouses.isClerk(block)) {
            Warehouses.assignHomeClerks(settlement);
        } else {
            Warehouses.assignHomeClerk(settlement, block);
        }
        changed();
    }

    void addUnsettled(SettlementBlock block) {
        unsettled.put(block.pos(), block);
        byChunk.computeIfAbsent(ChunkPos.containing(block.pos()).pack(), key -> new HashSet<>()).add(block.pos());
        changed();
    }

    /** A JobBlock without a settlement joins one, connected. */
    void settle(Settlement settlement, SettlementBlock block) {
        unsettled.remove(block.pos());
        block.setConnected(true);
        addBlock(settlement, block);
    }

    Optional<Settlement> removeBlock(BlockPos pos) {
        if (unsettled.remove(pos) != null) {
            unindexChunk(pos);
            changed();
            return Optional.empty();
        }
        Settlement settlement = byPos.remove(pos);
        if (settlement == null) {
            return Optional.empty();
        }
        SettlementBlock removed = settlement.remove(pos);
        if (removed != null) {
            removed.everyone().forEach(settlement::endLostPost);
        }
        if (removed != null && Warehouses.isClerk(removed)) {
            Warehouses.assignHomeClerks(settlement);
        }
        unindexChunk(pos);
        changed();
        return Optional.of(settlement);
    }

    private void unindexChunk(BlockPos pos) {
        long chunk = ChunkPos.containing(pos).pack();
        Set<BlockPos> positions = byChunk.get(chunk);
        if (positions != null) {
            positions.remove(pos);
            if (positions.isEmpty()) {
                byChunk.remove(chunk);
            }
        }
    }

    void dissolve(Settlement settlement) {
        settlements.remove(settlement.id());
        settlement.hearths().forEach(pos -> unindexHearth(settlement, pos));
        changed();
    }

    /**
     * Sets what a settlement keeps of its shrine.
     *
     * @param settlement the settlement
     * @param state      the new state
     */
    public void setShrine(Settlement settlement, Shrine.State state) {
        if (!settlement.shrine().equals(state)) {
            settlement.setShrine(state);
            changed();
        }
    }

    /**
     * Sets a settlement's timed bonuses.
     *
     * @param settlement the settlement
     * @param bonuses    the new bonuses
     */
    public void setBonuses(Settlement settlement, Bonuses bonuses) {
        if (!settlement.bonuses().equals(bonuses)) {
            settlement.setBonuses(bonuses);
            changed();
        }
    }

    /**
     * Forgets every settlement, unsettled JobBlock and founding day of the dimension. The GameTests start each batch with it, so
     * the settlements of earlier tests do not pile up in the shared test world; the ids go on counting.
     */
    public void clear() {
        settlements.clear();
        byPos.clear();
        byChunk.clear();
        lastFoundingDay.clear();
        births.clear();
        dues.clear();
        unsettled.clear();
        hearthOwners.clear();
        extensions.clear();
        changed();
    }

    /**
     * Adds a hearth to a settlement.
     *
     * @param settlement the settlement, whose border holds the position
     * @param pos        where the hearth is
     */
    void addHearth(Settlement settlement, BlockPos pos) {
        if (settlement.addHearth(pos)) {
            indexHearth(settlement, pos);
            setDirty();
        }
    }

    /**
     * Removes a hearth from every settlement that has it.
     *
     * @param pos where the hearth was
     */
    void removeHearth(BlockPos pos) {
        Set<Integer> owners = hearthOwners.remove(pos);
        if (owners == null) {
            return;
        }
        for (int id : owners) {
            Settlement owner = settlements.get(id);
            if (owner == null) {
                throw new IllegalStateException("The hearth index holds settlement " + id + " at " + pos + ", which no longer exists");
            }
            owner.removeHearth(pos);
        }
        setDirty();
    }

    /**
     * Replaces the hearths of a settlement with the result of a scan.
     *
     * @param settlement the settlement
     * @param found      its hearths now
     */
    void setHearths(Settlement settlement, Set<BlockPos> found) {
        int before = settlement.hearthRevision();
        settlement.hearths().forEach(pos -> unindexHearth(settlement, pos));
        settlement.setHearths(found);
        settlement.hearths().forEach(pos -> indexHearth(settlement, pos));
        if (settlement.hearthRevision() != before) {
            setDirty();
        }
    }

    private void indexHearth(Settlement settlement, BlockPos pos) {
        hearthOwners.computeIfAbsent(pos.immutable(), key -> new HashSet<>()).add(settlement.id());
    }

    private void unindexHearth(Settlement settlement, BlockPos pos) {
        Set<Integer> owners = hearthOwners.get(pos);
        if (owners != null) {
            owners.remove(settlement.id());
            if (owners.isEmpty()) {
                hearthOwners.remove(pos);
            }
        }
    }

    /**
     * Marks the data as changed (saved and outline revision bumped).
     */
    void changed() {
        revision++;
        setDirty();
    }

    private void index(Settlement settlement, BlockPos pos) {
        byPos.put(pos, settlement);
        byChunk.computeIfAbsent(ChunkPos.containing(pos).pack(), key -> new HashSet<>()).add(pos);
    }
}
