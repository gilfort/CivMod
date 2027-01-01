package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * How a settler with a Mission Job gets one kind of tool from its collect inventory: it walks there and takes it, and
 * with none there the tool supply is asked ({@link ToolOrders}). A fruitless search waits an hour.
 */
final class MissionToolFetch {

    private final SettlerWork shell;
    private final Settler settler;
    private final ToolKind tool;
    /** The way to the collect inventory while the settler fetches the tool (not saved). */
    private ClerkStorage.@Nullable Visit visit;
    /** The game time the collect inventory may be searched again (not saved). */
    private long searchAfter = Long.MIN_VALUE;

    MissionToolFetch(SettlerWork shell, ToolKind tool) {
        this.shell = shell;
        this.settler = shell.settler();
        this.tool = tool;
    }

    /** Drops the way of an earlier decision. */
    void abandon() {
        visit = null;
    }

    /** The next search does not wait out the hour ("Try again"). */
    void forgetSearch() {
        searchAfter = Long.MIN_VALUE;
    }

    /**
     * @param rule what the Job skill allows of the tool
     * @return the walk to the collect inventory if a tool waits there, else empty
     */
    Optional<JobStep> walk(ServerLevel level, SettlerJob job, JobBlockSite site, long dayTime, ToolStaircase.Rule rule) {
        long time = level.getGameTime();
        if (time < searchAfter) {
            return Optional.empty();
        }
        ClerkStorage.Visit way = shell.counters().reachableVisit(level, site.collect(), ClerkStorage.visit(level, site.collect(), dayTime));
        Stock collect = ClerkStorage.stock(level, site.collect(), dayTime, way.counter());
        if (SettlerTools.find(collect, tool.isTool(), rule).isEmpty() && !ToolOrders.supply(level, settler, job, tool, site)) {
            searchAfter = time + ToolNeeds.SEARCH_INTERVAL;
            return Optional.empty();
        }
        visit = way;
        return Optional.of(JobStep.walk(way.target(), way.reach(), JobStatus.FETCHING_TOOL));
    }

    /**
     * @return what happens at the target of the walk to the collect inventory, empty if the target is not that
     */
    Optional<JobStep> tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        ClerkStorage.Visit way = visit;
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (way == null || !way.target().equals(target) || site.isEmpty()) {
            return Optional.empty();
        }
        BlockPos collect = site.get().collect();
        if (way.counter() && !shell.counters().waitAtCounter(level, collect)) {
            return Optional.of(JobStep.STAY);
        }
        visit = null;
        Stock stock = ClerkStorage.stock(level, collect, DayClock.dayTime(level), way.counter());
        if (!SettlerTools.swap(settler, stock, tool, shell.toolRule(job, tool), ToolOrders.preference(site.get()))) {
            // No free belt slot, or the tool is gone: the next search waits an hour.
            searchAfter = level.getGameTime() + ToolNeeds.SEARCH_INTERVAL;
        } else if (stock.counter()) {
            ClerkCounter.handOut(level, collect, true);
        }
        return Optional.of(JobStep.DONE);
    }
}
