package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * A hurt settler's visit to an Infirmary (vault {@code Jobs/Doctor.md}, spec #368). At each decision a settler below full
 * health looks for the nearest Infirmary of its settlement with a Doctor on shift and walks there instead of working,
 * taking a break, resting or going to the Tavern. A severe one takes the nearest with a free bed first, and once the Doctor
 * had neither a bed nor a potion for it, only such an Infirmary. There it waits in the {@link InfirmaryQueue} until its
 * Doctor is done with it or gives it a bed ({@link DoctorTreatment}, {@link InfirmaryBedRest}). Sleep, meals, a running
 * delivery, a mission departure, a flight, a fight and a help call go first. One look at the JobBlocks of the settlement per
 * hurt settler and decision; nobody searches for patients.
 * <p>
 * Not saved: after loading the settler looks again at its next decision.
 */
final class SettlerPatient {

    /** How long a settler the Doctor had nothing for looks for no Infirmary. */
    private static final long SENT_HOME_TICKS = DayClock.HOUR_TICKS;
    private static final String WAITING_KEY = "civmod.settler.status.waiting_for_doctor";
    private static final String TREATED_KEY = "civmod.settler.status.being_treated";
    private static final String RESTING_KEY = "civmod.settler.status.resting_at_infirmary";

    private final SettlerWork shell;
    private final GuardLoop guards;
    private final Settler settler;
    /** The Infirmary the settler visits, null while it visits none. */
    private @Nullable BlockPos infirmary;
    /** The game time from which the settler looks for an Infirmary again. */
    private long sentHomeUntil;
    /**
     * A severe patient the Doctor had neither a bed nor a potion for: it lies at home and comes again only to an Infirmary
     * with a free bed.
     */
    private boolean waitsForBed;

    SettlerPatient(SettlerWork shell, GuardLoop guards) {
        this.shell = shell;
        this.guards = guards;
        this.settler = shell.settler();
    }

    /**
     * @param settler a settler
     * @return it as a patient of an Infirmary
     */
    static SettlerPatient of(Settler settler) {
        return settler.getWork().patient();
    }

    /**
     * @param level the level
     * @return whether the settler wants a treatment: it is below full health and was not just sent home
     */
    boolean needsTreatment(ServerLevel level) {
        return settler.getHealth() < settler.getMaxHealth() && level.getGameTime() >= sentHomeUntil;
    }

    /**
     * Called with what the Schedule decided; a settler that no longer visits gives up its place in the queue.
     *
     * @param level   the level
     * @param intent  the intent of the decision; {@link Schedule.Intent#CONTINUE} stands for a work break
     * @param dayTime the day time of the decision
     * @return the walk to an Infirmary (or on at it) if the visit takes the place of the intent, else empty
     */
    Optional<BodyStep> visit(ServerLevel level, Schedule.Intent intent, long dayTime) {
        if (!SettlerHealing.isSevere(settler)) {
            waitsForBed = false;
        }
        Optional<BlockPos> found = givesWay(intent) && needsTreatment(level) && free(level, dayTime) ? nearest(level) : Optional.empty();
        BlockPos before = infirmary;
        if (before != null && !found.equals(Optional.of(before))) {
            InfirmaryQueue.leave(level, before, settler.getUUID());
        }
        infirmary = found.orElse(null);
        return found.map(pos -> new BodyStep.Walk(Schedule.Activity.PATIENT, pos, SettlerWork.REACH));
    }

    /**
     * Called every tick the settler stands at its Infirmary: it waits there, facing the block.
     *
     * @param level the level
     * @param at    the Infirmary
     */
    void waitAt(ServerLevel level, BlockPos at) {
        settler.getNavigation().stop();
        settler.getLookControl().setLookAt(Vec3.atCenterOf(at));
        // A patient that was just given a bed is not treated on its way there.
        if (needsTreatment(level) && !shell.bedRest().hasBed(level)) {
            InfirmaryQueue.arrive(level, at, settler.getUUID());
        }
    }

    /**
     * The Doctor gave the settler a bed: it goes there at its next decision.
     *
     * @param level the level
     * @param from  the Infirmary
     */
    void admitted(ServerLevel level, BlockPos from) {
        sentHomeUntil = 0L;
        waitsForBed = false;
        InfirmaryQueue.leave(level, from, settler.getUUID());
        shell.bedRest().admitted(level);
    }

