package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.NetherReports;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * A Netherminer's time behind the portal (vault {@code Jobs/Netherminer.md}): it vanishes at the portal, stays away for
 * the working day and reappears where it vanished. Meanwhile it produces through the {@link WorkRules} into its job's
 * buffer without a limit, gets hungry and eats from its pockets. At most one trip a day. Saved with the settler
 * ({@link NetherState}). Missed time is taken an hour at a time ({@link #catchUpHour}) by the same rules.
 * <p>
 * Behind the portal it can be hurt ({@link NetherHazard}); severely injured it comes back at once. It leaves only while it
 * is not hungry and has half its health.
 */
public final class NetherTrips {

    /** A settler leaves only with at least this share of its health, in percent. */
    public static final int LEAVE_HEALTH_PERCENT = 50;

    /** How near the portal a settler behind it is put after missed time, if it is farther away. */
    private static final double AT_PORTAL = 3.0;

    private final SettlerWork shell;
    private final Settler settler;
    private final NetherHazard hazard = new NetherHazard();
    private NetherState.@Nullable Trip trip;
    private long departureDay = -1L;

    /** @param shell the Settler Shell */
    NetherTrips(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    /** @return whether the settler is behind the portal */
    boolean isAway() {
        return trip != null;
    }

    /**
     * @param day a day
     * @return whether the settler already left on that day
     */
    boolean departedOn(long day) {
        return departureDay == day;
    }

    /** @return the job of the trip under way */
    Optional<SettlerJob> job() {
        return trip == null ? Optional.empty() : settler.jobAt(trip.jobBlock());
    }

    /**
     * @param job a job
     * @param day a day
     * @return whether it is a Netherminer job whose trip of that day is behind the settler
     */
    boolean over(SettlerJob job, long day) {
        return trip == null && departedOn(day) && job.jobType() == ModJobs.NETHERMINER.get();
    }

    /** @return what to save, empty before the first trip */
    Optional<NetherState> save() {
        return trip == null && departureDay < 0 ? Optional.empty()
                : Optional.of(new NetherState(Optional.ofNullable(trip), departureDay, hazard.ward()));
    }

    /** @param saved the saved trips */
    void restore(Optional<NetherState> saved) {
        trip = saved.flatMap(NetherState::trip).orElse(null);
        departureDay = saved.map(NetherState::departureDay).orElse(-1L);
        hazard.restore(saved.flatMap(NetherState::ward));
    }

    /** @return whether the settler is well enough to leave: half its health and not hungry */
    boolean fitToLeave() {
        return settler.getHealth() * 100 >= settler.getMaxHealth() * LEAVE_HEALTH_PERCENT && settler.getFood().level() >= SettlerFood.HUNGRY;
    }

    /** @return the danger behind the portal */
    NetherHazard hazard() {
        return hazard;
    }

    /**
     * The settler stands at the portal: it steps through.
     *
     * @param level  the level
     * @param job    the Netherminer job
     * @param portal the portal block it walked to
     * @return stay while the finds of the day are not listed yet, done once it is gone, the portal is or it is no longer fit
     */
    JobStep leave(ServerLevel level, SettlerJob job, BlockPos portal) {
        if (!level.getBlockState(portal).is(Blocks.NETHER_PORTAL) || !fitToLeave()) {
            return JobStep.DONE;
        }
        if (shell.workplace(job.jobBlock()).scan() == null) {
            return JobStep.STAY;
        }
        vanish(level, job.jobBlock(), portal, shell.moment(level.getOverworldClockTime()).day());
        return JobStep.DONE_STANDING;
    }

    private void vanish(ServerLevel level, BlockPos jobBlock, BlockPos portal, long day) {
        departureDay = day;
        trip = new NetherState.Trip(jobBlock, portal.immutable(), day, level.getGameTime(), 0L);
        shell.setAway(true);
        shell.hold(ItemStack.EMPTY);
        shell.setStatus(jobBlock, JobStatus.IN_THE_NETHER);
    }

    /**
     * A departure in missed time.
     *
     * @param portal    the portal block
     * @param day       the simulated day
     * @param span      the work of the simulated hour
     * @param workTicks the work ticks of the settler in that span
     */
    record Departure(BlockPos portal, long day, SimulatedSpan span, double workTicks) {
    }

    /**
     * A departure in missed time: the rest of the simulated hour is spent behind the portal.
     *
     * @param level     the level
     * @param job       the Netherminer job
     * @param departure where and when it leaves
     * @return the rolls made; no time is left for another job
     */
    CategoryLoop.SimulatedWork catchUpLeave(ServerLevel level, SettlerJob job, Departure departure) {
        long day = departure.day();
        SimulatedSpan span = departure.span();
        vanish(level, job.jobBlock(), departure.portal(), day);
        int rolls = spend(level, job, span.workTo() - span.workFrom(), departure.workTicks(), span).map(WorkRules.Result::rolls).orElse(0);
        returnIfOver(level, job, day, span.workTo(), span.dayTime());
        return new CategoryLoop.SimulatedWork(rolls, 0.0);
    }

    /**
     * One simulated hour behind the portal: the same work, danger and return as live. A return delivers straight into the
     * drop-off and tells nobody.
     *
     * @param level     the level
     * @param day       the simulated day
     * @param from      the clock at which the hour starts
     * @param to        the clock at which it ends
     * @param workShare the work ticks per tick behind the portal
     * @return the rolls made
     */
    int catchUpHour(ServerLevel level, long day, long from, long to, double workShare) {
        NetherState.Trip current = trip;
        if (current == null) {
            return 0;
        }
        long dayTime = from - day * DayClock.DAY_TICKS;
        Optional<SettlerJob> job = job().filter(held -> held.openAt(dayTime));
        if (job.isEmpty() || portalGone(level, current)) {
            catchUpReturn(level, current, dayTime);
            return 0;
        }
        long end = Math.max(from, Math.min(to, workEnd(day)));
        int rolls = spend(level, job.get(), end - from, (end - from) * workShare, new SimulatedSpan(dayTime, from, end, (end - from) * workShare))
                .map(WorkRules.Result::rolls).orElse(0);
        returnIfOver(level, job.get(), day, to, dayTime);
        return rolls;
    }

    /**
     * Brings a settler home whose trip is of a day before the simulated one.
     *
     * @param level the level
     * @param day   the simulated day
     */
    void endEarlierTrip(ServerLevel level, long day) {
        if (trip != null && trip.day() < day) {
            catchUpReturn(level, trip, 0L);
        }
    }

    /**
     * After the missed time: a settler whose trip goes on is at its portal, where it will reappear.
     *
     * @param level the level
     */
    void afterCatchUp(ServerLevel level) {
        if (trip == null) {
            return;
        }
        shell.stop();
        settler.standUp();
        if (level.isLoaded(trip.portal()) && !settler.position().closerThan(Vec3.atCenterOf(trip.portal()), AT_PORTAL)) {
            Vec3 spot = Vec3.atBottomCenterOf(beside(level, trip.portal()));
            settler.teleportTo(spot.x, spot.y, spot.z);
        }
        shell.setStatus(trip.jobBlock(), JobStatus.IN_THE_NETHER);
    }

    /** @return a place to stand next to the foot of the portal, else that foot itself */
    private static BlockPos beside(ServerLevel level, BlockPos portal) {
        BlockPos foot = portal;
        while (level.getBlockState(foot.below()).is(Blocks.NETHER_PORTAL)) {
            foot = foot.below();
        }
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos spot = foot.relative(side);
            if (!level.getBlockState(spot).is(Blocks.NETHER_PORTAL) && level.getBlockState(spot).getCollisionShape(level, spot).isEmpty()
                    && level.getBlockState(spot.above()).getCollisionShape(level, spot.above()).isEmpty()
                    && level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), Direction.UP)) {
                return spot;
            }
        }
        return foot;
    }

    private long workEnd(long day) {
        return day * DayClock.DAY_TICKS + shell.dayTimes(day).workEnd();
    }

    private static boolean portalGone(ServerLevel level, NetherState.Trip trip) {
        return level.isLoaded(trip.portal()) && !level.getBlockState(trip.portal()).is(Blocks.NETHER_PORTAL);
    }

    /** Back in missed time if severely injured, the working day is over or the job's hours are. */
    private void returnIfOver(ServerLevel level, SettlerJob job, long day, long clock, long dayTime) {
        if (trip != null && (SettlerHealing.isSevere(settler) || clock >= workEnd(day) || !job.openAt(clock - 1 - day * DayClock.DAY_TICKS))) {
            catchUpReturn(level, trip, dayTime);
        }
    }

    private void catchUpReturn(ServerLevel level, NetherState.Trip current, long dayTime) {
        comeBack();
        shell.setStatus(current.jobBlock(), JobStatus.IDLE);
        JobBlockSite.at(level, current.jobBlock()).ifPresent(site -> shell.catchUp().deliverDirect(level, site,
                shell.workplace(current.jobBlock()).buffer().takeAll(stack -> true), dayTime));
    }

    /**
     * One decision of a settler behind the portal: it works and risks an injury, comes back when it is severely injured,
     * its working time is over or the portal is gone, and else eats.
     *
     * @param level the level
     * @return whether it is still away
     */
    boolean step(ServerLevel level) {
        NetherState.Trip current = trip;
        if (current == null) {
            return false;
        }
        Schedule.Moment now = shell.moment(level.getOverworldClockTime());
        Optional<SettlerJob> job = settler.jobAt(current.jobBlock());
        boolean portalGone = portalGone(level, current);
        if (job.isPresent() && !portalGone) {
            liveSpend(level, job.get(), current);
            if (SettlerHealing.isSevere(settler)) {
                comeBackInjured(level, current.jobBlock());
                return false;
            }
        }
        boolean timeOver = now.day() != current.day() || now.dayTime() >= shell.dayTimes(current.day()).workEnd()
                || !job.map(held -> held.openAt(now.dayTime())).orElse(false);
        if (portalGone || timeOver) {
            comeBack();
            shell.setStatus(current.jobBlock(), JobStatus.IDLE);
            return false;
        }
        if (settler.getFood().level() < SettlerFood.HUNGRY) {
            shell.meals().eatFromPockets(level, now.day());
        }
        return true;
    }

    /**
     * The job at a JobBlock is gone (removed, replaced, its JobBlock broken): the settler is back at once.
     *
     * @param jobBlock the JobBlock
     */
    void forget(BlockPos jobBlock) {
        if (trip != null && trip.jobBlock().equals(jobBlock)) {
            comeBack();
        }
    }

    /** Back at once with what it has; the settlement hears of it. */
    private void comeBackInjured(ServerLevel level, BlockPos jobBlock) {
        comeBack();
        shell.setStatus(jobBlock, JobStatus.IDLE);
        JobBlockSite.at(level, jobBlock).ifPresent(site -> NetherReports.severelyInjured(level, site.settlement(), settler.getName(),
                level.getServer().getPlayerList().getPlayers()));
    }

    private void comeBack() {
        trip = null;
        shell.setAway(false);
    }

    /**
     * The time since the last decision. Never more than one decision interval: time the settler was not ticked is lost, as
     * for a Miner.
     */
    private void liveSpend(ServerLevel level, SettlerJob job, NetherState.Trip current) {
        long elapsed = Math.max(0L, Math.min(level.getGameTime() - current.workedUntil(), SettlerWork.DECISION_INTERVAL));
        double ticks = elapsed * Fatigue.expectedWorkShare();
        spend(level, job, elapsed, ticks, SimulatedSpan.LIVE).ifPresent(result -> {
            shell.meals().countWorkTicks(job, ticks - result.ticksLeft());
            if (result.levelUp()) {
                shell.exp().showLevelUp(level, job, result.talentConfirmed());
            }
        });
    }

    /**
     * A stretch behind the portal: the work, as much as a Miner does in that time (its breaks taken off), and for each full
     * hour the danger of an injury. A starving settler does no work, but is not safer.
     *
     * @param elapsed   the time behind the portal
     * @param workTicks the work ticks of that time
     * @param span      the simulated span in catch-up
     * @return what the work gave, empty if the settler did none
     */
    private Optional<WorkRules.Result> spend(ServerLevel level, SettlerJob job, long elapsed, double workTicks, SimulatedSpan span) {
        NetherState.Trip current = trip;
        if (current == null) {
            return Optional.empty();
        }
        long awayTicks = current.awayTicks() + elapsed;
        trip = new NetherState.Trip(current.jobBlock(), current.portal(), current.day(), level.getGameTime(), awayTicks);
        Optional<WorkRules.Result> result = work(level, job, current, workTicks, span);
        if (awayTicks / DayClock.HOUR_TICKS > current.awayTicks() / DayClock.HOUR_TICKS) {
            hazard.hour(level, settler, current.day(), shell.workplace(current.jobBlock()).buffer());
        }
        return result;
    }

    private Optional<WorkRules.Result> work(ServerLevel level, SettlerJob job, NetherState.Trip current, double workTicks, SimulatedSpan span) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, current.jobBlock());
        Optional<ResourceCollectionProfile> profile = job.jobType().profile(ResourceCollectionProfile.class);
        if (workTicks <= 0 || settler.getFood().level() <= 0 || site.isEmpty() || profile.isEmpty()) {
            return Optional.empty();
        }
        Workplace workplace = shell.workplace(current.jobBlock());
        return Optional.of(WorkRules.work(new WorkRules.Setup(level, settler, job, profile.get(), site.get(), workplace, WorkRules.ToolSupply.BELT),
                current.portal(), workTicks, span, new Unlimited(workplace.buffer())));
    }

    /** The settler carries the whole day's finds: the buffer takes any amount. */
    private record Unlimited(JobBuffer buffer) implements WorkRules.Output {

        @Override
        public boolean hasRoom() {
            return true;
        }

        @Override
        public boolean accept(List<ItemStack> stacks) {
            stacks.forEach(buffer::add);
            return true;
        }
    }
}
