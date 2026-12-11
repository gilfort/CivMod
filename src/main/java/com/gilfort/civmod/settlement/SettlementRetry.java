package com.gilfort.civmod.settlement;

import java.util.UUID;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.server.level.ServerLevel;

/**
 * "Try again" for a whole settlement (vault {@code Jobs/Administrator.md}): every loaded settler of the settlement forgets what its
 * jobs wait on. A member that is not loaded checks again when it is loaded, as it does without the button.
 */
public final class SettlementRetry {

    private SettlementRetry() {
    }

    /**
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @return how many settlers had a job that waited and now check it again
     */
    public static int all(ServerLevel level, Settlement settlement) {
        int retried = 0;
        for (UUID member : settlement.members()) {
            if (level.getEntity(member) instanceof Settler settler && retry(settler)) {
                retried++;
            }
        }
        return retried;
    }

    private static boolean retry(Settler settler) {
        boolean waited = false;
        for (SettlerJob job : settler.getJobs()) {
            waited |= settler.getWork().tryAgain(job.jobBlock());
        }
        return waited;
    }
}
