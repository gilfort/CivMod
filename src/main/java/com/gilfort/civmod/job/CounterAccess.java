package com.gilfort.civmod.job;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * What a settler can reach of the Clerk counters and Pantries (vault {@code Jobs/Clerk.md}): a counter it cannot walk to
 * offers it nothing for the rest of the day, it waits its turn at a working Clerk's counter, and a Tavern Host uses its own
 * Pantry without queueing. Shared by the shell and the category loops.
 */
final class CounterAccess {

    private final Settler settler;
    /** Clerk JobBlocks whose counter this settler found unreachable, with the day (a Clerk gives nothing out to it that day). */
    private final Map<BlockPos, Long> unreachableCounters = new HashMap<>();

    /**
     * @param settler the settler
     */
    CounterAccess(Settler settler) {
        this.settler = settler;
    }

    /**
     * Counters further away than this are assumed reachable: a path search only ends conclusively well within the
     * follow range (32). Further away it is cut off (search range, node budget) and would make a reachable counter
     * unreachable for the whole day, leaving a Clerk giving nothing out. Loops that decide again on the way check
     * once the settler comes this close.
     */
    private static final double COUNTER_PATH_CHECK = 16.0;

    /**
     * A visit as this settler can make it: a counter it cannot walk to offers nothing of a Clerk (checked
     * with one path search when the walk starts, remembered for the day).
     *
     * @param level the level
     * @param pos   the Clerk JobBlock or container visited
     * @param visit the visit by the access rule
     * @return the visit the settler makes
     */
    ClerkStorage.Visit reachableVisit(ServerLevel level, BlockPos pos, ClerkStorage.Visit visit) {
        if (!visit.counter() || ownPantry().filter(pos::equals).isPresent()) {
            return visit;
        }
        if (counterUnreachable(level, pos)) {
            return ClerkStorage.blockVisit(pos);
        }
        // Only a searched path that ends short of the counter makes it unreachable for the day.
        if (settler.position().distanceTo(Vec3.atCenterOf(visit.target())) <= COUNTER_PATH_CHECK
                && pathEndsShort(visit.target(), visit.reach())) {
            unreachableCounters.put(pos.immutable(), DayClock.day(level));
            return ClerkStorage.blockVisit(pos);
        }
        return visit;
    }

    /**
     * One path search from the settler to a target. A path search is costly: call it once per walk, not per tick.
     *
     * @param target the target
     * @param reach  how close the settler has to come
     * @return whether a searched path ends short of the target; false when none was searched, which says nothing
     *         (vanilla searches none while the settler is in the air, e.g. a jump on its walk)
     */
    boolean pathEndsShort(BlockPos target, double reach) {
        Path path = settler.getNavigation().createPath(target, (int) reach);
        return path != null && !path.canReach();
    }

    /**
     * @param level the level
     * @param clerk a Clerk JobBlock
     * @return whether this settler found its counter unreachable today
     */
    boolean counterUnreachable(ServerLevel level, BlockPos clerk) {
        Long day = unreachableCounters.get(clerk);
        return day != null && day == DayClock.day(level);
    }

    /**
     * @return the Pantry this settler works as Tavern Host, if any (a Tavern Host eats from its Pantry without queueing)
     */
    Optional<BlockPos> ownPantry() {
        return settler.getWorkingJobs().stream().filter(job -> job.jobType() == ModJobs.TAVERN_HOST.get()).map(SettlerJob::jobBlock)
                .findFirst();
    }

    /**
     * Waits at the counter of a working Clerk until it is this settler's turn and the service time is over.
     *
     * @param level the level
     * @param clerk the Clerk JobBlock
     * @return whether the settler is served now
     */
    boolean waitAtCounter(ServerLevel level, BlockPos clerk) {
        settler.getNavigation().stop();
        settler.getLookControl().setLookAt(Vec3.atCenterOf(clerk));
        return ClerkCounter.serve(level, clerk, settler.getUUID());
    }
}
