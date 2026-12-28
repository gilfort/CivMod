package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;

/**
 * A settler as a patient in bed (vault {@code Jobs/Doctor.md}, spec #368), by day and by night, with the {@link Schedule}
 * not asked: nothing wakes it or sends it elsewhere. Two beds can hold it:
 * <ul>
 * <li>the bed of an Infirmary it is given ({@link InfirmaryBeds#assign}), until it is full or released. The Doctor treats it
 * there ({@link DoctorTreatment}).</li>
 * <li>its own rest place (its bed, else the camp) while it is severely injured and has no Infirmary bed: without a Doctor,
 * or when the Doctor had neither a bed nor a potion for it. It gets up as soon as a Doctor can take it
 * ({@link SettlerPatient#visit}) or it is no longer severe. A Guard never does: it waits at its post.</li>
 * </ul>
 * A meal that is running or a delivery is finished first, and a mission departure gets it up. A hungry patient eats from its
 * pockets where it lies; with empty pockets it gets up for its meal, keeps its bed and comes back. A hurt Doctor lies in bed
 * only while it has nothing to treat itself with ({@link DoctorLoop#treatsItself}). Like {@link SettlerRest} it answers the
 * shell with a {@link BodyStep}; only the shell walks the settler and sets its activity. In catch-up it walks nowhere: such a
 * settler only does no work ({@link #keptInBed}).
 */
final class InfirmaryBedRest {

    /** Marks that no dose was counted yet. */
    private static final long NO_HOUR = Long.MIN_VALUE;

    private final SettlerWork shell;
    private final Settler settler;
    /** The bed or rest place the settler is sent to or lies in; null without one. Not saved. */
    private @Nullable BlockPos held;
    /** The Infirmary of the held bed; null while the held place is the settler's own. */
    private @Nullable BlockPos infirmary;
    /** The clock hour of the last dose, or of the day it got the bed; not saved, so after loading the first look notes it. */
    private long doseHour = NO_HOUR;
    /** The game time from which the patient waits for the Doctor again. */
    private long askAgainAt;

