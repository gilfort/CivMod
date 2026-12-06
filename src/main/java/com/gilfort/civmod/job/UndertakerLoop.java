package com.gilfort.civmod.job;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.CorpseCarry;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.SettlerRevival;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The Undertaker's work loop (vault {@code Jobs/Undertaker.md}). Without a corpse to fetch the job is skipped, so the settler works
 * its next job and, when there is none, helps as a Laborer.
 * <p>
 * With a Totem in the storage of its Mortuary it walks to the oldest corpse of its settlement that it can reach ({@link DeadTargets}),
 * carries it to the Mortuary and holds the ceremony there, which takes the same time at every level. Then the settler stands up next to
 * the Mortuary ({@link SettlerRevival#reviveCarried}), and the Totem is used up unless the Undertaker's skill keeps it. Without a Totem
 * it goes for a corpse only when a Gravestone is in its storage and a grave spot is free, and it buries the settler ({@link BurialWork});
 * otherwise the job is blocked ("Missing materials" or "No grave spot") and the corpse stays where it lies. The stock of Gravestones is
 * kept up through the Home Clerk ({@link UndertakerSupply}).
 * <p>
 * The Undertaker is never teleported to a corpse or to its Mortuary ({@link #teleportsWhenStuck}): a corpse it cannot reach is left
 * for the rest of the day, and a carry that gets nowhere is put down. The dead settler it carries is saved with it ({@link CarriedDead}),
 * and a carry holds the decision, so a meal, the night and the end of the work day wait for it. A flight interrupts the carry, which
 * goes on afterwards; a ceremony starts over. The carry ends where it is when the Undertaker dies, loses the job or its Mortuary, and
 * when the window of the dead settler is over, which also drops its gear.
 * <p>
 * From the moment it sets out for a corpse until the carry ends it walks faster and has extra hearts ({@link TripBoost}), by its skill
 * level. They are given once, not refilled, and end with the trip however it ends. A walk to a grave is not a trip to a corpse and
 * gets neither.
 * <p>
 * With a Totem and no corpse to fetch it walks to the oldest grave of its settlement whose window runs and revives the settler in it
 * after the ceremony ({@link GraveVisit}); corpses come first. The Totem is used up or kept as for a carried corpse.
 * <p>
 * Catch-up simulates nothing and passes all the work time on to the next job.
 */
final class UndertakerLoop implements CategoryLoop {

    /** Within this many blocks of its Mortuary the Undertaker has arrived. */
    private static final double ARRIVED_BLOCKS = SettlerWork.REACH + 1.0;
    /** How far from the Mortuary the settler stands up after the ceremony. */
    private static final double STAND_UP_REACH_BLOCKS = 2.0;
    private static final int PARTICLE_INTERVAL_TICKS = 20;
    private static final long NO_CEREMONY = -1L;

    private final SettlerWork shell;
    /** The corpse the Undertaker is on its way to. */
    private @Nullable Fetch fetch;
    /** The dead settler it carries. */
    private @Nullable Carry carry;
    /** The dead settlers it gave up on today: it found no way to them. Not saved, so a restart tries them again. */
    private final Set<UUID> unreachable = new HashSet<>();
    private long unreachableDay = -1L;
    /** The speed and the extra hearts of the trip, from the start of the walk to a corpse to the end of the carry. */
    private final TripBoost boost = new TripBoost();
    /** The burial that follows a carry when there is no Totem: a state of its own, so it gets nothing of the trip's bonus. */
    private final BurialWork burial;
    /** The walk to a grave and the ceremony there: no corpse is left to fetch, so it revives a buried settler. Also a state of its own. */
    private final GraveVisit graves;

    /** The walk to a corpse. */
    private static final class Fetch {
        final UUID dead;
        final Component name;
        final int settlementId;
        final BlockPos at;
        final BlockPos mortuary;
        final WayTo way;

        Fetch(DeadEntry entry, int settlementId, BlockPos mortuary) {
            this.dead = entry.settler();
            this.name = entry.name();
            this.settlementId = settlementId;
            this.at = entry.pos();
            this.mortuary = mortuary;
            this.way = new WayTo(at);
        }
    }

    /** The carry to the Mortuary and the ceremony there. */
    private static final class Carry {
        final FallenSettler dead;
        final BlockPos mortuary;
        final WalkProgress progress = new WalkProgress();
        final CeremonyClock ceremony = new CeremonyClock();
        private @Nullable Component name;

        Carry(FallenSettler dead, BlockPos mortuary) {
            this.dead = dead;
            this.mortuary = mortuary;
        }

        Component name(ServerLevel level) {
            if (name == null) {
                name = dead.name(level);
            }
            return name;
        }
    }

    UndertakerLoop(SettlerWork shell) {
        this.shell = shell;
        this.burial = new BurialWork(shell, this::earnExp);
        this.graves = new GraveVisit(shell, this::earnExp);
    }

    /**
     * @param status a job status
     * @return whether an Undertaker holds its bone while it has that status
     */
    static boolean holdsItem(JobStatus status) {
        return status == JobStatus.CARRYING_THE_DEAD || status == JobStatus.REVIVING || status == JobStatus.BURYING;
    }

    /**
     * @return whether the Undertaker carries a dead settler to its Mortuary or to a grave: it talks to nobody meanwhile
     */
    boolean busy() {
        return carry != null || burial.active() || graves.ceremonyRunning();
    }

    /**
     * @return whether the Undertaker is on its way to a grave or holds the ceremony there
     */
    boolean visiting() {
        return graves.active();
    }

    /**
     * @param dead the UUID of a dead settler
     * @return whether the Undertaker is on its way to the grave of that settler
     */
    boolean visitingGraveOf(UUID dead) {
        return graves.goingTo(dead);
    }

    /**
     * @param dead the UUID of a dead settler
     * @return whether the Undertaker gave up on its grave today
     */
    boolean gaveUpOnGraveOf(UUID dead) {
        return graves.gaveUpOn(dead);
    }

    /**
     * @return whether the Undertaker is on its way to bury a dead settler, past the Mortuary
     */
    boolean burying() {
        return burial.active();
    }

    /**
     * @return whether the Undertaker is on its way to a corpse
     */
    boolean fetching() {
        return fetch != null;
    }

    /**
     * @param dead the UUID of a dead settler
     * @return whether the Undertaker is on its way to its corpse or to its grave, which is what a claim on the record stands for
     */
    boolean goesTo(UUID dead) {
        Fetch going = fetch;
        return going != null && going.dead.equals(dead) || graves.goingTo(dead);
    }

    /**
     * @param dead the UUID of a dead settler
     * @return whether the Undertaker gave up on it today
     */
    boolean gaveUpOn(UUID dead) {
        return unreachable.contains(dead);
    }

    /**
     * @return the game time the running ceremony, at the Mortuary or at a grave, started at; {@code -1} while none runs
     */
    long ceremonyStart() {
        Carry current = carry;
        if (current != null) {
            return current.ceremony.start();
        }
        long burying = burial.ceremonyStart();
        return burying != NO_CEREMONY ? burying : graves.ceremonyStart();
    }

    /**
     * @return the dead settler it carries or buries, for the save of the settler
     */
    Optional<CarriedDead> carried() {
        Optional<CarriedDead> carrying = Optional.ofNullable(carry).map(current -> new CarriedDead(current.dead, current.mortuary, false));
        return carrying.isPresent() ? carrying : burial.saved();
    }

    @Override
    public void restore(SettlerWork.BuffersSnapshot snapshot) {
        Optional<CarriedDead> saved = snapshot.carried();
        carry = saved.filter(held -> !held.burying()).map(held -> new Carry(held.dead(), held.mortuary())).orElse(null);
        saved.filter(CarriedDead::burying).ifPresentOrElse(burial::restore, burial::clear);
        fetch = null;
        graves.clear();
        if (carry == null) {
            // A walk to a corpse is not saved, so what the save kept of its bonus has no trip to belong to.
            boost.end(shell.settler());
        }
    }

    @Override
    public boolean teleportsWhenStuck(SettlerJob job) {
        return fetch == null && carry == null && !burial.active() && !graves.active();
    }

    // ---------------------------------------------------------------- decisions

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        if (unreachableDay != day) {
            unreachable.clear();
            unreachableDay = day;
        }
        burial.newDay(day);
        graves.newDay(day);
        UndertakerSupply.fill(new ConsumableOrders.Worker(level, shell.settler(), job, site));
        Carry current = carry;
        if (current != null) {
            if (!current.mortuary.equals(site.pos())) {
                // Another Mortuary of this settler's carries on; this job waits for it.
                return JobStep.skip();
            }
            resumeTrip(job);
            return carryEnded(level, current) ? JobStep.skip(JobStatus.IDLE) : carryStep(level, current);
        }
        if (burial.active()) {
            return burial.plan(level, job, site);
        }
        if (!MortuaryTotems.present(level, site)) {
            // Without a Totem the job does not walk to graves either.
            graves.abandon(level);
            Optional<JobStep> stopped = withoutTotem(level, site);
            if (stopped.isPresent()) {
                abandonFetch(level);
                return stopped.get();
            }
        }
        if (graves.ceremonyRunning()) {
            return graves.plan(level, job, site);
        }
        return fetchStep(level, job, site);
    }

    /**
     * Without a Totem a corpse is fetched only to be buried, so a Gravestone and a free grave spot have to be there. Otherwise the job
     * is blocked and the settler goes on with its next job; with no corpse to fetch it is skipped as always.
     *
     * @return the step that stops the fetch, empty when the Undertaker may go for a corpse
     */
    private Optional<JobStep> withoutTotem(ServerLevel level, JobBlockSite site) {
        boolean corpseWaits = fetch != null || DeadTargets.nextCorpse(level, site.settlement(), shell.settler().getUUID(), unreachable::contains).isPresent();
        return corpseWaits ? burial.lacking(level, site) : Optional.of(JobStep.skip(JobStatus.IDLE));
    }

    /** A carry holds the decision, so meals, sleep and the end of the work day wait for it. */
    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        Carry current = carry;
        if (current == null) {
            JobStep burying = burial.holds(level, job);
            return burying instanceof JobStep.Hold ? burying : graves.holds(level, job);
        }
        if (!current.mortuary.equals(job.jobBlock()) || carryEnded(level, current)) {
            return JobStep.skip();
        }
        resumeTrip(job);
        return new JobStep.Hold(current.ceremony.running() ? JobStatus.REVIVING : JobStatus.CARRYING_THE_DEAD, Optional.of(current.name(level)));
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        Carry current = carry;
        if (current != null && target.equals(current.mortuary)) {
            return ceremony(level, job, current);
        }
        Fetch going = fetch;
        if (going != null && target.equals(going.at)) {
            return pickUp(level, job, going);
        }
        if (burial.isGraveSpot(target)) {
            return burial.tickAtGrave(level, job);
        }
        if (graves.isGrave(target)) {
            return graves.tickAtGrave(level, job);
        }
        return JobStep.DONE;
    }

    @Override
    public void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
        abandonFetch(level);
        graves.abandon(level);
    }

    @Override
    public void dayEnded(ServerLevel level, SettlerJob job) {
        abandonFetch(level);
        graves.abandon(level);
    }

    /** The Mortuary or the job is gone: a corpse on the way is free for the others, a carried one is put down where it stands. */
    @Override
    public void forget(BlockPos jobBlock) {
        if (!(shell.settler().level() instanceof ServerLevel level)) {
            return;
        }
        Fetch going = fetch;
        if (going != null && going.mortuary.equals(jobBlock)) {
            abandonFetch(level);
        }
        Carry current = carry;
        if (current != null && current.mortuary.equals(jobBlock)) {
            putDown(level, current);
        }
        burial.forget(level, jobBlock);
        graves.forget(level, jobBlock);
    }

    /**
     * The Undertaker dies or is removed: what it carries is put down where it stands and a corpse on the way is free again.
     *
     * @param level the level
     */
    void settlerGone(ServerLevel level) {
        abandonFetch(level);
        Carry current = carry;
        if (current != null) {
            putDown(level, current);
        }
        burial.settlerGone(level);
        graves.abandon(level);
    }

    /**
     * The settler lost the job while it was not loaded: the carry it was saved with goes down at once.
     *
     * @param level the level
     */
    void putDownWithoutJob(ServerLevel level) {
        Carry current = carry;
        if (current != null && shell.settler().jobAt(current.mortuary).isEmpty()) {
            putDown(level, current);
        }
        burial.putDownWithoutJob(level);
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        return new SimulatedWork(0, workTicks);
    }

    // ---------------------------------------------------------------- the way to the corpse

    private JobStep fetchStep(ServerLevel level, SettlerJob job, JobBlockSite site) {
        UUID me = shell.settler().getUUID();
        Settlement settlement = site.settlement();
        Fetch going = fetch;
        if (going != null && !stillWanted(level, settlement, going, me)) {
            abandonFetch(level);
            going = null;
        }
        if (going == null) {
            Optional<DeadEntry> next = DeadTargets.nextCorpse(level, settlement, me, unreachable::contains);
            if (next.isEmpty()) {
                // No corpse comes before a grave: with none to fetch it goes to the oldest grave, but only to revive, so with a Totem.
                return MortuaryTotems.present(level, site) ? graves.plan(level, job, site) : JobStep.skip(JobStatus.IDLE);
            }
            graves.abandon(level);
            going = new Fetch(next.get(), settlement.id(), site.pos());
            fetch = going;
            CorpseCarry.claim(level, settlement.id(), going.dead, me);
            beginTrip(job);
        }
        if (going.way.none(level, shell.settler())) {
            giveUp(level, going);
            return JobStep.skip(JobStatus.IDLE);
        }
        return JobStep.walk(going.at, SettlerWork.REACH, JobStatus.FETCHING_THE_DEAD, going.name);
    }

    private static boolean stillWanted(ServerLevel level, Settlement settlement, Fetch going, UUID me) {
        return settlement.dead().find(going.dead)
                .filter(entry -> entry.state() == DeadState.CORPSE && !DeadTargets.claimedByAnother(level, entry, me) && level.isLoaded(entry.pos()))
                .isPresent();
    }

    private void giveUp(ServerLevel level, Fetch going) {
        unreachable.add(going.dead);
        abandonFetch(level);
    }

    private void abandonFetch(ServerLevel level) {
        Fetch going = fetch;
        if (going != null) {
            CorpseCarry.release(level, going.settlementId, going.dead, shell.settler().getUUID());
            fetch = null;
            tripOverIfIdle();
        }
    }

    /** At the corpse: the dead settler is the Undertaker's now, the corpse is gone, and the way to the Mortuary starts. */
    private JobStep pickUp(ServerLevel level, SettlerJob job, Fetch going) {
        Optional<FallenSettler> picked = CorpseCarry.pickUp(level, going.settlementId, going.dead, shell.settler().getUUID(), going.at);
        if (picked.isEmpty()) {
            // The record said there was a corpse and there is none: it is not asked for again today.
            giveUp(level, going);
            return JobStep.DONE;
        }
        fetch = null;
        Carry current = new Carry(picked.get(), going.mortuary);
        carry = current;
        earnExp(level, job);
        shell.setStatus(job.jobBlock(), JobStatus.CARRYING_THE_DEAD, going.name);
        shell.observe();
        return carryStep(level, current);
    }

    // ---------------------------------------------------------------- speed and extra hearts of the trip

    /** The Undertaker sets out for a corpse: it walks faster and gets its extra hearts, full, for this trip. */
    private void beginTrip(SettlerJob job) {
        UndertakerNumbers numbers = UndertakerNumbers.of(job.jobType());
        int skill = shell.effectiveLevel(job);
        boost.begin(shell.settler(), UndertakerRules.speedBonusPercent(skill, numbers), UndertakerRules.extraHearts(skill, numbers));
    }

    /** A carry that a restart found goes on with its bonus; the hearts that were left are not filled again. */
    private void resumeTrip(SettlerJob job) {
        if (boost.active()) {
            return;
        }
        UndertakerNumbers numbers = UndertakerNumbers.of(job.jobType());
        int skill = shell.effectiveLevel(job);
        boost.resume(shell.settler(), UndertakerRules.speedBonusPercent(skill, numbers), UndertakerRules.extraHearts(skill, numbers));
    }

    /** The trip is over when the Undertaker is neither on its way to a corpse nor carrying one: the bonus and the hearts go. */
    private void tripOverIfIdle() {
        if (fetch == null && carry == null && boost.active()) {
            boost.end(shell.settler());
        }
    }

    // ---------------------------------------------------------------- the carry

    private JobStep carryStep(ServerLevel level, Carry current) {
        return JobStep.walk(current.mortuary, SettlerWork.REACH, JobStatus.CARRYING_THE_DEAD, current.name(level));
    }

    /**
     * Ends a carry that cannot go on: the window of the dead settler is over, so its gear drops where the Undertaker stands, or the
     * Undertaker gets no closer to its Mortuary, so the corpse is put down where it is and not fetched again today.
     *
     * @return whether the carry ended
     */
    private boolean carryEnded(ServerLevel level, Carry current) {
        if (CorpseCarry.windowOver(level, current.dead)) {
            CorpseCarry.expire(level, current.dead, shell.settler());
            carry = null;
            tripOverIfIdle();
            return true;
        }
        Settler settler = shell.settler();
        double distance = settler.position().distanceTo(Vec3.atCenterOf(current.mortuary));
        if (distance <= ARRIVED_BLOCKS) {
            current.progress.arrived(level.getGameTime());
            return false;
        }
        if (current.progress.stalled(level.getGameTime(), distance, CivModConfig.antiStuckTicks())) {
            unreachable.add(current.dead.settlerId());
            putDown(level, current);
            return true;
        }
        return false;
    }

    private void putDown(ServerLevel level, Carry current) {
        Settler settler = shell.settler();
        CorpseCarry.putDown(level, current.dead, settler.position(), settler.getYRot());
        carry = null;
        tripOverIfIdle();
    }

    // ---------------------------------------------------------------- the ceremony

    /**
     * At the Mortuary: the ceremony runs for the same time at every level and starts over after a flight; then the settler stands up
     * next to the Mortuary.
     */
    private JobStep ceremony(ServerLevel level, SettlerJob job, Carry current) {
        Settler settler = shell.settler();
        long now = level.getGameTime();
        boolean started = current.ceremony.tick(now, settler.getFlight().holdsSettler(now));
        settler.getLookControl().setLookAt(Vec3.atCenterOf(current.mortuary));
        Optional<JobBlockSite> site = JobBlockSite.at(level, current.mortuary);
        if (site.isEmpty()) {
            putDown(level, current);
            return JobStep.DONE;
        }
        if (!MortuaryTotems.present(level, site.get())) {
            // Nothing to revive with: the settler is buried when a stone and a spot are there, else it lies down again.
            if (burial.lacking(level, site.get()).isPresent()) {
                putDown(level, current);
            } else {
                burial.begin(level, current.dead, site.get());
                carry = null;
                tripOverIfIdle();
            }
            return JobStep.DONE;
        }
        if (started) {
            shell.setStatus(job.jobBlock(), JobStatus.REVIVING, current.name(level));
            shell.observe();
        }
        if (!current.ceremony.over(now, UndertakerRules.ceremonyTicks(UndertakerNumbers.of(job.jobType())))) {
            if (now % PARTICLE_INTERVAL_TICKS == 0) {
                level.sendParticles(ParticleTypes.ENCHANT, current.mortuary.getX() + 0.5, current.mortuary.getY() + 1.2,
                        current.mortuary.getZ() + 0.5, 6, 0.4, 0.3, 0.4, 0.5);
            }
            return JobStep.WORK;
        }
        revive(level, job, current, site.get());
        return JobStep.WORKED_AND_DONE;
    }

    /** The settler stands up; the Totem is used up unless the Undertaker's skill keeps it. */
    private void revive(ServerLevel level, SettlerJob job, Carry current, JobBlockSite site) {
        Settler undertaker = shell.settler();
        MortuaryTotems.spend(level, site, undertaker, shell.effectiveLevel(job), UndertakerNumbers.of(job.jobType()));
        carry = null;
        tripOverIfIdle();
        earnExp(level, job);
        shell.setStatus(job.jobBlock(), JobStatus.IDLE);
        SettlerRevival.reviveCarried(level, current.dead, StandingSpots.standingSpot(level, current.mortuary, STAND_UP_REACH_BLOCKS),
                undertaker.getName());
    }

    private void earnExp(ServerLevel level, SettlerJob job) {
        JobBlockSite.at(level, job.jobBlock()).ifPresent(site -> shell.gainExp(level, job, job.jobType().baseExp() * site.level(),
                SettlementRules.skillCap(site.level())));
    }
}
