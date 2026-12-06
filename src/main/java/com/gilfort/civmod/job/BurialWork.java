package com.gilfort.civmod.job;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.api.BlockingReason;
import com.gilfort.civmod.npc.Burial;
import com.gilfort.civmod.npc.CorpseCarry;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.WorkPoint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.phys.Vec3;

/**
 * An Undertaker's burial (vault {@code Jobs/Undertaker.md}): what it does with a dead settler once it carried it to its Mortuary and
 * there is no Totem. The gear goes to the buffer of the job and from there to the drop-off, then the Undertaker walks to a grave spot
 * of its Mortuary, holds the ceremony, which takes the same time at every level, and puts a Gravestone from its storage in the
 * free block above the spot. The dead settler is saved with the Undertaker meanwhile ({@link CarriedDead}), without its gear. When
 * the stone or the last spot is gone on the way, it lies down again as a corpse and the job is blocked until both are there.
 * <p>
 * The burial is no trip to a corpse: it has no speed bonus and no extra hearts, and it uses a state of its own and never the carry
 * of {@link UndertakerLoop}. A spot that something was built on is left for the day and the next one is tried; with none left the job
 * is blocked. Nothing is ever destroyed to make room, and the Undertaker is never teleported to a spot.
 */
final class BurialWork {

    /** Within this many blocks of its grave spot the Undertaker has arrived. */
    private static final double ARRIVED_BLOCKS = SettlerWork.REACH + 1.0;
    private static final int PARTICLE_INTERVAL_TICKS = 20;
    private static final float PLACE_VOLUME = 1.0F;
    private static final float PLACE_PITCH = 0.8F;

    private final SettlerWork shell;
    private final BiConsumer<ServerLevel, SettlerJob> earnExp;
    private @Nullable Burying burying;
    /** The spots something stands on today: the Undertaker leaves them for the rest of the day. Not saved. */
    private final Set<BlockPos> skipped = new HashSet<>();
    private long skippedDay = -1L;

    /** The dead settler on its way to a grave. */
    private static final class Burying {
        final FallenSettler dead;
        final BlockPos mortuary;
        WalkProgress progress = new WalkProgress();
        CeremonyClock ceremony = new CeremonyClock();
        /** The spot it walks to, null until one is chosen. */
        @Nullable WorkPoint spot;
        private @Nullable Component name;

        Burying(FallenSettler dead, BlockPos mortuary) {
            this.dead = dead;
            this.mortuary = mortuary;
        }

        Component name(ServerLevel level) {
            if (name == null) {
                name = dead.name(level);
            }
            return name;
        }

        void choose(@Nullable WorkPoint next) {
            spot = next;
            progress = new WalkProgress();
            ceremony = new CeremonyClock();
        }
    }

    /**
     * @param shell    the Settler Shell of the Undertaker
     * @param earnExp  gives the Undertaker the EXP of one step of its work at a level and job
     */
    BurialWork(SettlerWork shell, BiConsumer<ServerLevel, SettlerJob> earnExp) {
        this.shell = shell;
        this.earnExp = earnExp;
    }

    /**
     * @return whether the Undertaker has a dead settler to bury
     */
    boolean active() {
        return burying != null;
    }

    /**
     * @return the dead settler it buries, for the save of the settler
     */
    Optional<CarriedDead> saved() {
        return Optional.ofNullable(burying).map(current -> new CarriedDead(current.dead, current.mortuary, true));
    }

    /**
     * @param saved what the save of the settler kept of a burial
     */
    void restore(CarriedDead saved) {
        burying = new Burying(saved.dead(), saved.mortuary());
    }

    /** The settler has no burial any more (what a save without one restores). */
    void clear() {
        burying = null;
    }

    /**
     * @return the game time the ceremony at the grave started at, {@code -1} while none runs
     */
    long ceremonyStart() {
        Burying current = burying;
        return current == null ? -1L : current.ceremony.start();
    }

    /**
     * @param target a walking target
     * @return whether it is the grave spot the Undertaker is on its way to
     */
    boolean isGraveSpot(BlockPos target) {
        Burying current = burying;
        return current != null && current.spot != null && current.spot.pos().equals(target);
    }

    /**
     * A new day gives every spot another chance.
     *
     * @param day the day
     */
    void newDay(long day) {
        if (skippedDay != day) {
            skipped.clear();
            skippedDay = day;
        }
    }

    // ---------------------------------------------------------------- what a burial needs

