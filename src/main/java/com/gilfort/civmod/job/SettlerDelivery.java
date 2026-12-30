package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Pickups;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.StockRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * Delivering the buffer of a job to its drop-off, or a Deliveryman unloading into its store. It says where to walk and
 * delivers on arrival; the shell walks there and sets the activity.
 */
final class SettlerDelivery {

    private final SettlerWork shell;
    private final SettlerLoops loops;
    private final CounterAccess counters;

    SettlerDelivery(SettlerWork shell, SettlerLoops loops, CounterAccess counters) {
        this.shell = shell;
        this.loops = loops;
        this.counters = counters;
    }

    /** @return whether its buffer holds something that goes to the drop-off (not only what its loop keeps) */
    boolean deliverable(SettlerJob job) {
        return shell.buffer(job.jobBlock()).stacks().stream().anyMatch(stack -> !kept(job, stack));
    }

    /** Whether an item stays in the job's buffer when it is delivered ({@link CategoryLoop#keeps}). */
    private boolean kept(SettlerJob job, ItemStack stack) {
        CategoryLoop loop = loops.of(job);
        return loop != null && loop.keeps(job, stack);
    }

    /** Whether a job has something to deliver after work: each drop-off is tried once, a full one waits for the next day. */
    boolean due(SettlerJob job, long day) {
        return deliverable(job) && shell.workplaces().existing(job.jobBlock()).filter(workplace -> workplace.fullAfterWork(day)).isEmpty();
    }

    /**
     * Starts delivering the buffer of a job: sets its status and says where to go.
     *
     * @return the drop-off (or JobBlock) to walk to; a Deliveryman's store block
     */
    ClerkStorage.Visit start(ServerLevel level, SettlerJob job) {
        ClerkStorage.Visit visit;
        if (loops.of(job) == loops.deliverymen()) {
            // A Deliveryman unloads into its store as staff: at the block, no counter.
            visit = ClerkStorage.blockVisit(loops.deliverymen().unloadTarget(level, job));
            shell.setStatus(job.jobBlock(), JobStatus.UNLOADING, loops.deliverymen().unloadName(level, job));
        } else {
            BlockPos dropOff = JobBlockSite.at(level, job.jobBlock()).map(JobBlockSite::dropOff).orElse(job.jobBlock());
            visit = counters.reachableVisit(level, dropOff, ClerkStorage.visit(level, dropOff, DayClock.dayTime(level)));
            shell.setStatus(job.jobBlock(), JobStatus.DELIVERING);
        }
        return visit;
    }

    /** At the drop-off: delivers (or unloads) and remembers a full drop-off after work. */
    void arrive(ServerLevel level, SettlerJob job) {
        if (loops.of(job) == loops.deliverymen()) {
            if (!loops.deliverymen().unload(level, job)) {
                shell.block(level, job.jobBlock(), JobStatus.STORAGE_FULL);
            }
        } else {
            deliver(level, job);
        }
        if (shell.status(job.jobBlock()).waitsForRoom()) {
            markFullAfterWork(level, job);
        }
    }

    /** A delivery after work or after the job's hours that found the drop-off full is not tried again that day. */
    private void markFullAfterWork(ServerLevel level, SettlerJob job) {
        Schedule.Moment now = shell.moment(level.getOverworldClockTime());
        if (now.dayTime() >= shell.dayTimes(now.day()).workEnd() || !job.openAt(now.dayTime())) {
            shell.workplace(job.jobBlock()).setFullAfterWork(now.day());
        }
    }

    /** Delivers the buffer of a job into its drop-off (a Clerk takes it into its linked containers at any time); what its loop keeps stays in the buffer. */
    private void deliver(ServerLevel level, SettlerJob job) {
        BlockPos jobBlock = job.jobBlock();
        JobBuffer buffer = shell.buffer(jobBlock);
        Optional<JobBlockSite> site = JobBlockSite.at(level, jobBlock);
        BlockPos dropOff = site.map(JobBlockSite::dropOff).orElse(jobBlock);
        Stock stock = ClerkStorage.dropOff(level, dropOff);
        boolean all = !stock.isEmpty() && buffer.deliver(stack -> stack.getCount() - stock.insert(stack).getCount(),
                stack -> kept(job, stack));
        if (!all) {
            shell.block(level, jobBlock, JobStatus.DROP_OFF_FULL);
        }
        // A harvest in a drop-off: a pickup for the Deliverymen if it is full enough.
        site.ifPresent(found -> Pickups.delivered(level, found, !all && !stock.isEmpty()));
        // A delivery into a Clerk: its stock rules are checked right away.
        StockRules.check(level, dropOff, DayClock.dayTime(level));
    }
}
