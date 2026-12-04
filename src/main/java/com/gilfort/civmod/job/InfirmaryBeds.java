package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.InfirmaryState;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;

/**
 * The beds of an Infirmary (vault {@code Jobs/Doctor.md}): the player binds a bed to an Infirmary with the Scroll of
 * Assignment, the same bed again unbinds it. They are no settler beds ({@link SettlerBeds#freeBeds}) and no guest beds.
 */
public final class InfirmaryBeds {

    /** What clicking a bed with the Scroll bound to an Infirmary did. */
    public enum Result {
        /** The bed belongs to the Infirmary now. */
        BOUND,
        /** The bed belonged to the Infirmary and does not any more. */
        UNBOUND,
        /** The block is no bed. */
        NOT_A_BED,
        /** The bed lies outside the settlement border. */
        OUTSIDE,
        /** The bed lies further from the Infirmary than {@link InfirmaryBeds#radius}. */
        TOO_FAR,
        /** The Infirmary holds as many beds as its level allows. */
        FULL,
        /** A settler owns the bed or a converting Villager has it reserved, or an inn or another Infirmary holds it. */
        TAKEN,
        /** The bed is the respawn point of a player. */
        SPAWN_BED,
        /** The Scroll is not bound to an Infirmary of a settlement. */
        NO_INFIRMARY
    }

    private InfirmaryBeds() {
    }

    /**
     * @param block a JobBlock
     * @return whether it is an Infirmary
     */
    public static boolean isInfirmary(SettlementBlock block) {
        return block.jobType() == ModJobs.DOCTOR.get();
    }

    /**
     * @param infirmary an Infirmary
     * @return the beds it takes at its level
     */
    public static int capacity(SettlementBlock infirmary) {
        return DoctorNumbers.of(infirmary.jobType()).bedsPerLevelOrDefault() * infirmary.level();
    }

    /**
     * @param infirmary an Infirmary
     * @return how many beds are bound to it
     */
    public static int bound(SettlementBlock infirmary) {
        return infirmary.infirmary().beds().size();
    }

    /**
     * @param infirmary an Infirmary
     * @return how far from it a bed can be bound, in blocks
     */
    public static int radius(SettlementBlock infirmary) {
        return DoctorNumbers.of(infirmary.jobType()).bedRadiusOrDefault();
    }

    /**
     * Binds the bed at a position to the Infirmary, or unbinds it if it is bound to it already.
     *
     * @param level     the level
     * @param infirmary the Infirmary the Scroll is bound to
     * @param clicked   the clicked position (head or foot of a bed)
     * @return what happened
     */
    public static Result toggle(ServerLevel level, BlockPos infirmary, BlockPos clicked) {
        Optional<JobBlockSite> site = site(level, infirmary);
        if (site.isEmpty()) {
            return Result.NO_INFIRMARY;
        }
        Optional<BlockPos> head = SettlerBeds.head(level, clicked);
        if (head.isEmpty()) {
            return Result.NOT_A_BED;
        }
        BlockPos bed = head.get();
        SettlementData data = SettlementData.get(level);
        SettlementBlock block = site.get().block();
        dropGone(level, block);
        if (block.infirmary().heads().contains(bed)) {
            data.updateInfirmary(block, state -> state.withoutBed(bed));
            SettlerBeds.releasePoi(level, bed);
            return Result.UNBOUND;
        }
        Optional<Result> refusal = refusal(level, site.get(), bed);
        if (refusal.isPresent()) {
            return refusal.get();
        }
        data.updateInfirmary(block, state -> state.withBed(bed));
        // Like a settler's bed, it is no home for a Villager.
        SettlerBeds.takePoi(level, bed);
        return Result.BOUND;
    }