    /**
     * The Doctor has neither a bed nor a potion for this severe patient: it lies at home, untreated.
     *
     * @param level the level
     * @param from  the Infirmary
     */
    void sendToOwnBed(ServerLevel level, BlockPos from) {
        waitsForBed = true;
        InfirmaryQueue.leave(level, from, settler.getUUID());
    }

    /** @return whether the Doctor sent the settler to its own bed to wait for a bed of an Infirmary */
    boolean waitsForBed() {
        return waitsForBed;
    }

    /** The settler, a Doctor, can treat itself again. */
    void stopWaitingForBed() {
        waitsForBed = false;
    }

    /**
     * The Doctor has nothing for this settler: it goes back to its day and heals by itself.
     *
     * @param level the level
     * @param from  the Infirmary
     */
    void sendHome(ServerLevel level, BlockPos from) {
        sentHomeUntil = level.getGameTime() + SENT_HOME_TICKS;
        InfirmaryQueue.leave(level, from, settler.getUUID());
    }

    /**
     * What the settler window says about a patient: it walks to an Infirmary or waits there, it lies in a bed, or a Doctor
     * has it. A Guard that fights is not shown as a patient.
     *
     * @return the status, empty while the settler is none
     */
    Optional<Component> statusText() {
        if (!(settler.level() instanceof ServerLevel level) || guards.fighting()) {
            return Optional.empty();
        }
        InfirmaryBedRest bedRest = shell.bedRest();
        return switch (shell.activity()) {
            case PATIENT -> Optional.ofNullable(infirmary).map(at -> statusAt(level, at, WAITING_KEY));
            case GO_TO_BED, SLEEP -> bedRest.heldInfirmary().map(at -> statusAt(level, at, RESTING_KEY))
                    // A severe one at home waits for a Doctor that can take it.
                    .or(() -> bedRest.holdsOwnBed() ? Optional.of(Component.translatable(WAITING_KEY)) : Optional.empty());
            default -> Optional.empty();
        };
    }

    /** "Being treated" while a Doctor of the Infirmary has the settler, else the given status. */
    private Component statusAt(ServerLevel level, BlockPos at, String otherwise) {
        return Component.translatable(InfirmaryQueue.treated(level, at, settler.getUUID()) ? TREATED_KEY : otherwise);
    }

    /** Whether the visit goes before what the settler would do. */
    private static boolean givesWay(Schedule.Intent intent) {
        return switch (intent) {
            case WORK, REST, GO_TO_TAVERN, CONTINUE -> true;
            default -> false;
        };
    }

    /** Nothing else has a stronger claim on the settler. A flight, a retreat and a help call hold its decisions anyway. */
    private boolean free(ServerLevel level, long dayTime) {
        MissionLoop missions = shell.missions();
        return !settler.isHomeless() && !settler.isVisitor() && !settler.isAway()
                && !missions.departed() && !missions.leading() && !missions.departureDue(dayTime)
                && !guards.fighting() && !shell.delivering() && (waitsForBed || !shell.doctors().worksAsDoctor(level))
                // A patient with a bed goes there, also while something else goes first.
                && !shell.bedRest().hasBed(level);
    }

    /**
     * The nearest Infirmary (straight line) of the settlement that is connected, loaded and has a Doctor on shift. A severe
     * settler takes the nearest one with a free bed before that; one that waits for a bed takes no other.
     */
    private Optional<BlockPos> nearest(ServerLevel level) {
        BlockPos from = settler.blockPosition();
        List<BlockPos> staffed = SettlementData.get(level).settlement(settler.getSettlementId()).stream()
                .flatMap(settlement -> settlement.blocks().stream())
                .filter(block -> InfirmaryBeds.isInfirmary(block) && block.connected() && level.isLoaded(block.pos()))
                .sorted(Comparator.comparingDouble((SettlementBlock block) -> block.pos().distSqr(from)))
                .filter(block -> staffed(level, block))
                .map(SettlementBlock::pos)
                .toList();
        if (!SettlerHealing.isSevere(settler)) {
            return staffed.stream().findFirst();
        }
        Optional<BlockPos> withBed = staffed.stream().filter(pos -> !InfirmaryBeds.freeBeds(level, pos).isEmpty()).findFirst();
        return waitsForBed ? withBed : withBed.or(() -> staffed.stream().findFirst());
    }

    private static boolean staffed(ServerLevel level, SettlementBlock block) {
        return block.assignees().stream()
                .filter(assignee -> assignee.job() == ModJobs.DOCTOR.get())
                .anyMatch(assignee -> level.getEntity(assignee.id()) instanceof Settler doctor
                        && doctor.getWork().doctors().onShift(level, block.pos()));
    }
}
