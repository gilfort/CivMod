package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.ToolPreference;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * The supply of the sidearm of a Guard Job ({@link GuardSpecializationProfile#sidearm}): while the belt has none the skill
 * allows and the collect inventory has one, the Guard takes it there ({@link GuardLoop}). It is never ordered. A search that
 * finds none waits an in-game hour ({@link ToolNeeds#searchSidearm}). While the Job's own weapon is missing, the sidearm leaves
 * the last free belt slot to it.
 */
final class GuardSidearm {

    private GuardSidearm() {
    }

    /**
     * Called at a decision.
     *
     * @param level   the level
     * @param settler the Guard
     * @param job     its Guard Job
     * @param collect what it reaches at its collect inventory
     * @return whether a sidearm it can take waits there
     */
    static boolean waits(ServerLevel level, Settler settler, SettlerJob job, Stock collect) {
        SettlerWork work = settler.getWork();
        return due(settler, job).filter(kind -> work.toolNeeds().searchSidearm(job, level.getGameTime(),
                () -> SettlerTools.find(collect, kind.isTool(), work.toolRule(job, kind)).isPresent())).isPresent();
    }

    /**
     * @param settler the Guard
     * @param job     its Guard Job
     * @param stock   what it reaches at its collect inventory
     * @param preference whether the best or the smallest one is taken
     * @return whether it took a sidearm onto its belt
     */
    static boolean take(Settler settler, SettlerJob job, Stock stock, ToolPreference preference) {
        return due(settler, job)
                .filter(kind -> SettlerTools.take(settler, stock, kind.isTool(), settler.getWork().toolRule(job, kind), preference))
                .isPresent();
    }

    /** The kind of the sidearm, while the Job has one, the belt lacks it and has room for it. */
    private static Optional<ToolKind> due(Settler settler, SettlerJob job) {
        GuardSpecializationProfile specialization = GuardSpecializationProfile.of(job);
        SettlerWork work = settler.getWork();
        return specialization.sidearm().filter(kind -> {
            int slotsNeeded = work.tool(job, specialization.weapon()).isPresent() ? 1 : 2;
            return work.tool(job, kind).isEmpty()
                    && SettlerTools.belt(settler).stream().filter(ItemStack::isEmpty).count() >= slotsNeeded;
        });
    }
}