    /**
     * What stops a burial from going on: no Gravestone in the storage of the Mortuary, or no grave spot left to put one on.
     *
     * @param level the level
     * @param site  the Mortuary
     * @return the step that blocks the job, empty when a stone and a spot are there
     */
    Optional<JobStep> lacking(ServerLevel level, JobBlockSite site) {
        return lacking(UndertakerSupply.count(level, site), freeSpots(level, site));
    }

    private static Optional<JobStep> lacking(int stones, List<WorkPoint> spots) {
        if (stones == 0) {
            return Optional.of(JobStep.blocked(JobStatus.MISSING_INPUTS));
        }
        return spots.isEmpty() ? Optional.of(JobStep.blocked(BlockingReason.of("civmod.blocked.no_grave_spot").withIcon(ModItems.GRAVESTONE.get()))) : Optional.empty();
    }

    /** The open spots of the Mortuary that are loaded, free above, and not left for the day. */
    private List<WorkPoint> freeSpots(ServerLevel level, JobBlockSite site) {
        return GraveSpots.openSpots(SettlementData.get(level), site.pos()).stream()
                .filter(spot -> !skipped.contains(spot.pos()) && roomAbove(level, spot)).toList();
    }

    private static boolean roomAbove(ServerLevel level, WorkPoint spot) {
        BlockPos stone = GraveSpots.gravestoneAt(spot);
        return level.isLoaded(stone) && level.getBlockState(stone).isAir();
    }

    // ---------------------------------------------------------------- the start

    /**
     * The Undertaker is at the Mortuary with a dead settler and no Totem: the gear goes into the buffer of the job, so it is taken to
     * the drop-off, and the grave keeps the settler without it. The buffer and the stripped settler are saved together, so a restart
     * never hands the gear in twice.
     *
     * @param level   the level
     * @param carried what the Undertaker carried
     * @param site    the Mortuary
     */
    void begin(ServerLevel level, FallenSettler carried, JobBlockSite site) {
        JobBuffer buffer = shell.workplace(site.pos()).buffer();
        carried.gear(level).forEach(buffer::add);
        burying = new Burying(carried.withoutGear(), site.pos());
    }

    // ---------------------------------------------------------------- decisions

