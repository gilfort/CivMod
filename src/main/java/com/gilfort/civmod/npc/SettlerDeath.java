package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * What happens around the death of a settler: who hears of it. A mission death and a death by damage tell the same
 * players (vault {@code Systems/Health.md}).
 */
public final class SettlerDeath {

    /** Players within this distance of the settler hear of its death. */
    private static final double NEWS_RANGE_BLOCKS = 32.0;

    private SettlerDeath() {
    }

    /**
     * Tells every player near the settler or inside the border of its settlement that it died.
     *
     * @param level      the level
     * @param settler    the settler that died
     * @param settlement the settlement whose border counts; empty when the settler had none
     * @param message    the message
     */
    public static void tell(ServerLevel level, Settler settler, Optional<Settlement> settlement, Component message) {
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(settler) <= NEWS_RANGE_BLOCKS * NEWS_RANGE_BLOCKS
                    || settlement.filter(s -> JobAssignments.insideBorder(s, player.blockPosition())).isPresent()) {
                player.sendSystemMessage(message);
            }
        }
    }
}