    /**
     * @param shell the Settler Shell
     */
    InfirmaryBedRest(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    /**
     * @param settler a settler
     * @return it as a patient in bed
     */
    static InfirmaryBedRest of(Settler settler) {
        return settler.getWork().bedRest();
    }

    /**
     * What the patient does at this decision.
     *
     * @param level   the level
     * @param day     the day
     * @param dayTime the day time of the decision
     * @return walk to the bed, stay in it, wait, or walk to a Doctor from its own bed; empty while the settler's normal day
     *         goes on (not in need of a bed, a mission departure, or something else that goes first)
     */
    Optional<BodyStep> step(ServerLevel level, long day, long dayTime) {
        Optional<InfirmaryBeds.Given> given = keptBed(level, day, dayTime);
        // A mission departure goes before the bed: a hurt settler's reservation goes back to the board there.
        if (shell.missions().departureDue(dayTime) || given.isEmpty() && !laidUp(level, day, dayTime)) {
            getUp();
            return Optional.empty();
        }
        if (somethingGoesFirst()) {
            return Optional.empty();
        }
        if (held != null && !given.map(InfirmaryBeds.Given::infirmary).equals(Optional.ofNullable(infirmary))) {
            getUp();
        }
        boolean lies = given.map(bed -> liesIn(bed.head())).orElseGet(this::liesAtHome);
        if (settler.getFood().level() < SettlerFood.HUNGRY) {
            if (lies && shell.meals().eatFromPockets(level, day)) {
                return Optional.of(BodyStep.STAY);
            }
            if (shell.mealDue(level, day, dayTime)) {
                getUp();
                return Optional.empty();
            }
        }
        return Optional.of(given.isPresent() ? inInfirmaryBed(level, given.get(), lies) : atHome(level, day, dayTime, lies));
    }

    /** The Infirmary bed the settler keeps: a patient that is full, or a Doctor that can treat itself, gives it up. */
    private Optional<InfirmaryBeds.Given> keptBed(ServerLevel level, long day, long dayTime) {
        dropGoneBeds(level);
        Optional<InfirmaryBeds.Given> given = given(level);
        if (given.isPresent() && (full() || shell.doctors().treatsItself(level, day, dayTime))) {
            release(level);
            return Optional.empty();
        }
        return given;
    }

    private boolean full() {
        return settler.getHealth() >= settler.getMaxHealth();
    }

    private void dropGoneBeds(ServerLevel level) {
        SettlementData.get(level).settlement(settler.getSettlementId())
                .ifPresent(settlement -> InfirmaryBeds.dropGoneBeds(level, settlement, settler.getUUID()));
    }

    private void release(ServerLevel level) {
        SettlementData.get(level).settlement(settler.getSettlementId())
                .ifPresent(settlement -> InfirmaryBeds.release(level, settlement, settler.getUUID()));
    }

    /** Whether the settler is hurt so badly that it lies at home unless an Infirmary has a bed or a treatment for it. */
    private boolean laidUp(ServerLevel level, long day, long dayTime) {
        return badlyHurt() && !shell.doctors().treatsItself(level, day, dayTime);
    }

    /** Severely injured and a settler that lies down for it: not a Guard, which waits at its post, and not one that is away. */
    private boolean badlyHurt() {
        return SettlerHealing.isSevere(settler) && !GuardDuty.holdsGuardJob(settler) && !settler.isHomeless() && !settler.isVisitor()
                && !settler.isAway() && !shell.missions().departed() && !shell.missions().leading();
    }

    private BodyStep inInfirmaryBed(ServerLevel level, InfirmaryBeds.Given given, boolean lies) {
        if (held == null) {
            shell.dropOtherPlans(level);
        }
        held = given.head();
        infirmary = given.infirmary();
        if (lies) {
            return BodyStep.STAY;
        }
        // Nor does a Guard that was just hit: it gets to hit back first.
        if (settler.getFlight().recentlyThreatened(level.getGameTime()) || shell.guardRetreat().attacker().isPresent()) {
            return BodyStep.STOP;
        }
        return new BodyStep.Walk(Activity.GO_TO_BED, given.head(), SettlerWork.REACH);
    }

    /** The severe settler without an Infirmary bed: to a Doctor that can take it, else it lies at its own rest place. */
    private BodyStep atHome(ServerLevel level, long day, long dayTime, boolean lies) {
        Optional<BodyStep> visit = shell.patient().visit(level, Schedule.Intent.WORK, dayTime);
        if (visit.isPresent()) {
            getUp();
            shell.getOutOfBed();
            shell.dropOtherPlans(level);
            return visit.get();
        }
        if (held == null) {
            shell.dropOtherPlans(level);
        }
        if (lies) {
            return BodyStep.STAY;
        }
        if (settler.getFlight().recentlyThreatened(level.getGameTime())) {
            return BodyStep.STOP;
        }
        BodyStep toBed = shell.rest().evening(level, day, true, shell.activity());
        infirmary = null;
        if (toBed instanceof BodyStep.Walk walk) {
            held = walk.target();
        } else if (held == null) {
            // Asleep there since the night.
            held = shell.rest().restPlace().map(SettlerWork.RestPlace::pos).orElse(null);
        }
        return toBed;
    }

    private boolean liesAtHome() {
        return held != null && infirmary == null && settler.isSleeping() && shell.activity() == Activity.SLEEP;
    }

    /**
     * @param level the level
     * @return whether the settler lies in the Infirmary bed it is given
     */
    boolean liesInBed(ServerLevel level) {
        return given(level).map(InfirmaryBeds.Given::head).filter(this::liesIn).isPresent();
    }

    /** @return whether the settler walks to, or lies in, the Infirmary bed it is given */
    boolean holdsInfirmaryBed() {
        return heldInfirmary().isPresent();
    }

    /** @return the Infirmary of the bed the settler walks to or lies in, empty without one */
    Optional<BlockPos> heldInfirmary() {
        return held == null ? Optional.empty() : Optional.ofNullable(infirmary);
    }

    /** @return whether the settler, severely injured, walks to or lies in its own rest place */
    boolean holdsOwnBed() {
        return held != null && infirmary == null;
    }

    /**
     * @param level the level
     * @return whether the settler is given an Infirmary bed
     */
    boolean hasBed(ServerLevel level) {
        return given(level).isPresent();
    }

    /**
     * @param level the level
     * @param at    an Infirmary
     * @return whether the settler lies in the bed that Infirmary gave it
     */
    boolean liesAt(ServerLevel level, BlockPos at) {
        return given(level).filter(given -> given.infirmary().equals(at) && liesIn(given.head())).isPresent();
    }

    // ---------------------------------------------------------------- catch-up

    /**
     * Whether the settler stays in bed through missed time and does no work: it is given an Infirmary bed, or it is severely
     * injured and would lie at home.
     *
     * @param level the level
     * @return whether it does
     */
    boolean keptInBed(ServerLevel level) {
        return hasBed(level) || badlyHurt();
    }

    /**
     * A patient that healed up in missed time gives its bed up and works again from the next simulated hour.
     *
     * @param level the level
     */
    void releaseIfFull(ServerLevel level) {
        dropGoneBeds(level);
        if (full() && hasBed(level)) {
            release(level);
        }
    }

    // ---------------------------------------------------------------- the treatment in bed

    /**
     * Called every tick the settler sleeps: a hurt patient in its Infirmary bed waits for the Doctor in the
     * {@link InfirmaryQueue}, unless the Doctor just had nothing for it.
     *
     * @param level the level
     */
    void waitForDoctor(ServerLevel level) {
        BlockPos at = infirmary;
        BlockPos bed = held;
        if (at != null && bed != null && level.getGameTime() >= askAgainAt && liesIn(bed) && shell.patient().needsTreatment(level)) {
            InfirmaryQueue.arrive(level, at, settler.getUUID());
        }
    }

    /**
     * The Doctor gave the settler a bed: its first dose comes with the next hour.
     *
     * @param level the level
     */
    void admitted(ServerLevel level) {
        doseHour = hour(level);
        askAgainAt = 0L;
    }

    /**
     * @param level the level
     * @return whether a patient in bed gets its next dose: one for each in-game hour
     */
    boolean doseDue(ServerLevel level) {
        if (doseHour == NO_HOUR) {
            doseHour = hour(level);
        }
        return hour(level) != doseHour;
    }

    /**
     * The patient got a dose in bed.
     *
     * @param level the level
     */
    void dosed(ServerLevel level) {
        doseHour = hour(level);
        askLater(level);
    }

    /**
     * The Doctor has nothing for the patient in bed now: it waits again a decision later.
     *
     * @param level the level
     */
    void askLater(ServerLevel level) {
        askAgainAt = level.getGameTime() + SettlerWork.DECISION_INTERVAL;
    }

    private static long hour(ServerLevel level) {
        return Math.floorDiv(level.getOverworldClockTime(), DayClock.HOUR_TICKS);
    }

    private Optional<InfirmaryBeds.Given> given(ServerLevel level) {
        return SettlementData.get(level).settlement(settler.getSettlementId())
                .flatMap(settlement -> InfirmaryBeds.given(level, settlement, settler.getUUID()));
    }

    private boolean somethingGoesFirst() {
        return settler.getFood().isForaging() || shell.delivering() || switch (shell.activity()) {
            case EATING, FETCH_FOOD, WAIT_FOR_FOOD, FORAGE, DELIVER, TALK -> true;
            case IDLE, JOB, GO_TO_BED, SLEEP, TAVERN, ORDER_DRINK, PATIENT, SCHOOL, STUDY -> false;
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
        if (infirmary == null || bed == null || !bed.equals(at)) {
            return false;
        }
        if (SettlerBeds.head(level, bed).isPresent() && !level.getBlockState(bed).getValue(BedBlock.OCCUPIED)) {
            settler.startSleeping(bed);
        }
        return true;
    }
}
