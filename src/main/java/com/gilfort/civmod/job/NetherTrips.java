package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.NetherReports;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * A Netherminer's time behind the portal (vault {@code Jobs/Netherminer.md}): it vanishes at the portal, stays away for
 * the working day and reappears where it vanished. Meanwhile it produces through the {@link WorkRules} into its job's
 * buffer without a limit, gets hungry and eats from its pockets. At most one trip a day. Not saved: a settler loaded
 * again is at home.
 * <p>
 * Behind the portal it can be hurt ({@link NetherHazard}); severely injured it comes back at once. It leaves only while it
 * is not hungry and has half its health.
 */
final class NetherTrips {

    /** A settler leaves only with at least this share of its health, in percent. */
    private static final int LEAVE_HEALTH_PERCENT = 50;

    /**
     * The trip under way: the job, the portal it went through, the day it left, the game time worked up to and the ticks
     * spent behind the portal until then.
     */
    private record Trip(BlockPos jobBlock, BlockPos portal, long day, long workedUntil, long awayTicks) {
    }

    private final SettlerWork shell;
    private final Settler settler;
    private final NetherHazard hazard = new NetherHazard();
    private @Nullable Trip trip;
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
        departureDay = shell.moment(level.getOverworldClockTime()).day();
        trip = new Trip(job.jobBlock(), portal.immutable(), departureDay, level.getGameTime(), 0L);
        shell.setAway(true);
        shell.hold(ItemStack.EMPTY);
        shell.setStatus(job.jobBlock(), JobStatus.IN_THE_NETHER);
        return JobStep.DONE_STANDING;
    }

    /**
     * One decision of a settler behind the portal: it works and risks an injury, comes back when it is severely injured,
     * its working time is over or the portal is gone, and else eats.
     *
     * @param level the level
     * @return whether it is still away
     */
    boolean step(ServerLevel level) {
        Trip current = trip;
        if (current == null) {
            return false;
        }
        Schedule.Moment now = shell.moment(level.getOverworldClockTime());
        Optional<SettlerJob> job = settler.jobAt(current.jobBlock());
        boolean portalGone = level.isLoaded(current.portal()) && !level.getBlockState(current.portal()).is(Blocks.NETHER_PORTAL);
        if (job.isPresent() && !portalGone) {
            spend(level, job.get(), current);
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
     * The time since the last decision: the work, as much as a Miner does in that time (its breaks taken off), and for each
     * full hour behind the portal the danger of an injury. A starving settler does no work, but is not safer. Never more
     * than one decision interval: time the settler was not ticked is lost, as for a Miner.
     */
    private void spend(ServerLevel level, SettlerJob job, Trip current) {
        long gameTime = level.getGameTime();
        long elapsed = Math.min(gameTime - current.workedUntil(), SettlerWork.DECISION_INTERVAL);
        long awayTicks = current.awayTicks() + Math.max(0L, elapsed);
        trip = new Trip(current.jobBlock(), current.portal(), current.day(), gameTime, awayTicks);
        work(level, job, current.jobBlock(), current.portal(), elapsed);
        if (awayTicks / DayClock.HOUR_TICKS > current.awayTicks() / DayClock.HOUR_TICKS) {
            hazard.hour(level, settler, current.day(), shell.workplace(current.jobBlock()).buffer());
        }
    }

    private void work(ServerLevel level, SettlerJob job, BlockPos jobBlock, BlockPos portal, long elapsed) {
        Optional<JobBlockSite> site = JobBlockSite.at(level, jobBlock);
        Optional<ResourceCollectionProfile> profile = job.jobType().profile(ResourceCollectionProfile.class);
        if (elapsed <= 0 || settler.getFood().level() <= 0 || site.isEmpty() || profile.isEmpty()) {
            return;
        }
        Workplace workplace = shell.workplace(jobBlock);
        double ticks = elapsed * Fatigue.expectedWorkShare();
        WorkRules.Result result = WorkRules.work(new WorkRules.Setup(level, settler, job, profile.get(), site.get(), workplace, WorkRules.ToolSupply.BELT),
                portal, ticks, SimulatedSpan.LIVE, new Unlimited(workplace.buffer()));
        shell.meals().countWorkTicks(job, ticks - result.ticksLeft());
        if (result.levelUp()) {
            shell.exp().showLevelUp(level, job, result.talentConfirmed());
        }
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
