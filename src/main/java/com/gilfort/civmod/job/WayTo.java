package com.gilfort.civmod.job;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * The walk of an Undertaker to a place the Shell does not teleport it to (a corpse, a grave): whether there is a way. The Shell teleports
 * nobody there, so the Undertaker has to find out and give up itself.
 */
final class WayTo {

    /** Within this many blocks of the place a path search says whether there is a way. */
    private static final double PATH_CHECK_BLOCKS = 16.0;

    private final BlockPos at;
    private final WalkProgress progress = new WalkProgress();
    private boolean checked;

    WayTo(BlockPos at) {
        this.at = at;
    }

    /**
     * Whether the place is out of reach: a path search from within {@value #PATH_CHECK_BLOCKS} blocks ends short of it, or the settler
     * has got no closer for the anti-stuck time.
     *
     * @param level   the level
     * @param settler the walking settler
     * @return whether the Undertaker has to give up on the place
     */
    boolean none(ServerLevel level, Settler settler) {
        double distance = settler.position().distanceTo(Vec3.atCenterOf(at));
        if (!checked && distance <= PATH_CHECK_BLOCKS) {
            // No path is searched while the settler is in the air: the check waits for the next tick then.
            Path path = settler.getNavigation().createPath(at, (int) SettlerWork.REACH);
            if (path != null) {
                checked = true;
                if (!path.canReach()) {
                    return true;
                }
            }
        }
        return progress.stalled(level.getGameTime(), distance, CivModConfig.antiStuckTicks());
    }

    /**
     * The settler is where it wants to be: standing still there is no stall.
     *
     * @param now the game time
     */
    void arrived(long now) {
        progress.arrived(now);
    }

    /**
     * @param level   the level
     * @param settler the walking settler
     * @return whether the settler has stalled on its way, without the path search
     */
    boolean stalled(ServerLevel level, Settler settler) {
        double distance = settler.position().distanceTo(Vec3.atCenterOf(at));
        return progress.stalled(level.getGameTime(), distance, CivModConfig.antiStuckTicks());
    }
}
