package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;

/**
 * What happens around the death of a settler (vault {@code Systems/Health.md}): who hears of it, and what a death by damage
 * leaves behind. A mission death and a death by damage tell the same players; only a death by damage drops what the settler
 * carried.
 */
public final class SettlerDeath {

    /** Players within this distance of the settler hear of its death. */
    private static final double NEWS_RANGE_BLOCKS = 32.0;

    private SettlerDeath() {
    }

    /**
     * The settler died of damage: its belt, pockets and armor drop where it fell, its bed, jobs and membership are freed and
     * the players near it or inside its border hear of it. A visitor of the inn is no member, so nobody hears of it.
     *
     * @param level   the level
     * @param settler the settler that just died
     */
    static void afterDamage(ServerLevel level, Settler settler) {
        Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
        Containers.dropContents(level, settler, settler.getInventory());
        settler.leaveSettlement(level);
        if (!settler.isVisitor()) {
            tell(level, settler, settlement, Component.translatable("civmod.settler.died", settler.getName()));
        }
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
