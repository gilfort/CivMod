package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.util.ExtraCodecs;

/**
 * What an Infirmary keeps (vault {@code Jobs/Doctor.md}): the beds bound to it with the patient each one is given to, and
 * its heal pool. Saved with the JobBlock, so it goes with the block. Immutable: change it with
 * {@link SettlementData#updateInfirmary}.
 *
 * @param beds the bound beds in the order they were bound
 * @param pool the heal pool: the points of used up potions that no patient has got yet
 */
public record InfirmaryState(List<Bed> beds, int pool) {

    /** No bed is bound and the pool is empty. */
    public static final InfirmaryState NONE = new InfirmaryState(List.of(), 0);

    /** Save codec; a save from before the Infirmary had beds or a pool holds none. */
    static final Codec<InfirmaryState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Bed.CODEC.listOf().optionalFieldOf("beds", List.of()).forGetter(InfirmaryState::beds),
            ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("pool", 0).forGetter(InfirmaryState::pool)
    ).apply(instance, InfirmaryState::new));

    /**
     * A bound bed.
     *
     * @param head    the head position of the bed
     * @param patient the settler the bed is given to, empty while it is free
     */
    public record Bed(BlockPos head, Optional<UUID> patient) {

        private static final Codec<Bed> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BlockPos.CODEC.fieldOf("pos").forGetter(Bed::head),
                UUIDUtil.CODEC.optionalFieldOf("patient").forGetter(Bed::patient)
        ).apply(instance, Bed::new));
    }

    public InfirmaryState {
        beds = List.copyOf(beds);
    }

    /**
     * @return the head positions of the bound beds
     */
    public List<BlockPos> heads() {
        return beds.stream().map(Bed::head).toList();
    }

    /**
     * @return the settlers given a bed here
     */
    Stream<UUID> patients() {
        return beds.stream().flatMap(bed -> bed.patient().stream());
    }

    /**
     * @param patient a settler
     * @return the head of the bed it is given here, empty if none
     */
    public Optional<BlockPos> bedOf(UUID patient) {
        return beds.stream().filter(bed -> bed.patient().filter(patient::equals).isPresent()).map(Bed::head).findFirst();
    }

    /**
     * @param head the head of a bed that is not bound yet
     * @return the state with the bed bound and free
     */
    public InfirmaryState withBed(BlockPos head) {
        List<Bed> bound = new ArrayList<>(beds);
        bound.add(new Bed(head.immutable(), Optional.empty()));
        return new InfirmaryState(bound, pool);
    }

    /**
     * @param head the head of a bed
     * @return the state without that bed; its patient has none any more
     */
    public InfirmaryState withoutBed(BlockPos head) {
        return new InfirmaryState(beds.stream().filter(bed -> !bed.head().equals(head)).toList(), pool);
    }

    /**
     * @param head    the head of a bound bed
     * @param patient the settler the bed is given to
     * @return the state with the bed given to it
     */
    public InfirmaryState withPatient(BlockPos head, UUID patient) {
        return changed(bed -> bed.head().equals(head) ? new Bed(bed.head(), Optional.of(patient)) : bed);
    }

    /**
     * @param patient a settler
     * @return the state with its bed free
     */
    public InfirmaryState withoutPatient(UUID patient) {
        return changed(bed -> bed.patient().filter(patient::equals).isPresent() ? new Bed(bed.head(), Optional.empty()) : bed);
    }

    /**
     * @return the state with every bed free
     */
    InfirmaryState withoutPatients() {
        return changed(bed -> new Bed(bed.head(), Optional.empty()));
    }

    /**
     * @param points the points in the heal pool
     * @return the state with that many points
     */
    public InfirmaryState withPool(int points) {
        return new InfirmaryState(beds, points);
    }

    private InfirmaryState changed(UnaryOperator<Bed> change) {
        return new InfirmaryState(beds.stream().map(change).toList(), pool);
    }
}
