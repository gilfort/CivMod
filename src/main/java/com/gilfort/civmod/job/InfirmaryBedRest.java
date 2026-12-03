package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;

/**
 * A settler as a patient with a bed of an Infirmary (vault {@code Jobs/Doctor.md}). While it is given one
 * ({@link InfirmaryBeds#assign}) it goes there and lies in it by day and by night, and the {@link Schedule} is not asked:
 * nothing wakes it or sends it elsewhere until it is {@link InfirmaryBeds#release released}. A meal that is running or a
 * delivery is finished first, and a mission departure gets it up. A hungry patient eats from its pockets where it lies; with empty pockets it gets up for its
 * meal, keeps the bed and comes back. Like {@link SettlerRest} it answers the shell with a {@link BodyStep}; only the shell walks
 * the settler and sets its activity.
 */
final class InfirmaryBedRest {

    private final SettlerWork shell;
    private final Settler settler;
    /** The bed the settler is sent to or lies in; null without one. Not saved: the Infirmary holds the assignment. */
    private @Nullable BlockPos held;

    /**
     * @param shell the Settler Shell
     */
    InfirmaryBedRest(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    /**
     * What the patient does at this decision.
     *
     * @param level   the level
     * @param day     the day
     * @param dayTime the day time of the decision
     * @return walk to the bed, stay in it or wait; empty while the settler's normal day goes on (no bed, a mission
     *         departure, or something else that goes first)
     */
    Optional<BodyStep> step(ServerLevel level, long day, long dayTime) {
        Optional<BlockPos> bed = bed(level);
        // A mission departure goes before the bed: a hurt settler's reservation goes back to the board there.
        if (bed.isEmpty() || shell.missions().departureDue(dayTime)) {
            getUp();
            return Optional.empty();
        }
        if (somethingGoesFirst()) {
            return Optional.empty();
        }
        if (held == null) {
            shell.dropOtherPlans(level);
        }
        held = bed.get();
        boolean lies = liesIn(held);
        if (settler.getFood().level() < SettlerFood.HUNGRY) {
            if (lies && shell.meals().eatFromPockets(level, day)) {
                return Optional.of(BodyStep.STAY);
            }
            if (shell.mealDue(level, day, dayTime)) {
                getUp();
                return Optional.empty();
            }
        }
        if (lies) {
            return Optional.of(BodyStep.STAY);
        }
        if (settler.getFlight().recentlyThreatened(level.getGameTime())) {
            return Optional.of(BodyStep.STOP);
        }
        return Optional.of(new BodyStep.Walk(Activity.GO_TO_BED, held, SettlerWork.REACH));
    }

    /**
     * @param level the level
     * @return whether the settler lies in the Infirmary bed it is given
     */
    boolean liesInBed(ServerLevel level) {
        return bed(level).filter(this::liesIn).isPresent();
    }

    private Optional<BlockPos> bed(ServerLevel level) {
        return SettlementData.get(level).settlement(settler.getSettlementId())
                .flatMap(settlement -> InfirmaryBeds.bedOf(level, settlement, settler.getUUID()));
    }

    private boolean somethingGoesFirst() {
        return settler.getFood().isForaging() || switch (shell.activity()) {
            case EATING, FETCH_FOOD, WAIT_FOR_FOOD, FORAGE, DELIVER, TALK -> true;
            case IDLE, JOB, GO_TO_BED, SLEEP, TAVERN, ORDER_DRINK, PATIENT -> false;
        };
    }

    private boolean liesIn(BlockPos bed) {
        return settler.isSleeping() && !settler.isSleepingWithoutBed() && settler.getSleepingPos().filter(bed::equals).isPresent();
    }

    /** The settler gets up from the bed it was sent to, or stops on the way there. */
    private void getUp() {
        BlockPos bed = held;
        held = null;
        if (bed != null) {
            shell.leaveBed(bed);
        }
    }

    /**
     * The settler arrived somewhere to lie down.
     *
     * @param level the level
     * @param at    where it arrived
     * @return whether that is the bed it was sent to as a patient: then it lies in it, or stands by it while someone else
     *         does
     */
    boolean lieDown(ServerLevel level, @Nullable BlockPos at) {
        BlockPos bed = held;
        if (bed == null || !bed.equals(at)) {
            return false;
        }
        if (SettlerBeds.head(level, bed).isPresent() && !level.getBlockState(bed).getValue(BedBlock.OCCUPIED)) {
            settler.startSleeping(bed);
        }
        return true;
    }
}
