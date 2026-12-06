package com.gilfort.civmod.job;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Graves;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * An Undertaker's visit to a grave (vault {@code Jobs/Undertaker.md}): with a Totem in its Mortuary and no corpse to fetch it walks to
 * the oldest grave of its settlement that it can reach ({@link DeadTargets#nextGrave}), holds the ceremony there, which takes the same
 * time at every level, and revives the settler in the grave ({@link Graves#revive}). The Totem is used up unless the Undertaker's skill
 * keeps it ({@link MortuaryTotems#spend}).
 * <p>
 * The walk is no trip to a corpse: it has no speed bonus and no extra hearts, and it uses a state of its own and never the fetch or the
 * carry of {@link UndertakerLoop}. The grave is claimed on the record of the dead while the Undertaker is on its way, and the claim is
 * given back when the visit ends however it ends. The Undertaker is never teleported to a grave: one it cannot reach is left for the
 * rest of the day. Nothing of the visit is saved, so a restart starts it over, and the claim it left is its own.
 */
final class GraveVisit {

    /** Within this many blocks of the Gravestone the Undertaker has arrived. */
    private static final double ARRIVED_BLOCKS = SettlerWork.REACH + 1.0;
    private static final int PARTICLE_INTERVAL_TICKS = 20;

    private final SettlerWork shell;
    private final BiConsumer<ServerLevel, SettlerJob> earnExp;
    private @Nullable Visit visit;
    /** The dead settlers whose graves it gave up on today: it found no way to them, or there was nobody in them. Not saved. */
    private final Set<UUID> skipped = new HashSet<>();
    private long skippedDay = -1L;

    /** The walk to a grave and the ceremony there. */
    private static final class Visit {
        final UUID dead;
        final Component name;
        final int settlementId;
        final BlockPos stone;
        final BlockPos mortuary;
        final WayTo way;
        final CeremonyClock ceremony = new CeremonyClock();

        Visit(DeadEntry entry, int settlementId, BlockPos mortuary) {
            this.dead = entry.settler();
            this.name = entry.name();
            this.settlementId = settlementId;
            this.stone = entry.pos();
            this.mortuary = mortuary;
            this.way = new WayTo(stone);
        }
    }

    /**
     * @param shell   the Settler Shell of the Undertaker
     * @param earnExp gives the Undertaker the EXP of one step of its work at a level and job
     */
    GraveVisit(SettlerWork shell, BiConsumer<ServerLevel, SettlerJob> earnExp) {
        this.shell = shell;
        this.earnExp = earnExp;
    }

    /**
     * @return whether the Undertaker is on its way to a grave or holds the ceremony there
     */
    boolean active() {
        return visit != null;
    }

    /**
     * @return whether the ceremony at the grave runs
     */
    boolean ceremonyRunning() {
        Visit current = visit;
        return current != null && current.ceremony.running();
    }

    /**
     * @return the game time the ceremony at the grave started at, {@code -1} while none runs
     */
    long ceremonyStart() {
        Visit current = visit;
        return current == null ? -1L : current.ceremony.start();
    }

    /**
     * @param dead the UUID of a dead settler
     * @return whether the Undertaker is on its way to the grave of that settler
     */
    boolean goingTo(UUID dead) {
        Visit current = visit;
        return current != null && current.dead.equals(dead);
    }

    /**
     * @param dead the UUID of a dead settler
     * @return whether the Undertaker gave up on its grave today
     */
    boolean gaveUpOn(UUID dead) {
        return skipped.contains(dead);
    }

    /**
     * @param target a walking target
     * @return whether it is the Gravestone the Undertaker is on its way to
     */
    boolean isGrave(BlockPos target) {
        Visit current = visit;
        return current != null && current.stone.equals(target);
    }

    /**
     * A new day gives every grave another chance.
     *
     * @param day the day
     */
    void newDay(long day) {
        if (skippedDay != day) {
            skipped.clear();
            skippedDay = day;
        }
    }

    // ---------------------------------------------------------------- decisions

    /**
     * The next step of the Undertaker with no corpse to fetch: it goes on with its walk to a grave or chooses the oldest one.
     *
     * @param level the level
     * @param job   the Undertaker's job
     * @param site  its Mortuary, with a Totem in the storage
     * @return what the Undertaker does next; a skip when there is no grave to go to
     */
    JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site) {
        UUID me = shell.settler().getUUID();
        Visit current = visit;
        if (current != null && !current.mortuary.equals(site.pos())) {
            // Another Mortuary of this settler visits on; this job waits for it.
            return JobStep.skip();
        }
        if (current != null && !stillWanted(level, current, me)) {
            abandon(level);
            current = null;
        }
        if (current == null) {
            Settlement settlement = site.settlement();
            Optional<DeadEntry> next = DeadTargets.nextGrave(level, settlement, me, skipped::contains);
            if (next.isEmpty()) {
                return JobStep.skip(JobStatus.IDLE);
            }
            current = new Visit(next.get(), settlement.id(), site.pos());
            visit = current;
            Graves.claim(level, settlement.id(), current.dead, me);
        }
        if (current.way.none(level, shell.settler())) {
            giveUp(level, current);
            return JobStep.skip(JobStatus.IDLE);
        }
        return JobStep.walk(current.stone, SettlerWork.REACH, JobStatus.GOING_TO_A_GRAVE, current.name);
    }

    /**
     * The ceremony holds the decision, so meals, sleep and the end of the work day wait for it. The walk to the grave does not.
     *
     * @param level the level
     * @param job   the Undertaker's job
     * @return the step that holds the decision, or a skip when the visit does not hold it
     */
    JobStep holds(ServerLevel level, SettlerJob job) {
        Visit current = visit;
        if (current == null || !current.ceremony.running() || !current.mortuary.equals(job.jobBlock()) || ended(level, current)) {
            return JobStep.skip();
        }
        return new JobStep.Hold(JobStatus.REVIVING, Optional.of(current.name));
    }

    /**
     * Ends a ceremony that cannot go on: the grave is gone (broken, its window over), or the Undertaker gets no closer to it.
     *
     * @return whether the decision is free again
     */
    private boolean ended(ServerLevel level, Visit current) {
        UUID me = shell.settler().getUUID();
        if (!stillWanted(level, current, me)) {
            abandon(level);
            return true;
        }
        double distance = shell.settler().position().distanceTo(Vec3.atCenterOf(current.stone));
        if (distance <= ARRIVED_BLOCKS) {
            current.way.arrived(level.getGameTime());
            return false;
        }
        if (current.way.stalled(level, shell.settler())) {
            giveUp(level, current);
            return true;
        }
        return false;
    }

    /** Whether the grave is still on the record as a grave, loaded, with a window that runs, and no other Undertaker on its way to it. */
    private static boolean stillWanted(ServerLevel level, Visit current, UUID me) {
        return SettlementData.get(level).settlement(current.settlementId).flatMap(settlement -> settlement.dead().find(current.dead))
                .filter(entry -> entry.state() == DeadState.GRAVE && !DeadTargets.claimedByAnother(level, entry, me)
                        && Graves.daysLeft(level, entry.deathDay()) > 0 && level.isLoaded(entry.pos()))
                .isPresent();
    }

    /**
     * At the grave: the ceremony runs for the same time at every level and starts over after a flight; then the settler stands up where
     * the Gravestone stood.
     *
     * @param level the level
     * @param job   the Undertaker's job
     * @return what the Undertaker does next
     */
    JobStep tickAtGrave(ServerLevel level, SettlerJob job) {
        Visit current = visit;
        if (current == null) {
            return JobStep.DONE;
        }
        Optional<JobBlockSite> site = JobBlockSite.at(level, current.mortuary);
        if (site.isEmpty() || !MortuaryTotems.present(level, site.get()) || !stillWanted(level, current, shell.settler().getUUID())) {
            // The Mortuary or the Totem is gone, or the grave: nothing to revive with or nobody to revive.
            abandon(level);
            return JobStep.DONE;
        }
        Settler settler = shell.settler();
        long now = level.getGameTime();
        boolean started = current.ceremony.tick(now, settler.getFlight().holdsSettler(now));
        settler.getLookControl().setLookAt(Vec3.atCenterOf(current.stone));
        if (started) {
            shell.setStatus(job.jobBlock(), JobStatus.REVIVING, current.name);
            shell.observe();
        }
        if (!current.ceremony.over(now, UndertakerRules.ceremonyTicks(UndertakerNumbers.of(job.jobType())))) {
            if (now % PARTICLE_INTERVAL_TICKS == 0) {
                level.sendParticles(ParticleTypes.ENCHANT, current.stone.getX() + 0.5, current.stone.getY() + 0.5, current.stone.getZ() + 0.5,
                        6, 0.4, 0.3, 0.4, 0.5);
            }
            return JobStep.WORK;
        }
        return revive(level, job, current, site.get()) ? JobStep.WORKED_AND_DONE : JobStep.DONE;
    }

    /**
     * The settler stands up; the Totem is used up unless the Undertaker's skill keeps it, and the Undertaker earns its EXP.
     *
     * @return whether the settler was revived; false when the Gravestone holds nobody, so the grave is left for the day
     */
    private boolean revive(ServerLevel level, SettlerJob job, Visit current, JobBlockSite site) {
        Settler undertaker = shell.settler();
        if (Graves.revive(level, current.stone, undertaker.getName()).isEmpty()) {
            giveUp(level, current);
            return false;
        }
        visit = null;
        MortuaryTotems.spend(level, site, undertaker, shell.effectiveLevel(job), UndertakerNumbers.of(job.jobType()));
        earnExp.accept(level, job);
        shell.setStatus(job.jobBlock(), JobStatus.IDLE);
        return true;
    }

    // ---------------------------------------------------------------- the end of a visit

    private void giveUp(ServerLevel level, Visit current) {
        skipped.add(current.dead);
        abandon(level);
    }

    /**
     * The visit ends without a revival: the grave is free for the others. Does nothing when there is no visit.
     *
     * @param level the level
     */
    void abandon(ServerLevel level) {
        Visit current = visit;
        if (current != null) {
            Graves.release(level, current.settlementId, current.dead, shell.settler().getUUID());
            visit = null;
        }
    }

    /**
     * The Mortuary or the job is gone.
     *
     * @param level    the level
     * @param jobBlock the JobBlock of the job that goes
     */
    void forget(ServerLevel level, BlockPos jobBlock) {
        Visit current = visit;
        if (current != null && current.mortuary.equals(jobBlock)) {
            abandon(level);
        }
    }

    /** The settler has no visit any more (what a restart finds). */
    void clear() {
        visit = null;
    }
}