    private static Optional<Result> refusal(ServerLevel level, JobBlockSite infirmary, BlockPos bed) {
        Settlement settlement = infirmary.settlement();
        if (settlement.bedTaken(bed)) {
            return Optional.of(Result.TAKEN);
        }
        if (!JobAssignments.insideBorder(settlement, bed)) {
            return Optional.of(Result.OUTSIDE);
        }
        if (SettlerBeds.spawnBeds(level).contains(bed)) {
            return Optional.of(Result.SPAWN_BED);
        }
        double radius = radius(infirmary.block());
        if (bed.distSqr(infirmary.pos()) > radius * radius) {
            return Optional.of(Result.TOO_FAR);
        }
        if (bound(infirmary.block()) >= capacity(infirmary.block())) {
            return Optional.of(Result.FULL);
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------------- patients

    /**
     * @param level     the level
     * @param infirmary an Infirmary
     * @return its beds that a patient can be given: bound, still a bed, no patient's and nobody lies in it
     */
    public static List<BlockPos> freeBeds(ServerLevel level, BlockPos infirmary) {
        return site(level, infirmary).map(site -> freeBeds(level, site.block())).orElse(List.of());
    }

    private static List<BlockPos> freeBeds(ServerLevel level, SettlementBlock infirmary) {
        dropGone(level, infirmary);
        return infirmary.infirmary().beds().stream().filter(bed -> bed.patient().isEmpty() && !isSleptIn(level, bed.head()))
                .map(InfirmaryState.Bed::head).toList();
    }

    private static boolean isSleptIn(ServerLevel level, BlockPos head) {
        return level.isLoaded(head) && level.getBlockState(head).getValue(BedBlock.OCCUPIED);
    }

    /**
     * Gives a patient a bed of the Infirmary: it keeps the one it has there, else it gets a free one and any bed it had at
     * another Infirmary is free again. The patient goes to bed at its next decision and lies there until
     * {@link #release released}.
     *
     * @param level     the level
     * @param infirmary an Infirmary
     * @param patient   a settler of the Infirmary's settlement
     * @return the head of its bed, empty if there is no free one (nothing changed then)
     */
    public static Optional<BlockPos> assign(ServerLevel level, BlockPos infirmary, UUID patient) {
        Optional<JobBlockSite> site = site(level, infirmary);
        if (site.isEmpty()) {
            return Optional.empty();
        }
        SettlementBlock block = site.get().block();
        dropGone(level, block);
        Optional<BlockPos> held = block.infirmary().bedOf(patient);
        if (held.isPresent()) {
            return held;
        }
        Optional<BlockPos> free = freeBeds(level, block).stream().findFirst();
        free.ifPresent(head -> {
            release(level, site.get().settlement(), patient);
            SettlementData.get(level).updateInfirmary(block, state -> state.withPatient(head, patient));
        });
        return free;
    }

    /**
     * The bed a patient is given.
     *
     * @param infirmary the Infirmary of the bed
     * @param head      the head of the bed
     */
    record Given(BlockPos infirmary, BlockPos head) {
    }

    /**
     * @param level      the level
     * @param settlement the patient's settlement
     * @param patient    a settler
     * @return the head of the Infirmary bed it is given, empty if it has none (a bed that is gone is none)
     */
    public static Optional<BlockPos> bedOf(ServerLevel level, Settlement settlement, UUID patient) {
        return given(level, settlement, patient).map(Given::head);
    }

    /** {@link #bedOf} with the Infirmary the bed belongs to. It changes nothing, as it is asked every tick. */
    static Optional<Given> given(ServerLevel level, Settlement settlement, UUID patient) {
        return holding(settlement, patient).flatMap(block -> block.infirmary().bedOf(patient)
                .filter(head -> !isGone(level, head))
                .map(head -> new Given(block.pos(), head)));
    }

    /**
     * Drops the bindings of gone beds at the Infirmary whose bed the patient is given.
     *
     * @param level      the level
     * @param settlement the patient's settlement
     * @param patient    a settler, with a bed or without
     */
    static void dropGoneBeds(ServerLevel level, Settlement settlement, UUID patient) {
        holding(settlement, patient).ifPresent(block -> dropGone(level, block));
    }

    /**
     * Frees the bed of a patient; it gets up at its next decision.
     *
     * @param level      the level
     * @param settlement the patient's settlement
     * @param patient    a settler, with a bed or without
     */
    public static void release(ServerLevel level, Settlement settlement, UUID patient) {
        holding(settlement, patient)
                .ifPresent(block -> SettlementData.get(level).updateInfirmary(block, state -> state.withoutPatient(patient)));
    }

    /** The Infirmary whose bed a patient is given; a patient has one bed at most ({@link #assign}). */
    private static Optional<SettlementBlock> holding(Settlement settlement, UUID patient) {
        // Only for a patient are the blocks looked through: the settlement knows who has a bed.
        if (!settlement.hasInfirmaryBed(patient)) {
            return Optional.empty();
        }
        return settlement.blocks().stream().filter(block -> block.infirmary().bedOf(patient).isPresent()).findFirst();
    }

    // ---------------------------------------------------------------- helpers

    private static Optional<JobBlockSite> site(ServerLevel level, BlockPos infirmary) {
        return JobBlockSite.at(level, infirmary).filter(site -> isInfirmary(site.block()));
    }

    private static boolean isGone(ServerLevel level, BlockPos head) {
        return level.isLoaded(head) && SettlerBeds.head(level, head).filter(head::equals).isEmpty();
    }

    /** A bound bed that is no bed any more falls away, as at the inn. One in an unloaded chunk is left as it is. */
    private static void dropGone(ServerLevel level, SettlementBlock infirmary) {
        List<BlockPos> gone = infirmary.infirmary().heads().stream().filter(head -> isGone(level, head)).toList();
        for (BlockPos head : gone) {
            SettlementData.get(level).updateInfirmary(infirmary, state -> state.withoutBed(head));
            SettlerBeds.releasePoi(level, head);
        }
    }
}
