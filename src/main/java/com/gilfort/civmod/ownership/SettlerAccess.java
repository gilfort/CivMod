package com.gilfort.civmod.ownership;

import java.util.Optional;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * The ownership rule for a settler (spec #490, ticket #496): the settler window, its menu buttons and slots, the storage tab, hiring,
 * dressing, a Delivery Slip handed over and the Scroll of Assignment ask here, so each does not look up the settlement itself. A
 * settler belongs to the settlement it lives in, a visitor to the settlement of its inn. A homeless settler belongs to none and
 * is open to everyone, like a settlement without a founder. Helping (feeding, healing, talking, reviving) asks nothing. Runs when a
 * player acts, never per tick.
 */
public final class SettlerAccess {

    private SettlerAccess() {
    }

    /**
     * @param level   the dimension
     * @param settler the settler
     * @return the settlement the settler belongs to or its visitor's inn belongs to, empty for a homeless settler
     */
    public static Optional<Settlement> settlementOf(ServerLevel level, Settler settler) {
        return SettlementData.get(level).settlement(settler.socialSettlementId());
    }

    /**
     * @param level   the dimension
     * @param settler the settler
     * @param viewer  the player who has its window open
     * @return the access of the player to the settler's windows
     */
    public static WindowAccess of(ServerLevel level, Settler settler, Player viewer) {
        return settlementOf(level, settler).map(settlement -> WindowAccess.of(level, settlement, viewer)).orElse(WindowAccess.FULL);
    }

    /**
     * Asks whether a player may change the settler (its jobs, slots, clothes, stay, hire, storage, assignment) and tells a stranger
     * why not.
     *
     * @param level   the dimension
     * @param settler the settler
     * @param player  the player who acts
     * @return whether the player may; when not, a player of a connection has been told with an action bar message
     */
    public static boolean mayChangeOrTell(ServerLevel level, Settler settler, Player player) {
        Optional<Settlement> settlement = settlementOf(level, settler);
        if (settlement.isEmpty()) {
            return true;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            return Ownership.mayManageOrTell(level, settlement.get(), serverPlayer);
        }
        return Ownership.mayManage(level, settlement.get(), player);
    }
}
