package com.gilfort.civmod.job;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.MobTargetsSettlerEvent;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThreatRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

/**
 * The call for help of a threatened civilian (vault {@code Systems/Health.md} and {@code Jobs/Guard.md}, spec #357): every Guard of
 * its settlement within {@value ThreatRules#GUARD_SEARCH_BLOCKS} blocks answers it. A Guard leaves its post or route, a meal or a
 * delivery, walks to the settler and fights there, and goes back to its duty afterwards ({@link GuardRetreat}). A Guard below 30 %
 * health stays at its post and answers nothing.
 * <p>
 * Cost: a call is an event, never a scan. It starts when a mob picks a settler ({@link MobTargetsSettlerEvent}) or when a mob
 * hurts a civilian ({@link com.gilfort.civmod.npc.SettlerFlight#hurtBy}), and costs one query of the entities around the settler.
 * A settler that nobody goes for calls nobody, and the Guards that do not answer do nothing at all.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HelpCall {

    private HelpCall() {
    }

    @SubscribeEvent
    static void onPicked(MobTargetsSettlerEvent event) {
        send(event.getSettler());
    }

    /**
     * A settler calls for help. A Guard, a visitor of the inn and a settler that is away call nobody; a homeless settler has no
     * Guards.
     *
     * @param threatened the settler that a mob goes for
     * @return how many Guards answer
     */
    public static int send(Settler threatened) {
        if (!(threatened.level() instanceof ServerLevel level) || threatened.getSettlementId() < 0 || threatened.isVisitor()
                || threatened.isAway() || GuardDuty.holdsGuardJob(threatened)) {
            return 0;
        }
        BlockPos spot = threatened.blockPosition();
        double rangeSquared = ThreatRules.GUARD_SEARCH_BLOCKS * ThreatRules.GUARD_SEARCH_BLOCKS;
        List<Settler> guards = level.getEntitiesOfClass(Settler.class, threatened.getBoundingBox().inflate(ThreatRules.GUARD_SEARCH_BLOCKS),
                other -> other != threatened && other.isAlive() && other.getSettlementId() == threatened.getSettlementId()
                        && threatened.distanceToSqr(other) <= rangeSquared && !other.isVisitor() && !other.isAway()
                        && GuardDuty.holdsGuardJob(other));
        return (int) guards.stream().filter(guard -> guard.getWork().guardRetreat().answer(level, spot)).count();
    }
}
