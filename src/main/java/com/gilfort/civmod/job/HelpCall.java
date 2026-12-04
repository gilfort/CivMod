package com.gilfort.civmod.job;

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
 * delivery, walks to the settler and fights there, and goes back to its duty afterwards ({@link GuardRetreat}). A Guard that visits
 * a Doctor answers too and goes back to the Infirmary afterwards. A Guard below 30 % health answers nothing.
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
        return (int) GuardDuty.guardsAround(level, threatened).stream()
                .filter(guard -> guard.getWork().guardRetreat().answer(level, spot)).count();
    }
}