    /**
     * The next step of a burial that is going on: hand in the gear, then walk to a spot.
     *
     * @param level the level
     * @param job   the Undertaker's job
     * @param site  its Mortuary
     * @return what the Undertaker does next
     */
    JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site) {
        Burying current = burying;
        if (current == null || !current.mortuary.equals(site.pos())) {
            return JobStep.skip();
        }
        if (windowOver(level, current)) {
            return JobStep.skip(JobStatus.IDLE);
        }
        if (shell.deliverable(job)) {
            return JobStep.DELIVER;
        }
        List<WorkPoint> spots = freeSpots(level, site);
        Optional<JobStep> lacking = lacking(UndertakerSupply.count(level, site), spots);
        if (lacking.isPresent()) {
            // The stone or the spot is gone: the dead settler lies down again instead of waiting in the arms until its window is over.
            putDown(level, current);
            return lacking.get();
        }
        WorkPoint spot = current.spot;
        if (spot == null || !spots.contains(spot)) {
            spot = spots.getFirst();
            current.choose(spot);
        }
        return JobStep.walk(spot.pos(), SettlerWork.REACH, JobStatus.CARRYING_THE_DEAD, current.name(level));
    }

    /**
     * A walk to a spot and the ceremony there hold the decision, so meals, sleep and the end of the work day wait for them.
     *
     * @param level the level
     * @param job   the Undertaker's job
     * @return the step that holds the decision, or a skip when the burial does not hold it
     */
    JobStep holds(ServerLevel level, SettlerJob job) {
        Burying current = burying;
        if (current == null || current.spot == null || !current.mortuary.equals(job.jobBlock()) || ended(level, current)) {
            return JobStep.skip();
        }
        return new JobStep.Hold(current.ceremony.running() ? JobStatus.BURYING : JobStatus.CARRYING_THE_DEAD, Optional.of(current.name(level)));
    }

    /**
     * Ends a walk that cannot go on: the window of the dead settler is over, so it is gone, or the Undertaker gets no closer to its
     * spot, so the spot is left for the day.
     *
     * @return whether the decision is free again
     */
    private boolean ended(ServerLevel level, Burying current) {
        if (windowOver(level, current)) {
            return true;
        }
        WorkPoint spot = current.spot;
        if (spot == null) {
            return true;
        }
        double distance = shell.settler().position().distanceTo(Vec3.atCenterOf(spot.pos()));
        if (distance <= ARRIVED_BLOCKS) {
            current.progress.arrived(level.getGameTime());
            return false;
        }
        if (current.progress.stalled(level.getGameTime(), distance, CivModConfig.antiStuckTicks())) {
            skipped.add(spot.pos());
            current.choose(null);
            return true;
        }
        return false;
    }

    /** The window of the dead settler is over: its settlement is told, the settler is gone, and so is the burial. */
    private boolean windowOver(ServerLevel level, Burying current) {
        if (!CorpseCarry.windowOver(level, current.dead)) {
            return false;
        }
        CorpseCarry.expire(level, current.dead, shell.settler());
        burying = null;
        return true;
    }

    /**
     * At the grave spot: the ceremony runs for the same time at every level and starts over after a flight; then the Gravestone is
     * put in place.
     *
     * @param level the level
     * @param job   the Undertaker's job
     * @return what the Undertaker does next
     */
    JobStep tickAtGrave(ServerLevel level, SettlerJob job) {
        Burying current = burying;
        WorkPoint spot = current == null ? null : current.spot;
        if (current == null || spot == null) {
            return JobStep.DONE;
        }
        if (!roomAbove(level, spot)) {
            // Something was built there meanwhile: nothing is destroyed, the spot is left for today.
            skipped.add(spot.pos());
            current.choose(null);
            return JobStep.DONE;
        }
        Settler settler = shell.settler();
        long now = level.getGameTime();
        boolean started = current.ceremony.tick(now, settler.getFlight().holdsSettler(now));
        BlockPos stone = GraveSpots.gravestoneAt(spot);
        settler.getLookControl().setLookAt(Vec3.atCenterOf(stone));
        if (started) {
            shell.setStatus(job.jobBlock(), JobStatus.BURYING, current.name(level));
            shell.observe();
        }
        if (!current.ceremony.over(now, UndertakerRules.ceremonyTicks(UndertakerNumbers.of(job.jobType())))) {
            if (now % PARTICLE_INTERVAL_TICKS == 0) {
                level.sendParticles(ParticleTypes.ENCHANT, stone.getX() + 0.5, stone.getY() + 0.5, stone.getZ() + 0.5, 6, 0.4, 0.3, 0.4, 0.5);
            }
            return JobStep.WORK;
        }
        return place(level, job, current, spot) ? JobStep.WORKED_AND_DONE : JobStep.DONE;
    }

    /**
     * Puts the Gravestone in place: it comes out of the storage of the Mortuary, the spot leaves the list, and the Undertaker earns
     * its EXP.
     *
     * @return whether the settler is buried; false when the stone is gone from the storage, so the burial waits for a new one
     */
    private boolean place(ServerLevel level, SettlerJob job, Burying current, WorkPoint spot) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, current.mortuary);
        if (site.isEmpty() || !UndertakerSupply.take(level, site.get())) {
            current.choose(null);
            return false;
        }
        BlockPos stone = GraveSpots.gravestoneAt(spot);
        if (!Burial.bury(level, current.dead, current.mortuary, stone, spot.facing())) {
            throw new IllegalStateException("No room for the Gravestone at " + stone + " although the spot was free: " + level.getBlockState(stone));
        }
        level.playSound(null, stone, SoundType.STONE.getPlaceSound(), SoundSource.BLOCKS, PLACE_VOLUME, PLACE_PITCH);
        GraveSpots.remove(SettlementData.get(level), current.mortuary, spot.pos());
        burying = null;
        earnExp.accept(level, job);
        shell.setStatus(job.jobBlock(), JobStatus.IDLE);
        return true;
    }

    // ---------------------------------------------------------------- the end of a burial

    /**
     * The Mortuary or the job is gone: the dead settler lies down where the Undertaker stands.
     *
     * @param level     the level
     * @param jobBlock  the JobBlock of the job that goes
     */
    void forget(ServerLevel level, BlockPos jobBlock) {
        Burying current = burying;
        if (current != null && current.mortuary.equals(jobBlock)) {
            putDown(level, current);
        }
    }

    /**
     * The Undertaker dies or is removed: the dead settler lies down where it stands.
     *
     * @param level the level
     */
    void settlerGone(ServerLevel level) {
        Burying current = burying;
        if (current != null) {
            putDown(level, current);
        }
    }

    /**
     * The settler lost the job while it was not loaded: the dead settler lies down at once.
     *
     * @param level the level
     */
    void putDownWithoutJob(ServerLevel level) {
        Burying current = burying;
        if (current != null && shell.settler().jobAt(current.mortuary).isEmpty()) {
            putDown(level, current);
        }
    }

    private void putDown(ServerLevel level, Burying current) {
        Settler settler = shell.settler();
        CorpseCarry.putDown(level, current.dead, settler.position(), settler.getYRot());
        burying = null;
    }
}
