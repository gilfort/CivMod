package com.gilfort.civmod.job;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.item.ScrollOfAssignmentItem;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.GuardPosts;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.ToolPreference;
import com.gilfort.civmod.settlement.WorkPoint;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * Work loop of the Guard (vault {@code Jobs/Guard.md}): it holds a post around the clock. In Guard mode it stands on the
 * guard point of the half day (picked at 06:00 and at 18:30, see {@link GuardPosts}) facing the way the player set it, or next
 * to its Guard Post without points. In Patrol mode it walks the guard points up by number, in Roam mode it goes from JobBlock
 * to JobBlock; at each stop it waits 10 to 20 seconds ({@link GuardRoute}). It never sleeps ({@link GuardDuty#dayTimes}); fatigue breaks sit it down on the spot. It
 * claims a bed of its own, which counts for the bed need, and never goes to it. Enemies are fought by its {@link GuardFight} goal,
 * which outranks the work goal; the loop holds its decisions meanwhile. The loop sees to the weapon (fetching it, ordering one),
 * to the offhand gear ({@link GuardOffhand}) and the sidearm ({@link GuardSidearm}) of a Specialization and takes the loot of the
 * kills to the drop-off point.
 * <p>
 * Duty EXP is the Job's base EXP times the level of the Guard Post for every in-game hour: live from the clock at each
 * decision, in catch-up for the whole missed time, nights included. Live, the time at a Doctor or in a bed of its
 * Infirmary is no duty.
 */
final class GuardLoop implements CategoryLoop {

    /** How close the Guard stands to the centre of its guard point. */
    private static final double POINT_REACH = 0.6;
    /** From this many blocks away the Guard walks the last steps onto its point straight, without a path. */
    private static final double APPROACH_BLOCKS = 2.0;
    /** The speed factor of that last walk, as for every walk of a settler. */
    private static final double APPROACH_SPEED = 0.6;
    /** A path search from the Guard is only conclusive within this many blocks (the follow range of a navigation). */
    private static final double PATH_CHECK_BLOCKS = 16.0;
    /** Blocks beyond the reach of its target at which the Guard still counts as standing at its post. */
    private static final double AT_POST_MARGIN_BLOCKS = 0.5;
    /** How often a Guard without a bed of its own looks for one (1 minute). */
    private static final long BED_CHECK_TICKS = 60L * SharedConstants.TICKS_PER_SECOND;
    /** Time without a decision after which duty is not paid for the gap (the Guard was away or unloaded). */
    private static final long MAX_UNPAID_GAP_TICKS = 2 * DayClock.HOUR_TICKS;
    /** A payment cursor that is not set. */
    private static final long NOT_PAID = Long.MIN_VALUE;
    /** The half day of a Guard that has not decided yet. */
    private static final long NO_PERIOD = Long.MIN_VALUE;
    /** The start of a catch-up that is not running. */
    private static final long NO_CATCH_UP = Long.MIN_VALUE;

    /** What the loop keeps for one Guard job, forgotten together ({@link #forget}). */
    private static final class Duty {

        /** Today's guard point, null: next to the Guard Post (and in Roam mode, where there is none). */
        private @Nullable WorkPoint point;
        /** Where the Guard walks to now. */
        private @Nullable BlockPos target;
        /** The stop and the wait of a Guard in Patrol or Roam mode. */
        private final GuardRoute route = new GuardRoute();
        /** How close the Guard has to come to the target. */
        private double reach = SettlerWork.REACH;
        /** The clock value up to which live duty is paid. */
        private long paidUntil = NOT_PAID;
        /** The clock value at which the Guard left its duty for treatment, {@link #NOT_PAID} while it is on duty. */
        private long leftAt = NOT_PAID;
        /** The clock value up to which duty is paid in the running catch-up. */
        private long catchUpPaidUntil = NOT_PAID;
        /** The mode of the Guard Post as of the last decision outside a fight: the one the Guard acts on. */
        private GuardMode mode = GuardMode.GUARD;
        /** The half day of the last decision ({@link GuardPosts#period}), {@link #NO_PERIOD} before the first. */
        private long period = NO_PERIOD;
        /** Whether the half day changed since the buffer was last taken to the drop-off point. */
        private boolean deliveryAtChange;
        /** Whether the Guard walks to its collect inventory for a weapon, a sidearm or its offhand gear. */
        private boolean fetching;
        /** The visit to the collect inventory of that walk, null when none is going on. */
        private ClerkStorage.@Nullable Visit gearVisit;
    }

    private final SettlerWork shell;
    private final Settler settler;
    private final Fatigue fatigue = new Fatigue();
    private final Map<BlockPos, Duty> duties = new HashMap<>();
    private final GuardFight fight;
    private final GuardRetreat retreat;
    private long nextBedCheck;
    /** The clock value at which the running catch-up started (the window's progress moves on while it runs). */
    private long catchUpStart = NO_CATCH_UP;

    /**
     * @param shell the Settler Shell driving this loop
     */
    GuardLoop(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
        this.retreat = new GuardRetreat(shell, this::endBreakAtOnce);
        this.fight = new GuardFight(shell, retreat, this::endBreakAtOnce);
    }

    /**
     * @return the goal of the settler that fights the enemies of this Guard
     */
    Goal fightGoal() {
        return fight;
    }

    /**
     * @return the retreat and the help call of this Guard
     */
    GuardRetreat retreat() {
        return retreat;
    }

    /**
     * @return whether the Guard fights now
     */
    boolean fighting() {
        return fight.active();
    }

    /**
     * @return what the hand shows in the running fight, empty outside a fight
     */
    Optional<ItemStack> fightingHand() {
        return fight.hand();
    }

    /**
     * @param now the game time
     * @return whether a threat has the Guard: it fights, retreats, recovers or answers a help call
     */
    boolean threatened(long now) {
        return fight.active() || retreat.withdrawnOrCalled(now);
    }

    /**
     * @param jobBlock the Guard Post of a Guard job
     * @return the mode the Guard acts on: the one of its last decision outside a fight
     */
    Optional<GuardMode> appliedMode(BlockPos jobBlock) {
        return Optional.ofNullable(duties.get(jobBlock)).map(duty -> duty.mode);
    }

    /**
     * The settler walks to a Doctor, or to its bed there, instead of doing its job. A break ends, and what it earned on
     * duty up to here is paid. A Guard whose Guard Job is next in line learns
     * its post and weapon here as it does at a decision of the loop, so it can hit back and answer a call even when the
     * visit is the first thing it does after loading.
     *
     * @param level the level
     */
    void visitsDoctor(ServerLevel level) {
        fatigue.endBreak();
        shell.firstOpenJob(level).filter(this::loopOf).ifPresent(job -> {
            if (shell.bedRest().hasBed(level)) {
                retreat.foundInBed(job);
            }
            fight.onDuty(job, level.getGameTime());
            Optional.ofNullable(duties.get(job.jobBlock())).ifPresent(duty -> leaveDuty(level, job, duty));
        });
    }

    /** An enemy ends a break at once: the Guard is up and its next break is not owed. */
    private void endBreakAtOnce() {
        fatigue.endBreak();
        shell.endBreak();
    }

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        claimBed(level);
        Duty duty = duties.computeIfAbsent(job.jobBlock(), pos -> new Duty());
        payLiveDuty(level, job, duty);
        fight.onDuty(job, level.getGameTime());
        if (retreat.staysAtPost()) {
            return stayAtPost(duty, site);
        }
        // The mode is read here, at a decision, and decisions are held during a fight: a change applies after it.
        GuardMode mode = site.block().guard().mode();
        if (mode != duty.mode) {
            duty.route.clear();
        }
        duty.mode = mode;
        Optional<WorkPoint> point = switch (mode) {
            case GUARD -> pointToday(level, site, day, dayTime);
            case PATROL -> patrolPoint(level, site, duty.route, day);
            case ROAM -> Optional.empty();
        };
        Optional<BlockPos> roamStop = mode == GuardMode.ROAM ? roamStop(level, site, duty.route, day) : Optional.empty();
        duty.point = point.orElse(null);
        duty.target = point.map(found -> found.pos().above()).or(() -> roamStop).orElse(site.pos());
        duty.reach = point.isPresent() ? POINT_REACH : SettlerWork.REACH;
        if (deliveryDue(job, duty, GuardPosts.period(day, dayTime))) {
            return JobStep.DELIVER;
        }
        Stock collect = ClerkStorage.stock(level, site.collect(), dayTime, !shell.counters().counterUnreachable(level, site.collect()));
        GuardSpecializationProfile specialization = GuardSpecializationProfile.of(job);
        Optional<WorkRules.MissingTool> missing = WorkRules.missingTool(level, settler, job, specialization.weapon(), site, collect);
        // Asked in every case: a missing shield is ordered while the Guard goes for its weapon.
        boolean gearWaits = GuardOffhand.waits(level, settler, job, site, collect);
        boolean sidearmWaits = GuardSidearm.waits(level, settler, job, collect);
        if (gearWaits || sidearmWaits || missing.isPresent() && missing.get().inCollect()) {
            return fetchGear(level, site, duty, dayTime);
        }
        duty.fetching = false;
        if (point.isPresent()) {
            approach(duty.target);
        }
        JobStatus status = missing.isPresent() ? JobStatus.NO_TOOL : fatigue.onBreak() ? JobStatus.PAUSING : JobStatus.GUARDING;
        return JobStep.walk(duty.target, duty.reach, status);
    }

    /** A Guard that recovers stands next to its Guard Post, never on a guard point or a stop of its route. */
    private JobStep stayAtPost(Duty duty, JobBlockSite site) {
        duty.mode = GuardMode.GUARD;
        duty.route.clear();
        duty.point = null;
        duty.fetching = false;
        duty.target = site.pos();
        duty.reach = SettlerWork.REACH;
        return JobStep.walk(duty.target, duty.reach, JobStatus.GUARDING);
    }

    /**
     * A fight holds the decisions of the shell, so the Guard does not leave its enemy for a delivery, a meal or a new post. A
     * break holds the Guard where it is; it starts one only while it stands at its post.
     */
    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        Duty duty = duties.get(job.jobBlock());
        if (duty != null) {
            payLiveDuty(level, job, duty);
        }
        fight.onDuty(job, level.getGameTime());
        if (fight.active()) {
            return new JobStep.Hold(JobStatus.FIGHTING);
        }
        if (fatigue.onBreak()) {
            boolean still = fatigue.advance(SettlerWork.DECISION_INTERVAL, level.getRandom());
            return still ? new JobStep.Pause(JobStatus.PAUSING) : JobStep.skip(JobStatus.GUARDING);
        }
        if (duty != null && atPost(duty) && fatigue.advance(SettlerWork.DECISION_INTERVAL, level.getRandom())) {
            return new JobStep.Pause(JobStatus.PAUSING);
        }
        return JobStep.skip();
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        Duty duty = duties.get(job.jobBlock());
        if (duty != null && duty.fetching) {
            return fetchGearAt(level, job, duty);
        }
        if (duty != null && duty.point != null) {
            Vec3 eye = settler.getEyePosition();
            settler.getLookControl().setLookAt(eye.add(Vec3.atLowerCornerOf(duty.point.facing().getUnitVec3i())));
            settler.setYBodyRot(duty.point.facing().toYRot());
        }
        if (fatigue.onBreak()) {
            return JobStep.STAND;
        }
        // On a route the Guard waits 10 to 20 seconds at each stop, then the shell decides again and the loop picks the next one.
        if (duty != null && duty.mode != GuardMode.GUARD && duty.route.waitedAtStop(level.getGameTime(), level.getRandom())) {
            return JobStep.WORKED_AND_DONE;
        }
        return JobStep.WORK;
    }

    /**
     * @param jobBlock the Guard Post of a Guard job
     * @return the stop of the Guard's route in Patrol or Roam mode: the guard point it walks to or waits at, or the JobBlock
     *         it roams to; empty in Guard mode and before the first pick
     */
    Optional<BlockPos> stopOf(BlockPos jobBlock) {
        return Optional.ofNullable(duties.get(jobBlock)).filter(duty -> duty.mode != GuardMode.GUARD).flatMap(duty -> duty.route.stop());
    }

    /**
     * @return whether the Guard stands at a stop right now ({@link GuardDuty#standsAtStop})
     */
    boolean standsAtStop() {
        long now = settler.level().getGameTime();
        return shell.activeJob().flatMap(job -> Optional.ofNullable(duties.get(job.jobBlock()))
                .map(duty -> GuardDuty.standsAtStop(shell.isWorking(job) && !duty.fetching, threatened(now), atPost(duty))))
                .orElse(false);
    }

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return true;
    }

    /** Pays the duty from the last paid time up to the end of the simulated hour; the night between two hours is part of it. */
    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        Duty duty = duties.computeIfAbsent(job.jobBlock(), pos -> new Duty());
        long from = duty.catchUpPaidUntil == NOT_PAID ? catchUpStart : duty.catchUpPaidUntil;
        pay(level, job, from, span.workTo());
        duty.catchUpPaidUntil = Math.max(from, span.workTo());
        return new SimulatedWork(0, 0.0);
    }

    @Override
    public void startCatchUp() {
        catchUpStart = shell.catchUp().from();
        duties.values().forEach(duty -> duty.catchUpPaidUntil = NOT_PAID);
    }

    /**
     * A Guard that lay in bed through missed time did no duty in it: the time up to there is not paid.
     *
     * @param until the clock value up to which it lay
     */
    void restedInCatchUp(long until) {
        for (SettlerJob job : settler.getWorkingJobs()) {
            if (loopOf(job)) {
                duties.computeIfAbsent(job.jobBlock(), pos -> new Duty()).catchUpPaidUntil = until;
            }
        }
    }

    /** Pays the missed time after the last simulated hour (the night at the end of the window, or all of a short window). */
    @Override
    public void catchUpFinished(ServerLevel level) {
        for (SettlerJob job : settler.getWorkingJobs()) {
            if (loopOf(job) && JobBlockSite.blockAt(level, job.jobBlock()).filter(block -> block.connected()).isPresent()) {
                Duty duty = duties.computeIfAbsent(job.jobBlock(), pos -> new Duty());
                long from = duty.catchUpPaidUntil == NOT_PAID ? catchUpStart : duty.catchUpPaidUntil;
                if (!shell.bedRest().keptInBed(level)) {
                    pay(level, job, from, shell.catchUp().to());
                }
                duty.catchUpPaidUntil = NOT_PAID;
                // Live duty counts from the end of the missed time.
                duty.paidUntil = NOT_PAID;
                duty.leftAt = NOT_PAID;
            }
        }
    }

    private boolean loopOf(SettlerJob job) {
        return shell.loop(job) == this;
    }

    @Override
    public void forget(BlockPos jobBlock) {
        duties.remove(jobBlock);
        fight.forget(jobBlock);
        retreat.forget(jobBlock);
    }

    // ---------------------------------------------------------------- gear and delivery

    /**
     * Whether the Guard takes its buffer to the drop-off point now: at about 80 % full, or once after the half day changed
     * (the pick of its guard point at 06:00 and 18:30). A fight holds the decisions, so this is never asked during one.
     */
    private boolean deliveryDue(SettlerJob job, Duty duty, long period) {
        if (duty.period != period) {
            duty.period = period;
            duty.deliveryAtChange = true;
        }
        if (!shell.delivery().deliverable(job)) {
            duty.deliveryAtChange = false;
            return false;
        }
        boolean due = shell.buffer(job.jobBlock()).shouldDeliver() || duty.deliveryAtChange;
        duty.deliveryAtChange = false;
        return due;
    }

    private JobStep fetchGear(ServerLevel level, JobBlockSite site, Duty duty, long dayTime) {
        ClerkStorage.Visit visit = shell.counters().reachableVisit(level, site.collect(), ClerkStorage.visit(level, site.collect(), dayTime));
        // Walking on to the same place keeps how it is reached.
        if (!duty.fetching || duty.gearVisit == null || !duty.gearVisit.target().equals(visit.target())) {
            duty.fetching = true;
            duty.gearVisit = visit;
        }
        return JobStep.walk(duty.gearVisit.target(), duty.gearVisit.reach(), JobStatus.FETCHING_TOOL);
    }

    /**
     * At the collect inventory: takes the best weapon, the sidearm and the offhand gear (at a working Clerk's counter after waiting for its
     * turn). It stays apart from the Resource Collection loop's fetch: that one also refills the inputs of the innate recipes and
     * keeps its visit in the loop, this one takes the Guard's gear only and keeps its visit per Guard job.
     */
    private JobStep fetchGearAt(ServerLevel level, SettlerJob job, Duty duty) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (site.isPresent()) {
            BlockPos collect = site.get().collect();
            boolean counter = duty.gearVisit != null && duty.gearVisit.counter();
            if (counter && !shell.counters().waitAtCounter(level, collect)) {
                return JobStep.STAY;
            }
            Stock stock = ClerkStorage.stock(level, collect, DayClock.dayTime(level), counter);
            ToolKind weapon = GuardSpecializationProfile.of(job).weapon();
            ToolPreference preference = ToolOrders.preference(site.get());
            boolean armed = SettlerTools.swap(settler, stock, weapon, shell.toolRule(job, weapon), preference);
            if (armed) {
                ToolOrders.settled(level, settler, job, weapon);
            }
            boolean geared = GuardOffhand.take(level, settler, job, stock);
            boolean sidearmed = GuardSidearm.take(settler, job, stock, preference);
            if (!armed && !geared && !sidearmed) {
                // Nothing to take after all: the next search waits an hour.
                shell.toolNeeds().visitedInVain(job, level.getGameTime());
            } else if (stock.counter()) {
                ClerkCounter.handOut(level, collect, true);
            }
        }
        duty.fetching = false;
        duty.gearVisit = null;
        return JobStep.DONE;
    }

    // ---------------------------------------------------------------- guard point

    /** Today's guard point; one that cannot be used is recorded as out of reach for the day, and the next one is picked. */
    private Optional<WorkPoint> pointToday(ServerLevel level, JobBlockSite site, long day, long dayTime) {
        SettlementData data = SettlementData.get(level);
        for (int tries = 0; tries <= GuardPosts.MAX_POINTS; tries++) {
            Optional<WorkPoint> point = GuardPosts.pointOf(data, site.pos(), settler.getUUID(), day, dayTime, level.getRandom());
            if (point.isEmpty() || usable(level, data, site.pos(), point.get().pos(), day)) {
                return point;
            }
        }
        return Optional.empty();
    }

    /**
     * The guard point a patrol walks to: the one it is at until it waited, then the next up by number. A point that cannot be
     * used (see {@link #usable}) is skipped; with none left the Guard has no route and stands next to its Guard Post.
     */
    private Optional<WorkPoint> patrolPoint(ServerLevel level, JobBlockSite site, GuardRoute route, long day) {
        SettlementData data = SettlementData.get(level);
        BlockPos post = site.pos();
        Optional<BlockPos> after = route.stop();
        Optional<WorkPoint> candidate = Optional.empty();
        if (after.isPresent() && !route.leaving()) {
            candidate = GuardPosts.pointsInReach(data, post, day).stream().filter(point -> point.pos().equals(after.get())).findFirst();
        }
        if (candidate.isEmpty()) {
            candidate = GuardPosts.patrolPoint(data, post, after, day, level.getRandom());
        }
        for (int tries = 0; candidate.isPresent() && tries <= GuardPosts.MAX_POINTS; tries++) {
            WorkPoint point = candidate.get();
            if (usable(level, data, post, point.pos(), day)) {
                route.moveTo(point.pos());
                return candidate;
            }
            candidate = GuardPosts.patrolPoint(data, post, Optional.of(point.pos()), day, level.getRandom());
        }
        route.clear();
        return Optional.empty();
    }

    /**
     * The JobBlock a roaming Guard walks to: the one it is at until it waited, then a random other one of the settlement.
     * A JobBlock a path search finds no way to is left out for the rest of the day; one path search per JobBlock and walk, made
     * once the Guard is within {@value #PATH_CHECK_BLOCKS} blocks of it (further away a search says nothing).
     */
    private Optional<BlockPos> roamStop(ServerLevel level, JobBlockSite site, GuardRoute route, long day) {
        List<BlockPos> jobBlocks = site.settlement().blocks().stream().filter(SettlementBlock::connected).map(SettlementBlock::pos).toList();
        for (int tries = 0; tries <= jobBlocks.size(); tries++) {
            Optional<BlockPos> stop = route.stop().filter(jobBlocks::contains).filter(pos -> !route.unreachable(pos, day));
            if (stop.isEmpty() || route.leaving()) {
                stop = GuardPosts.roamStop(jobBlocks, route.stop(), pos -> !route.unreachable(pos, day), level.getRandom());
                stop.ifPresent(route::moveTo);
            }
            if (stop.isEmpty()) {
                route.clear();
                return Optional.empty();
            }
            if (wayExists(route, stop.get())) {
                return stop;
            }
            route.markUnreachable(stop.get(), day);
        }
        route.clear();
        return Optional.empty();
    }

    private boolean wayExists(GuardRoute route, BlockPos stop) {
        if (route.wayChecked(stop) || settler.position().distanceTo(Vec3.atCenterOf(stop)) > PATH_CHECK_BLOCKS) {
            return true;
        }
        route.markWayChecked(stop);
        return !shell.counters().pathEndsShort(stop, SettlerWork.REACH);
    }

    /**
     * Whether the Guard can stand at the point. A block that is no place to stand is out of reach at once; a path search
     * runs once a day per point, from within {@value #PATH_CHECK_BLOCKS} blocks (further away it says nothing).
     */
    private boolean usable(ServerLevel level, SettlementData data, BlockPos post, BlockPos point, long day) {
        if (!ScrollOfAssignmentItem.isStandable(level, point)) {
            GuardPosts.recordReach(data, post, point, day, true);
            return false;
        }
        if (GuardPosts.reachChecked(data, post, point, day)
                || settler.position().distanceTo(Vec3.atBottomCenterOf(point)) > PATH_CHECK_BLOCKS) {
            return true;
        }
        // Vanilla searches no path while the Guard is in the air: that says nothing, the next decision asks again.
        Path path = settler.getNavigation().createPath(point.above(), 0);
        if (path == null) {
            return true;
        }
        GuardPosts.recordReach(data, post, point, day, !path.canReach());
        return path.canReach();
    }

    /**
     * A walk of the navigation ends up to a block short of its goal. The last steps onto the point are walked straight, so the
     * Guard stands on it and, being at its target, faces the way the point was set.
     */
    private void approach(BlockPos target) {
        Vec3 center = Vec3.atBottomCenterOf(target);
        double gap = Math.hypot(settler.getX() - center.x, settler.getZ() - center.z);
        if (gap > POINT_REACH && gap <= APPROACH_BLOCKS && Math.abs(settler.getY() - center.y) < 1.0) {
            settler.getMoveControl().setWantedPosition(center.x, center.y, center.z, APPROACH_SPEED);
        }
    }

    private boolean atPost(Duty duty) {
        double within = duty.reach + AT_POST_MARGIN_BLOCKS;
        return duty.target != null && settler.distanceToSqr(Vec3.atBottomCenterOf(duty.target)) <= within * within;
    }

    // ---------------------------------------------------------------- bed

    /** A Guard needs a bed of its own for the bed need, though it never lies in it. */
    private void claimBed(ServerLevel level) {
        if (level.getGameTime() < nextBedCheck) {
            return;
        }
        nextBedCheck = level.getGameTime() + BED_CHECK_TICKS;
        SettlementData data = SettlementData.get(level);
        data.settlement(settler.getSettlementId())
                .ifPresent(settlement -> SettlerBeds.ensureBed(level, data, settlement, settler.getUUID(), settler.blockPosition()));
    }

    // ---------------------------------------------------------------- duty EXP

    /** Pays the duty up to now once; the time from here until the Guard is back on duty is not paid. */
    private void leaveDuty(ServerLevel level, SettlerJob job, Duty duty) {
        if (!shell.quiet() && duty.leftAt == NOT_PAID) {
            payLiveDuty(level, job, duty);
            duty.leftAt = level.getOverworldClockTime();
        }
    }

    /** Pays the whole hours on duty since the last payment; a long gap is not paid. */
    private void payLiveDuty(ServerLevel level, SettlerJob job, Duty duty) {
        if (shell.quiet()) {
            return;
        }
        long clock = level.getOverworldClockTime();
        if (duty.leftAt != NOT_PAID) {
            // Back on duty: the time away drops out, what was on duty before it stays.
            duty.paidUntil += clock - duty.leftAt;
            duty.leftAt = NOT_PAID;
        }
        if (duty.paidUntil == NOT_PAID || clock < duty.paidUntil || clock - duty.paidUntil > MAX_UNPAID_GAP_TICKS) {
            duty.paidUntil = clock;
            return;
        }
        long hours = (clock - duty.paidUntil) / DayClock.HOUR_TICKS;
        if (hours > 0) {
            duty.paidUntil += hours * DayClock.HOUR_TICKS;
            pay(level, job, duty.paidUntil - hours * DayClock.HOUR_TICKS, duty.paidUntil);
        }
    }

    /** Pays the duty between two clock values; the Administrator's bonus goes by when the duty was done, not by now. */
    private void pay(ServerLevel level, SettlerJob job, long from, long to) {
        int jobBlockLevel = shell.jobBlockLevel(job);
        int exp = GuardDuty.dutyExp(to - from, job.jobType().baseExp(), jobBlockLevel);
        if (exp > 0) {
            AdministratorBonus.splitByPercent(settler, job.jobType(), new AdministratorBonus.ClockSpan(from, to), exp,
                    part -> shell.gainExp(level, job, part, SettlementRules.skillCap(jobBlockLevel)));
        }
    }
}
