package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * What a roaming settler is doing, for the failure message of a test of another package, which cannot reach the
 * package-private work state. The class exists only in the GameTest source set.
 */
public final class RoamingDiagnostics {

    private RoamingDiagnostics() {
    }

    /**
     * @param helper   the test, for positions relative to it
     * @param settler  the settler
     * @param jobBlock the JobBlock of its roaming job
     * @return its position, its stand target (the JobBlock while it has none), its navigation and its activity
     */
    public static String describe(GameTestHelper helper, Settler settler, BlockPos jobBlock) {
        BlockPos stand = settler.getWork().workplace(jobBlock).roamingOrStanding(jobBlock).stand();
        BlockPos navigationTarget = settler.getNavigation().getTargetPos();
        return "settler at " + helper.relativeVec(settler.position()) + (settler.onGround() ? " on the ground" : " in the air")
                + ", stand target " + helper.relativePos(stand).toShortString()
                + ", navigation done " + settler.getNavigation().isDone() + " towards "
                + (navigationTarget == null ? "nothing" : helper.relativePos(navigationTarget).toShortString())
                + ", activity " + settler.getWork().activity() + ", day time " + DayClock.dayTime(helper.getLevel());
    }
}
