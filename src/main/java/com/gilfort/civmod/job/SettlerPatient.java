package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * A hurt settler's visit to an Infirmary (vault {@code Jobs/Doctor.md}, spec #368). At each decision a settler below full
 * health looks for the nearest Infirmary of its settlement with a Doctor on shift and walks there instead of working,
 * taking a break, resting or going to the Tavern. There it waits in the {@link InfirmaryQueue} until its Doctor is done
 * with it ({@link DoctorTreatment}). Sleep, meals, a running delivery, a mission departure, a flight, a fight and a help
 * call go first. One look at the JobBlocks of the settlement per hurt settler and decision; nobody searches for patients.
 * <p>
 * Not saved: after loading the settler looks again at its next decision.
 */
final class SettlerPatient {

    /** How long a settler the Doctor had nothing for looks for no Infirmary. */
    private static final long SENT_HOME_TICKS = DayClock.HOUR_TICKS;

    private final SettlerWork shell;
    private final Settler settler;
    /** The Infirmary the settler visits, null while it visits none. */
    private @Nullable BlockPos infirmary;
    /** The game time from which the settler looks for an Infirmary again. */
    private long sentHomeUntil;

    SettlerPatient(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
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
        if (needsTreatment(level)) {
            InfirmaryQueue.arrive(level, at, settler.getUUID());
        }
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
                && !shell.fighting() && !shell.delivering() && !shell.doctors().worksAsDoctor(level);
    }

    /** The nearest Infirmary (straight line) of the settlement that is connected, loaded and has a Doctor on shift. */
    private Optional<BlockPos> nearest(ServerLevel level) {
        BlockPos from = settler.blockPosition();
        return SettlementData.get(level).settlement(settler.getSettlementId()).stream()
                .flatMap(settlement -> settlement.blocks().stream())
                .filter(block -> block.jobType() == ModJobs.DOCTOR.get() && block.connected() && level.isLoaded(block.pos()))
                .sorted(Comparator.comparingDouble((SettlementBlock block) -> block.pos().distSqr(from)))
                .filter(block -> staffed(level, block))
                .map(SettlementBlock::pos)
                .findFirst();
    }

    private static boolean staffed(ServerLevel level, SettlementBlock block) {
        return block.assignees().stream()
                .filter(assignee -> assignee.job() == ModJobs.DOCTOR.get())
                .anyMatch(assignee -> level.getEntity(assignee.id()) instanceof Settler doctor
                        && doctor.getWork().doctors().onShift(level, block.pos()));
    }
}
